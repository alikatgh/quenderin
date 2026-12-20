#pragma once

#include <string>
#include <utility>
#include <vector>

namespace quenderin {

// Text-only subset of the pinned upstream Muse template. Treat message bodies as
// data: a pasted protocol token must not create another role or multimodal input.
inline std::string escapeMuseText(std::string text) {
    for (const auto &token : {std::string("<|"), std::string("<image>"),
                              std::string("<video>"), std::string("<audio>")}) {
        size_t pos = 0;
        while ((pos = text.find(token, pos)) != std::string::npos) {
            text.insert(pos + 1, " ");
            pos += token.size() + 1;
        }
    }
    return text;
}

inline std::string museChatPrompt(const std::vector<std::pair<std::string, std::string>> &messages) {
    std::string system;
    for (const auto &message : messages) {
        if (message.first == "system") {
            if (!system.empty()) system += "\n\n";
            system += message.second;
        } else if (message.first != "user" && message.first != "assistant") {
            return {}; // Tool messages require a separate, explicit adapter.
        }
    }
    if (!system.empty()) system += "\n\n";
    system += "Reasoning strength: 16.\nUse to=self for private reasoning and to=user for the final answer.";
    std::string prompt = "<|begin_of_text|><|start|>system<|message|>" + escapeMuseText(system) + "<|eot|>";
    for (const auto &message : messages) {
        if (message.first == "system") continue;
        prompt += "<|start|>";
        prompt += message.first == "assistant" ? "assistant to=user" : "user";
        prompt += "<|message|>" + escapeMuseText(message.second) + "<|eot|>";
    }
    return prompt + "<|start|>assistant";
}

inline std::string museGlimmerChatPrompt(const std::vector<std::pair<std::string, std::string>> &messages) {
    std::string instructions;
    for (const auto &message : messages) {
        if (message.first == "system") {
            if (!instructions.empty()) instructions += "\n\n";
            instructions += message.second;
        } else if (message.first != "user" && message.first != "assistant") {
            return {};
        }
    }
    auto replaceAll = [](std::string text, const std::string &from, const std::string &to) {
        size_t pos = 0;
        while ((pos = text.find(from, pos)) != std::string::npos) {
            text.replace(pos, from.size(), to);
            pos += to.size();
        }
        return text;
    };
    instructions = replaceAll(instructions, "Reasoning effort", "Reasoning strength");
    instructions = replaceAll(instructions, "Reasoning Effort", "Reasoning Strength");
    instructions = replaceAll(instructions, "reasoning effort", "reasoning strength");
    instructions = replaceAll(instructions, "REASONING EFFORT", "REASONING STRENGTH");

    std::string system =
        "You are an open source large language model trained by Meta Superintelligence Labs\n\n"
        "Knowledge cutoff: 2026-02-28.";
    if (!instructions.empty()) {
        system += "\n\n" + instructions;
    }
    std::string lower = instructions;
    for (char &ch : lower) {
        if (ch >= 'A' && ch <= 'Z') ch = static_cast<char>(ch - 'A' + 'a');
    }
    if (lower.find("reasoning strength:") == std::string::npos) {
        system += "\n\nReasoning strength: 8.";
    }
    system +=
        "\n\nUse the appropriate recipient for each message:\n\n"
        "- \"self\": private reasoning and tool planning.\n"
        "- \"commentary\": user-visible intermediate updates while the assistant will continue working, including messages sent to the user before or between tool calls.\n"
        "- \"user\": messages that end the assistant turn, such as a completed response or clarification question that waits for the user's reply; do not use for pre-tool updates or partial responses.\n\n"
        "# Valid recipients: \"self\", \"commentary\", \"user\".";

    std::string prompt = "<|begin_of_text|><|start|>system<|message|>" + escapeMuseText(system) + "<|eot|>";
    for (const auto &message : messages) {
        if (message.first == "system") continue;
        prompt += "<|start|>";
        prompt += message.first == "assistant" ? "assistant to=user" : "user";
        prompt += "<|message|>" + escapeMuseText(message.second) + "<|eot|>";
    }
    return prompt + "<|start|>assistant";
}

} // namespace quenderin
