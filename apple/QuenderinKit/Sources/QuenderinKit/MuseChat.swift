import Foundation

/// Muse output parsing assumes the exact assistant suffix produced by the chat formatter.
/// Raw callers cannot opt into that trust by supplying a special-token prefix themselves.
enum MuseGenerationPolicy {
    enum Request { case raw, chat }

    static func validate(isMuse: Bool, request: Request, hasGrammar: Bool) throws {
        guard isMuse else { return }
        guard request == .chat else {
            throw InferenceError.generationFailed(reason: "Muse Spark requires the structured chat API. Raw prompt generation is unavailable for this model.")
        }
        guard !hasGrammar else {
            throw InferenceError.generationFailed(reason: "Muse Spark structured agent decoding is unavailable in this runtime. Choose another model for structured actions.")
        }
    }
}

/// Text-only subset of llama.cpp's pinned muse-spark.jinja. Low reasoning still permits
/// private reasoning; MuseFinalChannelFilter keeps it out of the user-visible stream.
public enum MuseChatPrompt {
    public static func build(system: String, history: [ChatMessage]) -> String {
        let instructions = system.trimmingCharacters(in: .whitespacesAndNewlines)
        let guide = "Reasoning strength: 16.\nUse to=self for private reasoning and to=user for the final answer."
        var prompt = "<|begin_of_text|><|start|>system<|message|>"
            + escape(instructions.isEmpty ? guide : instructions + "\n\n" + guide) + "<|eot|>"
        for message in history {
            let role = message.role == .user ? "user" : "assistant to=user"
            prompt += "<|start|>\(role)<|message|>\(escape(message.text.trimmingCharacters(in: .whitespacesAndNewlines)))<|eot|>"
        }
        return prompt + "<|start|>assistant"
    }

    public static func buildGlimmer(system: String, history: [ChatMessage]) -> String {
        let normalized = system.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "Reasoning effort", with: "Reasoning strength")
            .replacingOccurrences(of: "Reasoning Effort", with: "Reasoning Strength")
            .replacingOccurrences(of: "reasoning effort", with: "reasoning strength")
            .replacingOccurrences(of: "REASONING EFFORT", with: "REASONING STRENGTH")
        var parts = [
            "You are an open source large language model trained by Meta Superintelligence Labs",
            "Knowledge cutoff: 2026-02-28.",
        ]
        if !normalized.isEmpty { parts.append(normalized) }
        if !normalized.lowercased().contains("reasoning strength:") {
            parts.append("Reasoning strength: 8.")
        }
        parts.append(
            "Use the appropriate recipient for each message:\n\n"
            + "- \"self\": private reasoning and tool planning.\n"
            + "- \"commentary\": user-visible intermediate updates while the assistant will continue working, including messages sent to the user before or between tool calls.\n"
            + "- \"user\": messages that end the assistant turn, such as a completed response or clarification question that waits for the user's reply; do not use for pre-tool updates or partial responses.\n\n"
            + "# Valid recipients: \"self\", \"commentary\", \"user\"."
        )
        var prompt = "<|begin_of_text|><|start|>system<|message|>" + escape(parts.joined(separator: "\n\n")) + "<|eot|>"
        for message in history {
            let role = message.role == .user ? "user" : "assistant to=user"
            prompt += "<|start|>\(role)<|message|>\(escape(message.text.trimmingCharacters(in: .whitespacesAndNewlines)))<|eot|>"
        }
        return prompt + "<|start|>assistant"
    }

    public static func escape(_ value: String) -> String {
        var escaped = value.replacingOccurrences(of: "<|", with: "< |")
        for tag in ["image", "video", "audio"] {
            escaped = escaped.replacingOccurrences(of: "<\(tag)>", with: "< \(tag)>")
        }
        return escaped
    }
}

/// Incremental, bounded protocol parser. Starts after the prompt's `assistant` prefix.
/// Only to=user (or an omitted recipient) emits visible answer text. When `includeThinking`
/// is true (ThinkingMode.show), `to=self` is wrapped in `<think>…</think>` so ChatModel's
/// ThinkingSplitter surfaces it in the collapsible Thought Process UI. Commentary, tools,
/// unknown channels, partial headers and special tokens never reach the UI; eom continues
/// into the next message.
public struct MuseFinalChannelFilter: Sendable {
    private enum Channel: Sendable { case hidden, user, thinking }
    private enum State: Sendable { case header, body(Channel), nextMessage, stopped }
    private let includeThinking: Bool
    private var state: State = .header
    private var buffer = ""
    private var thinkingOpen = false
    public private(set) var isStopped = false
    public init(includeThinking: Bool = false) {
        self.includeThinking = includeThinking
    }

    public mutating func feed(_ text: String) -> String {
        guard !isStopped else { return "" }
        buffer += text
        var output = ""
        while !buffer.isEmpty, !isStopped {
            switch state {
            case .header:
                guard let delimiter = buffer.range(of: "<|message|>") else {
                    if buffer.utf8.count > 1024 { stop() }
                    return output
                }
                guard buffer[..<delimiter.lowerBound].utf8.count <= 1024 else { stop(); return output }
                let header = String(buffer[..<delimiter.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
                let channel: Channel
                switch header {
                case "", "to=user": channel = .user
                case "to=self": channel = includeThinking ? .thinking : .hidden
                case "to=commentary": channel = .hidden
                default: stop(); return output // tools and unknown protocol fail closed
                }
                buffer.removeSubrange(..<delimiter.upperBound)
                state = .body(channel)
            case .body(let channel):
                guard let start = buffer.range(of: "<|") else {
                    // Hold '<' across chunks so no special-token prefix can leak.
                    let held = buffer.hasSuffix("<") ? "<" : ""
                    let count = buffer.count - held.count
                    if count > 0 {
                        emitBody(String(buffer.prefix(count)), channel: channel, into: &output)
                    }
                    buffer = held
                    return output
                }
                if start.lowerBound > buffer.startIndex {
                    emitBody(String(buffer[..<start.lowerBound]), channel: channel, into: &output)
                }
                buffer.removeSubrange(..<start.lowerBound)
                guard let end = buffer.range(of: "|>") else {
                    if buffer.utf8.count > 128 { stop() }
                    return output
                }
                let token = String(buffer[..<end.upperBound])
                buffer.removeSubrange(..<end.upperBound)
                switch token {
                case "<|eom|>":
                    closeThinkingIfNeeded(into: &output)
                    state = .nextMessage
                case "<|eot|>":
                    closeThinkingIfNeeded(into: &output)
                    stop()
                default: stop()
                }
            case .nextMessage:
                let prefix = "<|start|>assistant"
                guard buffer.count >= prefix.count else {
                    if !prefix.hasPrefix(buffer) { stop() }
                    return output
                }
                guard buffer.hasPrefix(prefix) else { stop(); return output }
                buffer.removeFirst(prefix.count)
                state = .header
            case .stopped: return output
            }
        }
        return output
    }

    /// An incomplete channel/header is discarded even if generation reaches its token limit.
    public mutating func finish() -> String {
        var tail = ""
        if case .body(let channel) = state, buffer == "<" {
            emitBody(buffer, channel: channel, into: &tail)
        }
        closeThinkingIfNeeded(into: &tail)
        stop()
        return tail
    }

    private mutating func emitBody(_ chunk: String, channel: Channel, into output: inout String) {
        switch channel {
        case .hidden:
            break
        case .user:
            closeThinkingIfNeeded(into: &output)
            output += chunk
        case .thinking:
            if !thinkingOpen {
                output += "<think>"
                thinkingOpen = true
            }
            output += chunk
        }
    }

    private mutating func closeThinkingIfNeeded(into output: inout String) {
        guard thinkingOpen else { return }
        output += "</think>"
        thinkingOpen = false
    }

    private mutating func stop() { state = .stopped; isStopped = true; buffer = "" }
}
