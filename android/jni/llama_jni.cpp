// JNI bridge: the C++ side of ai.quenderin.core.LlamaEngine's `external fun`s.
// Compiled by the app module's externalNativeBuild (CMake) into libquenderin_llama.so
// for each ABI, linked against llama.cpp. llama.cpp stays C/C++ — this file is the only
// glue. See android/INTEGRATION.md for the build, and keep the llama.h calls in sync
// with the pinned llama.cpp commit (the API moves; this targets the post-2024
// vocab/sampler API). Twin of apple/.../LlamaEngine.swift.
//
// NOTE: not compiled in CI here (no NDK build in this environment) — build it in
// Android Studio. Treated as the on-device cliff, exactly like the iOS xcframework path.

#include <jni.h>
#include "jni_utf8.h"
#include <android/log.h>
#include <string>
#include <vector>
#include <mutex>
#include <memory>
#include <chrono>
#include <algorithm>
#include "llama.h"
#include "ggml-backend.h"     // ggml_backend_load_all_from_path — runtime CPU-variant pick (DOTPROD/I8MM)
#include "ggml.h"             // ggml_threadpool_params (cpumask + strict_cpu)
#include "gguf.h"
#include "llama_generate.h"   // the shared KV-reuse loop (also run on-device by the smoke test)
#include "muse_chat.h"
#include "beam_chat.h"
#include <cstdio>
#include <cstring>

#define LOG_TAG "QuenderinLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

// ggml_threadpool_new/free are GGML_BACKEND_API: with GGML_BACKEND_DL they live ONLY inside the
// dlopened CPU plugin (libggml-cpu-android_armv*.so), not in libggml.so. Linking them from this
// JNI .so is an ld.lld undefined-symbol (the 0.2.0 ship-note). Resolve them the same way
// llama-bench does: ggml_backend_reg_get_proc_address on the registered CPU backend, AFTER
// ggml_backend_load_all_from_path. Null pointers → skip affinity (soft-fail, same as today).
using threadpool_new_fn  = ggml_threadpool_t (*)(struct ggml_threadpool_params *);
using threadpool_free_fn = void (*)(ggml_threadpool_t);
threadpool_new_fn  g_threadpool_new  = nullptr;
threadpool_free_fn g_threadpool_free = nullptr;

void resolve_cpu_threadpool_api() {
    ggml_backend_dev_t cpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    if (!cpu_dev) {
        LOGE("affinity: no CPU backend registered — pinned threadpool unavailable");
        return;
    }
    ggml_backend_reg_t cpu_reg = ggml_backend_dev_backend_reg(cpu_dev);
    g_threadpool_new  = reinterpret_cast<threadpool_new_fn>(
        ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_new"));
    g_threadpool_free = reinterpret_cast<threadpool_free_fn>(
        ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_free"));
    if (!g_threadpool_new || !g_threadpool_free) {
        LOGE("affinity: CPU backend did not export ggml_threadpool_new/free");
        g_threadpool_new = nullptr;
        g_threadpool_free = nullptr;
        return;
    }
    LOGI("affinity: threadpool API resolved via CPU backend registry");
}

// llama.cpp added n_vocab as the FIRST arg of llama_sampler_init_penalties (5 args) after the
// vendored pin (4 args). CI + android/verify-llama-link.sh build against ggml-org HEAD, the app
// against the pin — so this keeps BOTH compiling (detected in scripts/check-jni-syntax.sh, which
// defines QUENDERIN_LLAMA_PENALTIES_VOCAB for the 5-arg form).
static inline llama_sampler* init_penalties(const llama_vocab* vocab, int last_n, float repeat,
                                            float freq, float present) {
#ifdef QUENDERIN_LLAMA_PENALTIES_VOCAB
    return llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), last_n, repeat, freq, present);
#else
    (void) vocab;
    return llama_sampler_init_penalties(last_n, repeat, freq, present);
#endif
}

// Route llama.cpp/ggml's own logs (model metadata, tensor loading, decode diagnostics) into Android
// logcat under LOG_TAG — otherwise they go to stderr and are INVISIBLE on-device, which is exactly
// what made an on-device "chat won't answer" impossible to diagnose. Registered once at backend init.
void android_llama_log(ggml_log_level level, const char* text, void* /*user*/) {
    if (!text) return;
    int prio = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
             : level == GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                                             : ANDROID_LOG_INFO;
    __android_log_print(prio, LOG_TAG, "%s", text);
}

// Shared by load/decode callbacks. No thread-local JNIEnv crosses a native worker boundary.
struct SpecialistControl {
    JavaVM* vm = nullptr;
    jobject owner = nullptr;
    jfieldID cancel = nullptr;
    const std::chrono::steady_clock::time_point deadline;
    SpecialistControl(JNIEnv* env, jobject thiz, int seconds) : deadline(std::chrono::steady_clock::now() + std::chrono::seconds(seconds)) {
        env->GetJavaVM(&vm); owner = env->NewGlobalRef(thiz);
        jclass cls = env->GetObjectClass(thiz); cancel = env->GetFieldID(cls, "cancelRequested", "Z"); env->DeleteLocalRef(cls);
    }
    bool cancelled() const {
        if (std::chrono::steady_clock::now() >= deadline || !vm || !owner || !cancel) return true;
        JNIEnv* env = nullptr;
        const jint state = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        const bool attach = state == JNI_EDETACHED;
        if (attach && vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return true;
        if (!env) return true;
        const bool stopped = env->GetBooleanField(owner, cancel) == JNI_TRUE;
        if (attach) vm->DetachCurrentThread();
        return stopped;
    }
    ~SpecialistControl() {
        if (!vm || !owner) return;
        JNIEnv* env = nullptr; const bool attach = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED;
        if (attach && vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        if (env) env->DeleteGlobalRef(owner);
        if (attach) vm->DetachCurrentThread();
    }
};

// Everything one loaded model needs. The opaque jlong handle is a pointer to this.
struct LlamaHandle {
    llama_model*   model   = nullptr;
    llama_context* ctx     = nullptr;
    llama_sampler* sampler = nullptr;
    // Pinned ggml threadpool (big-core affinity). Freed in nativeFree; null when affinity setup
    // was skipped (sysfs missing, threadpool API failed, or n_threads <= 0).
    ggml_threadpool_t threadpool = nullptr;
    // The n_ctx actually used after q8_0→F16 fallback (may be smaller than the Kotlin request).
    uint32_t nCtx = 0;
    int kvCacheNativeId = 0;
    // The exact tokens resident in the KV cache (prior prompt + reply) — lets the next chat turn
    // decode only the new suffix instead of re-prefilling the whole history (mirrors KVCacheReuse).
    // Empty on a fresh handle (each load); reset implicitly because nativeFree deletes the handle.
    std::vector<llama_token> cached;
    // Set true by the last generate() when it stopped at maxTokens (not EOG/cancel). Chat "Continue".
    bool hitTokenCap = false;
    bool muse = false;
    bool muse_glimmer = false;
    bool beam = false;
    std::unique_ptr<SpecialistControl> specialist;
};

// Pin decode workers to the N fastest cores (by cpuinfo_max_freq) so the scheduler can't park a
// matmul thread on a LITTLE core mid-generation — the #4 lever from the PocketPal/llama.rn OSS
// audit. Builds a ggml_threadpool with strict_cpu + a filled cpumask and attaches it to the
// context. Returns the pool (caller owns + frees) or null on any soft failure (affinity is an
// optimization — never block model load over it). Twin of Kotlin ThreadPlanner.bestCoreIndices.
ggml_threadpool_t pin_threads(llama_context* ctx, int n_threads) {
    if (!ctx || n_threads <= 0 || !g_threadpool_new) return nullptr;

    struct Core { int id; long freq; };
    std::vector<Core> cores;
    cores.reserve(16);
    for (int i = 0; i < GGML_MAX_N_THREADS; ++i) {
        char path[96];
        std::snprintf(path, sizeof(path),
                      "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        FILE* f = std::fopen(path, "r");
        if (!f) continue;
        long freq = 0;
        if (std::fscanf(f, "%ld", &freq) == 1 && freq > 0) cores.push_back({i, freq});
        std::fclose(f);
    }

    ggml_threadpool_params tpp = ggml_threadpool_params_default(n_threads);
    if (!cores.empty()) {
        std::sort(cores.begin(), cores.end(),
                  [](const Core& a, const Core& b) {
                      return a.freq != b.freq ? a.freq > b.freq : a.id < b.id;
                  });
        std::memset(tpp.cpumask, 0, sizeof(tpp.cpumask));
        const int n = std::min(n_threads, (int) cores.size());
        for (int i = 0; i < n; ++i) {
            if (cores[i].id >= 0 && cores[i].id < GGML_MAX_N_THREADS) {
                tpp.cpumask[cores[i].id] = true;
            }
        }
        tpp.strict_cpu = true;
        tpp.n_threads  = n_threads;
        LOGI("affinity: pinned %d threads to top-%d cores (fastest first)", n_threads, n);
    } else {
        LOGI("affinity: no cpufreq sysfs — using default (unpinned) threadpool of %d", n_threads);
    }

    ggml_threadpool_t tp = g_threadpool_new(&tpp);
    if (!tp) {
        LOGE("affinity: ggml_threadpool_new failed — decode will use the auto pool");
        return nullptr;
    }
    // Same pool for generate + batch (prefill); a second pool would double residency for little gain.
    llama_attach_threadpool(ctx, tp, tp);
    return tp;
}

std::once_flag g_backend_once;  // llama_backend_init exactly once per process, race-free (H6)

// Tokenize `text` with the model's vocab.
std::vector<llama_token> tokenize(const llama_vocab* vocab, const std::string& text, bool add_bos) {
    const int n = -llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, add_bos, true);
    // The zero-capacity probe returns -(needed); n is the token count. Guard n <= 0: empty text yields 0
    // (→ empty result), and a future llama.cpp whose probe returns a POSITIVE value would make n negative —
    // passed to vector(n) as size_t it requests ~SIZE_MAX elements and crashes the process. Fail to an
    // empty tokenization instead of a bad_alloc. (adversarial-verify P3.)
    if (n <= 0) return {};
    std::vector<llama_token> tokens(n);
    llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), tokens.data(), n, add_bos, true);
    return tokens;
}

// Strict standard UTF-8 output, including supplementary Unicode characters.
jstring make_jstring(JNIEnv* env, const std::string& s) { return quenderin::jni::java_string(env, s); }

// Run generation with the handle's sampler (top-p + temperature, built in nativeLoad). If
// `env`/`sink` are non-null, push each piece to sink.onToken(). `failed` is set true only on a
// genuine, unrecoverable decode failure (never on a graceful context-limit stop) — see
// generateWithKVReuse's contract in llama_generate.h.
// `thiz` is the LlamaEngine instance; its boolean `cancelRequested` field is polled each token so
// a model switch can interrupt a running generation (audit M3).
//
// The decode loop itself (KV-reuse + strict mirror lockstep) lives in the shared `generateWithKVReuse`
// (llama_generate.h) so the on-device smoke test runs the EXACT same code. This function is the thin
// JNI adapter: tokenize, resolve the Java callbacks, and supply emit/cancel lambdas.
// `override_sampler` (default null) lets a single call decode with a PER-CALL sampler instead of the
// load-time `h->sampler` — used by nativeCompleteWithGrammar so a grammar-constrained agent decode can
// mask illegal tokens. The caller owns the override sampler's lifetime (builds + frees it).
// Per-generation "did we hit max_tokens?" flag read by Kotlin after completeChat (Continue UI).
// Stored on the handle so we don't need a new JNI out-param on every native method.
// Reset at the start of each generate(); observed after it returns.
std::string generate(LlamaHandle* h, const std::string& prompt, int max_tokens,
                     JNIEnv* env, jobject sink, jobject thiz, bool& failed,
                     llama_sampler* override_sampler = nullptr,
                     quenderin::GenerationPerformance* performance = nullptr,
                     bool requires_full_prompt = false) {
    const llama_vocab* vocab = llama_model_get_vocab(h->model);
    h->hitTokenCap = false;

    // The Muse adapter already writes its explicit begin_of_text token.
    std::vector<llama_token> newTokens = tokenize(vocab, prompt, !h->muse && !h->muse_glimmer && !h->beam && !h->specialist);
    LOGI("generate: prompt_bytes=%zu tokens=%zu max_tokens=%d cached=%zu", prompt.size(), newTokens.size(), max_tokens, h->cached.size());
    if (newTokens.empty()) return std::string();
    if (h->specialist && (max_tokens != 512 || newTokens.size() + 512 > llama_n_ctx(h->ctx))) { failed = true; return {}; }
    if (h->beam && (int)newTokens.size() > quenderin::promptTokenLimit((int)llama_n_ctx(h->ctx), max_tokens)) {
        failed = true; return {};
    }


    jmethodID on_token = nullptr;
    if (env && sink) {
        jclass cls = env->GetObjectClass(sink);
        on_token = env->GetMethodID(cls, "onToken", "(Ljava/lang/String;)V");
        env->DeleteLocalRef(cls);   // L3: don't pin the class local-ref for the whole stream
        // A failed lookup (R8/ProGuard rename or signature drift) leaves a pending NoSuchMethodError.
        // on_token==null is HANDLED (emit() falls back to accumulate), but the pending exception must be
        // cleared or the NEXT JNI call in the token loop is UB → ART aborts the whole process.
        if (!on_token && env->ExceptionCheck()) env->ExceptionClear();
    }

    // Resolve the cancellation field once; polled lock-free each token (M3).
    jfieldID cancel_fid = nullptr;
    // Resolve LlamaEngine.recommendedThreads() once; called every ~32 tokens by generateWithKVReuse's
    // thermalPoll so a long generation sheds threads as the SoC heats (mirrors iOS's in-flight
    // ThermalGovernor — was previously applied only once, at nativeLoad time).
    jmethodID recommended_threads_mid = nullptr;
    if (env && thiz) {
        jclass tcls = env->GetObjectClass(thiz);
        cancel_fid = env->GetFieldID(tcls, "cancelRequested", "Z");
        recommended_threads_mid = env->GetMethodID(tcls, "recommendedThreads", "()I");
        env->DeleteLocalRef(tcls);
        // Both are OPTIONAL (null-checked at their use sites: cancelled()/thermalPoll). A failed lookup
        // (renamed/removed member) leaves a pending NoSuchField/MethodError; clear it here or the decode
        // loop's next JNI call is UB → ART aborts the process. Same rule as thermalPoll's Q-338 guard.
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    auto emit = [&](const std::string& p) -> bool {
        if (!on_token) return true;                     // non-streaming (nativeComplete): accumulate only
        jstring js = make_jstring(env, p);              // null on OOM (H5) — skip, keep going
        if (js) {
            env->CallVoidMethod(sink, on_token, js);
            env->DeleteLocalRef(js);
        }
        // If onToken threw, a JNI exception is now pending; the next JNI call would be UB and ART aborts
        // the whole process. Stop so it propagates cleanly (C3).
        return !env->ExceptionCheck();
    };
    auto cancelled = [&]() -> bool {
        return (h->specialist && h->specialist->cancelled()) || (cancel_fid && env->GetBooleanField(thiz, cancel_fid));   // interrupted by a switch/cancel (M3)
    };

    // Only call llama_set_n_threads when the recommendation actually CHANGES (like iOS's governor,
    // which returns nil unless the level differs) — avoids a redundant native call every 32 tokens.
    int last_threads = 0;
    auto thermalPoll = [&]() -> int {
        if (!recommended_threads_mid) return 0;
        int n = env->CallIntMethod(thiz, recommended_threads_mid);
        // Q-338: recommendedThreads() is a Java upcall — if it threw, a JNI exception is now pending and
        // the NEXT JNI call (cancelled()/emit(), same token loop) would be UB → ART aborts the whole
        // process. Unlike emit's C3 path (a CRITICAL callback, which propagates by stopping), thermalPoll
        // is a non-critical optimization: clear the exception and skip this adjustment so generation
        // continues rather than crashing over a thread-count hint.
        if (env->ExceptionCheck()) { env->ExceptionClear(); return 0; }
        if (n <= 0 || n == last_threads) return 0;
        last_threads = n;
        return n;
    };

    llama_sampler* active_sampler = override_sampler ? override_sampler : h->sampler;
    bool hitCap = false;
    std::string result = quenderin::generateWithKVReuse(h->ctx, vocab, active_sampler, newTokens, max_tokens,
                                                         h->cached, emit, cancelled, &failed, thermalPoll, &hitCap, performance,
                                                         requires_full_prompt);
    h->hitTokenCap = hitCap;
    LOGI("generate: done failed=%d hitCap=%d out_bytes=%zu", (int) failed, (int) hitCap, result.size());
    return result;
}

LlamaHandle* as_handle(jlong h) { return reinterpret_cast<LlamaHandle*>(h); }

// Throw a Java OutOfMemoryError (returns nullptr) so a marshaling failure surfaces as an error
// the UI can show, instead of a silent empty reply (audit L3).
jstring throw_oom(JNIEnv* env, const char* msg) {
    if (env->ExceptionCheck()) return nullptr;
    jclass cls = env->FindClass("java/lang/OutOfMemoryError");
    if (cls) env->ThrowNew(cls, msg);
    return nullptr;
}

// Throw when generateWithKVReuse reports a genuine, unrecoverable decode failure — so the Kotlin
// side (and the UI above it) sees a real error instead of an empty string indistinguishable from a
// legitimate empty reply (audit H2).
jstring throw_generation_failed(JNIEnv* env, const char* msg) {
    if (env->ExceptionCheck()) return nullptr;
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls) env->ThrowNew(cls, msg);
    return nullptr;
}

// Split `s` on the single-char delimiter `sep`.
std::vector<std::string> splitOn(const std::string& s, char sep) {
    std::vector<std::string> out;
    size_t start = 0;
    while (true) {
        size_t pos = s.find(sep, start);
        if (pos == std::string::npos) { out.push_back(s.substr(start)); break; }
        out.push_back(s.substr(start, pos - start));
        start = pos + 1;
    }
    return out;
}

// Turn the structured conversation into the prompt string the model was actually TRAINED on, using its
// OWN chat template embedded in the GGUF (llama_model_chat_template) via llama_chat_apply_template — e.g.
bool hasUnclosedThinkTag(const std::string& text) {
    size_t lastOpen = text.rfind("<think>");
    if (lastOpen == std::string::npos) return false;
    size_t lastClose = text.rfind("</think>");
    return lastClose == std::string::npos || lastClose < lastOpen;
}

bool promptEndsInsideThinking(const std::string& prompt, const std::string& withoutAssistant) {
    if (!withoutAssistant.empty() && prompt.size() > withoutAssistant.size() &&
        prompt.compare(0, withoutAssistant.size(), withoutAssistant) == 0) {
        return hasUnclosedThinkTag(prompt.substr(withoutAssistant.size()));
    }
    if (prompt.empty()) return false;
    static const char* const kTurnMarkers[] = {
        "<|im_start|>assistant",
        "<|im_end|>",
        "<|start_header_id|>assistant<|end_header_id|>",
        "<|eot_id|>",
        "<start_of_turn>model",
        "<start_of_turn>assistant",
        "<end_of_turn>",
        "<｜Assistant｜>",
        "<|Assistant|>",
        "<|assistant|>",
        "<|end|>",
        "[/INST]",
        "</s>",
        "\nAssistant:",
        "\nassistant:",
        "\rAssistant:",
        "\rassistant:",
    };
    size_t boundaryEnd = std::string::npos;
    for (const char* marker : kTurnMarkers) {
        size_t len = std::strlen(marker);
        size_t idx = prompt.rfind(marker);
        if (idx != std::string::npos) {
            size_t end = idx + len;
            if (boundaryEnd == std::string::npos || end > boundaryEnd) boundaryEnd = end;
        }
    }
    static const char* const kLeadingMarkers[] = {"Assistant:", "assistant:"};
    for (const char* marker : kLeadingMarkers) {
        size_t len = std::strlen(marker);
        if (prompt.size() >= len && prompt.compare(0, len, marker) == 0) {
            if (boundaryEnd == std::string::npos || len > boundaryEnd) boundaryEnd = len;
        }
    }
    if (boundaryEnd != std::string::npos) {
        return hasUnclosedThinkTag(prompt.substr(boundaryEnd));
    }
    size_t start = 0;
    while (start < prompt.size() && (prompt[start] == ' ' || prompt[start] == '\t' ||
                                     prompt[start] == '\n' || prompt[start] == '\r')) {
        ++start;
    }
    const char* openTag = "<think>";
    constexpr size_t openTagLen = 7;
    if (prompt.size() - start < openTagLen || prompt.compare(start, openTagLen, openTag) != 0) {
        return false;
    }
    return hasUnclosedThinkTag(prompt.substr(start));
}

// Qwen's `<|im_start|>…<|im_end|>`, Llama-3's `<|start_header_id|>…<|eot_id|>`. This is what makes the model
// answer as an assistant AND emit its end-of-turn token, so generation STOPS after a short reply instead
// of running to max_tokens (the multi-second-per-reply slowness). `payload` is role\x1Ftext records joined
// by \x1E (system first). Falls back to a plain "User:/Assistant:" prompt if the model has no template.
std::string buildChatPrompt(llama_model* model, const std::string& payload, bool& templated, bool disableThinking,
                            bool* startsInsideThinkingOut = nullptr) {
    templated = false;
    if (startsInsideThinkingOut) *startsInsideThinkingOut = false;
    std::vector<std::pair<std::string, std::string>> msgs;
    for (const auto& rec : splitOn(payload, '\x1E')) {
        if (rec.empty()) continue;
        auto rt = splitOn(rec, '\x1F');
        if (rt.size() == 2) msgs.emplace_back(rt[0], rt[1]);
    }
    if (msgs.empty()) return std::string();

    char architecture[64] = {};
    if (llama_model_meta_val_str(model, "general.architecture", architecture, sizeof(architecture)) > 0
        && std::strcmp(architecture, "muse-spark") == 0) {
        templated = true;
        return quenderin::museChatPrompt(msgs);
    }

    if (std::strcmp(architecture, "muse-glimmer") == 0) {
        templated = true;
        return quenderin::museGlimmerChatPrompt(msgs);
    }

    if (std::strcmp(architecture, "beam") == 0) {
        templated = true;
        return quenderin::beamChatPrompt(msgs);
    }

    const char* tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl) {
        std::vector<llama_chat_message> cm;
        cm.reserve(msgs.size());
        for (const auto& m : msgs) cm.push_back({m.first.c_str(), m.second.c_str()});
        size_t est = 512;
        for (const auto& m : msgs) est += m.first.size() + m.second.size();
        auto applyTmpl = [&](bool addAss) -> std::string {
            std::vector<char> buf(est * 2);
            int32_t n = llama_chat_apply_template(tmpl, cm.data(), cm.size(), addAss, buf.data(), (int32_t) buf.size());
            if (n > (int32_t) buf.size()) {
                buf.resize(n);
                n = llama_chat_apply_template(tmpl, cm.data(), cm.size(), addAss, buf.data(), n);
            }
            return n > 0 ? std::string(buf.data(), (size_t) n) : std::string();
        };
        std::string withoutAssistant = applyTmpl(false);
        std::string result = applyTmpl(true);
        if (!result.empty()) {
            // Turn OFF extended reasoning for "thinking" models (Qwen3, DeepSeek-R1). By default they emit
            // a long <think>…</think> chain BEFORE the answer — on a phone that's tens of seconds per reply
            // AND the user reads raw reasoning instead of the response. Closing an EMPTY think block right
            // after the assistant turn makes the model answer directly (Qwen3's `enable_thinking=false`
            // behaviour). Detected by the model's template gating <think>/enable_thinking; other models are
            // untouched. Normalize whether or not the applied template already opened a <think> (including
            // non-empty pre-opened assistant prefixes) while ignoring literal tags in earlier user messages.
            std::string t(tmpl);
            if (disableThinking &&
                (t.find("enable_thinking") != std::string::npos || t.find("<think>") != std::string::npos)) {
                bool openUnclosed = promptEndsInsideThinking(result, withoutAssistant);
                result += openUnclosed ? "\n</think>\n\n" : "<think>\n\n</think>\n\n";
            }
            if (startsInsideThinkingOut) {
                *startsInsideThinkingOut = promptEndsInsideThinking(result, withoutAssistant);
            }
            templated = true;
            return result;
        }
    }

    // Fallback: the old flat prompt (still works, just no early-stop benefit).
    std::string flat;
    for (const auto& m : msgs) {
        if (m.first == "system") { flat += m.second; flat += "\n\n"; }
        else { flat += (m.first == "user" ? "User: " : "Assistant: "); flat += m.second; flat += "\n"; }
    }
    flat += "Assistant:";
    return flat;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeSupportsPerformance(JNIEnv*, jclass) { return JNI_TRUE; }

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeRegisteredRuntime(JNIEnv* env, jclass) {
#if defined(QUENDERIN_PRISM_LLAMA) && QUENDERIN_PRISM_LLAMA
    return make_jstring(env, "prism");
#else
    return make_jstring(env, "llama");
#endif
}

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeSupportsBeam(JNIEnv*, jclass) {
#if defined(QUENDERIN_BEAM_LLAMA) && QUENDERIN_BEAM_LLAMA
    return quenderin_beam_runtime_abi() == 1 ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeSupportsWeeklyText(JNIEnv*, jclass) {
#if defined(QUENDERIN_WEEKLY_TEXT_LLAMA) && QUENDERIN_WEEKLY_TEXT_LLAMA
    return quenderin_weekly_text_runtime_abi() == 1 ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeSupportsMuse(JNIEnv* /*env*/, jclass /*clazz*/) {
#if defined(QUENDERIN_MUSE_LLAMA) && QUENDERIN_MUSE_LLAMA
    return quenderin_muse_spark_runtime_abi() == 1 ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeSupportsBonsai(JNIEnv* /*env*/, jclass /*clazz*/) {
#if defined(QUENDERIN_PRISM_LLAMA) && QUENDERIN_PRISM_LLAMA
    // Never probe custom numeric enum values in an older library. Enumerate its valid type range.
    bool hasPTQ1 = false;
    bool hasPQ2 = false;
    for (int i = 0; i < GGML_TYPE_COUNT; ++i) {
        const char* name = ggml_type_name(static_cast<ggml_type>(i));
        if (!name) continue;
        if (std::strcmp(name, "ptq1_0") == 0 || std::strcmp(name, "PTQ1_0") == 0) hasPTQ1 = true;
        if (std::strcmp(name, "pq2_0") == 0 || std::strcmp(name, "PQ2_0") == 0) hasPQ2 = true;
    }
    return hasPTQ1 && hasPQ2 ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeLoadWithF16Retry(JNIEnv* env, jobject thiz,
                                              jstring model_path, jint context_tokens, jint threads,
                                              jint kv_cache_quant, jfloat temperature, jfloat top_p,
                                              jint gpu_layers, jstring native_lib_dir,
                                              jboolean verified_muse, jboolean verified_beam, jboolean verified_hy, jboolean verified_granite,
                                              jint f16_retry_context) {
    // The app's nativeLibraryDir, where Gradle unpacked the ggml CPU-variant backends
    // (libggml-cpu-android_armv*.so). Loaded once; ggml scores them against the live CPU and
    // registers the best (e.g. armv8.6 DOTPROD+I8MM on an S23) — the fast matmul kernels a single
    // generic arm64 build never used. Empty string → statically-linked default (old builds, tests).
    std::string libDir;
    if (native_lib_dir) {
        if (const char* d = quenderin::jni::get_chars(env, native_lib_dir, 16384)) {
            libDir = d;
            quenderin::jni::release_chars(d);
        }
    }
    if (env->ExceptionCheck()) return 0;
    std::call_once(g_backend_once, [&libDir] {
        llama_log_set(android_llama_log, nullptr);   // llama.cpp logs → logcat, before anything loads
        if (!libDir.empty()) {
            ggml_backend_load_all_from_path(libDir.c_str());
        }
        LOGI("backends: %zu device(s) after variant scan of '%s'", ggml_backend_dev_count(), libDir.c_str());
        if (ggml_backend_dev_count() == 0) {
            // Variant scan found nothing usable (unexpected) — fall back to the default search
            // (executable dir / GGML_BACKEND_DIR) rather than failing every model load.
            ggml_backend_load_all();
            LOGI("backends: %zu device(s) after fallback load_all", ggml_backend_dev_count());
        }
        llama_backend_init();
        resolve_cpu_threadpool_api();
    });

    const char* path = quenderin::jni::get_chars(env, model_path, 16384);
    if (!path) return 0;   // OOM (H4)
    // Inspect metadata before allocating tensors. A renamed metadata-only shard
    // must not bypass Kotlin's manifest, capability, or memory checks.
    gguf_init_params metadata_params = {};
    metadata_params.no_alloc = true;
    gguf_context* metadata = gguf_init_from_file(path, metadata_params);
    if (!metadata) {
        quenderin::jni::release_chars(path);
        return 0;
    }
    const int64_t architecture_key = gguf_find_key(metadata, "general.architecture");
    const bool is_muse = architecture_key >= 0
        && gguf_get_kv_type(metadata, architecture_key) == GGUF_TYPE_STRING
        && std::strcmp(gguf_get_val_str(metadata, architecture_key), "muse-spark") == 0;
    const bool is_muse_glimmer = architecture_key >= 0
        && gguf_get_kv_type(metadata, architecture_key) == GGUF_TYPE_STRING
        && std::strcmp(gguf_get_val_str(metadata, architecture_key), "muse-glimmer") == 0;
    const bool is_beam = architecture_key >= 0
        && gguf_get_kv_type(metadata, architecture_key) == GGUF_TYPE_STRING
        && std::strcmp(gguf_get_val_str(metadata, architecture_key), "beam") == 0;
    const bool is_hy = architecture_key >= 0
        && gguf_get_kv_type(metadata, architecture_key) == GGUF_TYPE_STRING
        && std::strcmp(gguf_get_val_str(metadata, architecture_key), "hy_v3") == 0;
    const bool is_granite = architecture_key >= 0 && gguf_get_kv_type(metadata, architecture_key) == GGUF_TYPE_STRING
        && std::strcmp(gguf_get_val_str(metadata, architecture_key), "graniteswitch") == 0;
    const int64_t granite_layers = gguf_find_key(metadata, "graniteswitch.block_count");
    const int64_t granite_embedding = gguf_find_key(metadata, "graniteswitch.embedding_length");
    const bool granite_shape = granite_layers >= 0 && granite_embedding >= 0
        && gguf_get_kv_type(metadata, granite_layers) == GGUF_TYPE_UINT32 && gguf_get_val_u32(metadata, granite_layers) == 40
        && gguf_get_kv_type(metadata, granite_embedding) == GGUF_TYPE_UINT32 && gguf_get_val_u32(metadata, granite_embedding) == 4096;
    bool beam_capable = false;
#if defined(QUENDERIN_BEAM_LLAMA) && QUENDERIN_BEAM_LLAMA
    beam_capable = quenderin_beam_runtime_abi() == 1;
#endif
    bool granite_capable = false;
#if defined(QUENDERIN_PRISM_LLAMA) && QUENDERIN_PRISM_LLAMA && defined(QUENDERIN_WEEKLY_TEXT_LLAMA) && QUENDERIN_WEEKLY_TEXT_LLAMA
    granite_capable = quenderin_weekly_text_runtime_abi() == 1;
#endif
    const bool split_model = gguf_find_key(metadata, "split.count") >= 0;
    gguf_free(metadata);
    if ((is_granite != (verified_granite == JNI_TRUE)) || (is_granite && (!granite_capable || !granite_shape || split_model || gpu_layers != 0 || context_tokens != 4096 || threads < 1 || threads > 8))
        || (is_hy != (verified_hy == JNI_TRUE)) || (is_hy && (split_model || gpu_layers != 0 || context_tokens != 4096 || threads < 1 || threads > 8 || temperature != 0))
        || (is_beam && !beam_capable) || is_muse != (verified_muse == JNI_TRUE) || is_beam != (verified_beam == JNI_TRUE)
        || (split_model && verified_muse != JNI_TRUE && verified_beam != JNI_TRUE)) {
        LOGE("model requires a verified Muse manifest before loading");
        quenderin::jni::release_chars(path);
        jclass error = env->FindClass("java/lang/IllegalStateException");
        if (error) env->ThrowNew(error, "Split models require the verified Muse catalog entry and full artifact set.");
        return 0;
    }
    LOGI("nativeLoad: path=%s n_ctx=%d threads=%d gpu_layers=%d kv_quant=%d", path, context_tokens, threads, gpu_layers, kv_cache_quant);

    std::unique_ptr<SpecialistControl> specialist;
    if (is_hy || is_granite) {
        specialist = std::make_unique<SpecialistControl>(env, thiz, is_granite ? 300 : 60);
        if (env->ExceptionCheck() || specialist->cancelled()) { quenderin::jni::release_chars(path); return 0; }
    }
    llama_model_params mp = llama_model_default_params();
    if (specialist) {
        mp.progress_callback = [](float, void* data) { return !static_cast<SpecialistControl*>(data)->cancelled(); };
        mp.progress_callback_user_data = specialist.get();
    }
    // GPU layers come from the Kotlin GpuOffloadPlanner (Adreno → all layers, else 0/CPU). A CPU-only
    // build (no Vulkan backend) clamps to 0 via the planner; even if it didn't, llama.cpp treats a
    // positive n_gpu_layers with no GPU backend as a no-op, so this can't fail a CPU build.
    mp.n_gpu_layers = gpu_layers; // mobile uses unified memory → all-or-nothing, no VRAM fit problem
    // Jetsam/LMK guard (this project's target class — memory-tight phones under background pressure):
    // mmap keeps weights pageable (fast cold start, OS-reclaimable); mlock is explicitly OFF so we
    // never wire multi-GB resident, which is exactly what triggers a low-memory kill on app switch.
    //
    // llama.cpp API: older pins use bool use_mmap/use_mlock; HEAD replaced them with
    // enum llama_load_mode (LLAMA_LOAD_MODE_MMAP == mmap, no mlock — the safe default we pin).
    // QUENDERIN_LLAMA_LOAD_MODE is set by CMake / check-jni-syntax.sh when the header has load_mode.
#if defined(QUENDERIN_LLAMA_LOAD_MODE) && QUENDERIN_LLAMA_LOAD_MODE
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;
#else
    mp.use_mmap = true;
    mp.use_mlock = false;
#endif
    llama_model* model = llama_model_load_from_file(path, mp);
    quenderin::jni::release_chars(path);
    if (!model) { LOGE("model load failed"); return 0; }

    if (specialist && specialist->cancelled()) { llama_model_free(model); return 0; }
    llama_context_params cp = llama_context_default_params();
    if (specialist) {
        cp.abort_callback = [](void* data) { return static_cast<SpecialistControl*>(data)->cancelled(); };
        cp.abort_callback_data = specialist.get();
    }
    cp.n_ctx     = context_tokens > 0 ? (uint32_t) context_tokens : 4096;
    cp.n_threads = threads > 0 ? threads : 0; // 0 → llama.cpp picks
    cp.n_threads_batch = cp.n_threads;         // prefill (prompt processing) used the default otherwise —
                                                // iOS sets both; leaving this unset made prefill slower
    // Explicit prefill batch sizes (OSS audit: every surveyed llama.cpp mobile app sets 512/512).
    // Never exceed n_ctx on tight devices where the budgeter picked a small window.
    cp.n_batch  = std::min<uint32_t>(512, cp.n_ctx);
    cp.n_ubatch = cp.n_batch;
    // Flash Attention EXPLICITLY on AUTO (twin of iOS LlamaEngine.loadLocked): llama.cpp enables
    // it whenever the model supports it, and resolves to disabled — not a hard failure — when it
    // can't. The pinned llama.cpp's default already IS auto, but that default was `false` in older
    // versions; pin the behavior instead of trusting a default that has changed before.
    cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
    // Quantize the KV cache on memory-tight devices (KVCacheType.nativeId: 0 f16, 1 q8_0). NB: in
    // modern llama.cpp a QUANTIZED V-cache requires Flash Attention — fine wherever FA auto-enables;
    // the retry below covers models where AUTO resolves to disabled. The Kotlin side already sized
    // n_ctx for this dtype, so the smaller per-token cost buys back context instead of memory.
    if (kv_cache_quant == 1) {
        cp.type_k = GGML_TYPE_Q8_0;
        cp.type_v = GGML_TYPE_Q8_0;
    }
    llama_context* ctx = llama_init_from_model(model, cp);
    if (!ctx && kv_cache_quant == 1 && f16_retry_context != 0) {
        // Quantized V-cache without Flash Attention support → init fails. Retry with f16 KV (more
        // memory, always valid) rather than failing the load on exactly the memory-tight devices
        // that picked q8_0. Twin of iOS LlamaEngine.loadLocked's fallback.
        LOGE("context init failed with q8_0 KV cache — retrying with f16 (model likely lacks flash-attention support)");
        cp.type_k = GGML_TYPE_F16;
        cp.type_v = GGML_TYPE_F16;
        // Manual sizing supplies the f16 budget directly. Auto keeps the historical ratio.
        cp.n_ctx = f16_retry_context > 0 ? static_cast<uint32_t>(f16_retry_context)
            : std::max<uint32_t>(512, static_cast<uint32_t>(cp.n_ctx * 0.53f));
        cp.n_batch  = std::min<uint32_t>(cp.n_batch, cp.n_ctx);
        cp.n_ubatch = cp.n_batch;
        ctx = llama_init_from_model(model, cp);
    }
    if (!ctx) { LOGE("context init failed"); llama_model_free(model); return 0; }

    // Sampler chain matching shared/sampling-profiles.json → chat + iOS GenerationOptions:
    //   penalties (rep 1.1 / last-n 256) → top_k 40 → top-p → temperature → dist
    // The repetition penalty is what keeps Q2-class small models from looping the same paragraph.
    // temperature <= 0 → deterministic greedy (honored), still with the penalty stage first.
    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    constexpr float kRepeatPenalty = 1.1f;
    constexpr int   kRepeatLastN   = 256;
    constexpr int   kChatTopK      = 40;   // sampling-profiles.json chat.top_k
    llama_sampler_chain_add(sampler, init_penalties(llama_model_get_vocab(model), kRepeatLastN, kRepeatPenalty, 0.0f, 0.0f));
    if (temperature > 0.0f) {
        if (kChatTopK > 0) llama_sampler_chain_add(sampler, llama_sampler_init_top_k(kChatTopK));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    }

    // Pin workers to big cores (strict_cpu + cpumask). Soft-fail: null pool is fine.
    const int pin_n = threads > 0 ? (int) threads : (int) cp.n_threads;
    ggml_threadpool_t tp = pin_threads(ctx, pin_n > 0 ? pin_n : 1);

    // Warm the context ONCE here, off the user's critical path (load runs at launch / model switch),
    // so the first message doesn't pay weight page-in + kernel init inside its time-to-first-token.
    // Uses the pinned threadpool above, so the pages land on the cores that will decode.
    if (!specialist) {
        const auto w0 = std::chrono::steady_clock::now();
        const int wrc = quenderin::warmupContext(ctx, llama_model_get_vocab(model));
        LOGI("nativeLoad: warmup rc=%d in %.0f ms", wrc,
             std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - w0).count());
    }

    auto* h = new LlamaHandle{};
    h->model = model;
    h->muse = is_muse;
    h->muse_glimmer = is_muse_glimmer;
    h->beam = is_beam;
    h->specialist = std::move(specialist);
    h->ctx = ctx;
    h->sampler = sampler;
    h->threadpool = tp;
    h->nCtx = llama_n_ctx(ctx);
    h->kvCacheNativeId = cp.type_k == GGML_TYPE_Q8_0 ? 1 : 0;
    LOGI("nativeLoad: OK, handle=%p n_ctx=%u affinity=%s", (void*) h, cp.n_ctx, tp ? "on" : "off");
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT jlong JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeLoad(JNIEnv* env, jobject thiz,
                                              jstring model_path, jint context_tokens, jint threads,
                                              jint kv_cache_quant, jfloat temperature, jfloat top_p,
                                              jint gpu_layers, jstring native_lib_dir,
                                              jboolean verified_muse, jboolean verified_beam,
                                              jboolean verified_hy, jboolean verified_granite) {
    return Java_ai_quenderin_core_LlamaEngine_nativeLoadWithF16Retry(env, thiz, model_path,
        context_tokens, threads, kv_cache_quant, temperature, top_p, gpu_layers, native_lib_dir,
        verified_muse, verified_beam, verified_hy, verified_granite, -1);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeComplete(JNIEnv* env, jobject thiz,
                                                  jlong handle, jstring prompt, jint max_tokens) {
    LlamaHandle* h = as_handle(handle);
    if (!h) { LOGE("nativeComplete: null handle (no model loaded)"); return make_jstring(env, ""); }
    if (h->beam || h->specialist) return throw_generation_failed(env, "Beam requires structured text chat; raw/grammar requests are unavailable.");
    const char* p = quenderin::jni::get_chars(env, prompt);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");   // OOM (H4/L3)
    bool failed = false;
    std::string out = generate(h, std::string(p), max_tokens, env, nullptr, thiz, failed);
    quenderin::jni::release_chars(p);
    if (env->ExceptionCheck()) return nullptr; // Preserve a throwing TokenSink/cancellation exception.
    // A genuine decode failure (audit H1/H2) — throw instead of returning an empty string that's
    // indistinguishable from a legitimate empty reply.
    if (failed) return throw_generation_failed(env, "llama_decode failed (context/model error)");
    return make_jstring(env, out);   // audit M2: real UTF-8, not modified-UTF-8
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteHyMemoryStreaming(JNIEnv* env, jobject thiz,
                                                                  jlong handle, jstring prompt, jobject sink) {
    LlamaHandle* h = as_handle(handle);
    if (!h || !h->specialist) return throw_generation_failed(env, "No verified specialist context.");
    const char* p = quenderin::jni::get_chars(env, prompt);
    if (!p) return throw_oom(env, "Unable to read specialist prompt.");
    bool failed = false;
    const std::string out = generate(h, p, 512, env, sink, thiz, failed);
    quenderin::jni::release_chars(p);
    if (env->ExceptionCheck()) return nullptr; // Only cleanup/ExceptionCheck are legal with a pending callback exception.
    if (failed || h->specialist->cancelled()) return throw_generation_failed(env, "Specialist failed, cancelled, timed out or exceeded its context.");
    return make_jstring(env, out);
}

// The grammar mask runs before top-k/top-p, so those stages trim only legal tokens.
static llama_sampler* makeGrammarSampler(LlamaHandle* h, const char* grammar, float top_p, int top_k,
                                         float temperature, float repeat_penalty, int repeat_last_n) {
    const llama_vocab* vocab = llama_model_get_vocab(h->model);
    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (grammar && grammar[0] != '\0') {
        llama_sampler* mask = llama_sampler_init_grammar(vocab, grammar, "root");
        if (!mask) { llama_sampler_free(sampler); return nullptr; }
        llama_sampler_chain_add(sampler, mask);
    }
    llama_sampler_chain_add(sampler, init_penalties(vocab, repeat_last_n, repeat_penalty, 0.0f, 0.0f));
    if (top_k > 0) llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    return sampler;
}

static jstring completeWithGrammar(JNIEnv* env, jobject thiz, jlong handle, jstring prompt, jint max_tokens,
                                   jstring grammar, jfloat top_p, jint top_k, jfloat temperature,
                                   jfloat repeat_penalty, jint repeat_last_n, bool requires_full_prompt) {
    LlamaHandle* h = as_handle(handle);
    if (!h) { LOGE("nativeCompleteWithGrammar: null handle (no model loaded)"); return make_jstring(env, ""); }
    if (h->beam || h->specialist) return throw_generation_failed(env, "Beam requires structured text chat; raw/grammar requests are unavailable.");
    const char* p = quenderin::jni::get_chars(env, prompt);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");   // OOM (H4/L3)
    const char* g = grammar ? quenderin::jni::get_chars(env, grammar) : nullptr;
    if (grammar && !g) { quenderin::jni::release_chars(p); return nullptr; }

    llama_sampler* smpl = makeGrammarSampler(h, g, top_p, top_k, temperature, repeat_penalty, repeat_last_n);
    if (g) quenderin::jni::release_chars(g);
    if (!smpl) {
        quenderin::jni::release_chars(p);
        return throw_generation_failed(env, "Grammar-constrained decoding could not be initialized for the requested grammar.");
    }

    bool failed = false;
    std::string out = generate(h, std::string(p), max_tokens, env, nullptr, thiz, failed, smpl, nullptr, requires_full_prompt);
    llama_sampler_free(smpl);                          // per-call: freed here, never touches h->sampler
    quenderin::jni::release_chars(p);
    if (env->ExceptionCheck()) return nullptr;
    if (failed) return throw_generation_failed(env, "llama_decode failed (context/model error)");
    return make_jstring(env, out);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteWithGrammar(JNIEnv* env, jobject thiz,
                                                             jlong handle, jstring prompt, jint max_tokens,
                                                             jstring grammar, jfloat top_p, jint top_k,
                                                             jfloat temperature, jfloat repeat_penalty,
                                                             jint repeat_last_n) {
    return completeWithGrammar(env, thiz, handle, prompt, max_tokens, grammar, top_p, top_k,
                               temperature, repeat_penalty, repeat_last_n, false);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteWithFullPromptGrammar(JNIEnv* env, jobject thiz,
                                                                       jlong handle, jstring prompt, jint max_tokens,
                                                                       jstring grammar, jfloat top_p, jint top_k,
                                                                       jfloat temperature, jfloat repeat_penalty,
                                                                       jint repeat_last_n) {
    return completeWithGrammar(env, thiz, handle, prompt, max_tokens, grammar, top_p, top_k,
                               temperature, repeat_penalty, repeat_last_n, true);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteStreaming(JNIEnv* env, jobject thiz,
                                                           jlong handle, jstring prompt, jint max_tokens,
                                                           jobject sink) {
    LlamaHandle* h = as_handle(handle);
    if (!h) return make_jstring(env, "");
    if (h->beam || h->specialist) return throw_generation_failed(env, "Beam requires structured text chat; raw/grammar requests are unavailable.");
    const char* p = quenderin::jni::get_chars(env, prompt);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");   // OOM (H4/L3)
    bool failed = false;
    std::string out = generate(h, std::string(p), max_tokens, env, sink, thiz, failed);
    quenderin::jni::release_chars(p);
    if (env->ExceptionCheck()) return nullptr;
    if (failed) return throw_generation_failed(env, "llama_decode failed (context/model error)");
    return make_jstring(env, out);
}

// Chat-templated streaming completion: `payload` is the structured conversation (role\x1Ftext records
// joined by \x1E, system first). We apply the model's own chat template so it answers as an assistant and
// stops at its end-of-turn token — dramatically faster + higher quality than the raw "User:/Assistant:"
// prompt. Streams pieces to `sink`; returns the full text.
static jstring completeChatStreaming(JNIEnv* env, jobject thiz, LlamaHandle* h, jstring payload,
                                     jint max_tokens, jboolean disable_thinking, jobject sink,
                                     llama_sampler* sampler = nullptr) {
    if (!h) { LOGE("nativeCompleteChat: null handle (no model loaded)"); return make_jstring(env, ""); }
    if (h->specialist) return throw_generation_failed(env, "Hy-Memory requires its specialist workflow.");
    const char* p = quenderin::jni::get_chars(env, payload);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");
    std::string payloadStr(p);
    quenderin::jni::release_chars(p);

    bool templated = false;
    std::string prompt = buildChatPrompt(h->model, payloadStr, templated, disable_thinking == JNI_TRUE);
    LOGI("nativeCompleteChat: templated=%d no_think=%d prompt_bytes=%zu", (int) templated, (int) disable_thinking, prompt.size());
    if (prompt.empty()) return make_jstring(env, "");

    bool failed = false;
    std::string out = generate(h, prompt, max_tokens, env, sink, thiz, failed, sampler);
    if (env->ExceptionCheck()) return nullptr;
    if (failed) return throw_generation_failed(env, "llama_decode failed (context/model error)");
    return make_jstring(env, out);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteChatStreaming(JNIEnv* env, jobject thiz,
                                                               jlong handle, jstring payload,
                                                               jint max_tokens, jboolean disable_thinking,
                                                               jobject sink) {
    return completeChatStreaming(env, thiz, as_handle(handle), payload, max_tokens, disable_thinking, sink);
}

JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteChatWithGrammar(JNIEnv* env, jobject thiz,
                                                                 jlong handle, jstring payload, jint max_tokens,
                                                                 jstring grammar, jfloat top_p, jfloat temperature,
                                                                 jobject sink) {
    LlamaHandle* h = as_handle(handle);
    if (!h) return make_jstring(env, "");
    if (h->muse || h->muse_glimmer || h->beam || h->specialist) return throw_generation_failed(env, "This model does not support JSON chat grammar.");
    const char* g = quenderin::jni::get_chars(env, grammar);
    if (!g) return nullptr;
    llama_sampler* sampler = g[0] ? makeGrammarSampler(h, g, top_p, 40, temperature, 1.1f, 256) : nullptr;
    quenderin::jni::release_chars(g);
    if (!sampler) return throw_generation_failed(env, "Grammar-constrained decoding could not be initialized for the requested grammar.");
    jstring result = completeChatStreaming(env, thiz, h, payload, max_tokens, JNI_TRUE, sink, sampler);
    llama_sampler_free(sampler);
    return result;
}

// New symbol: adding a measurement sink must never change the legacy JNI call arity.
// Chat-templated streaming completion: `payload` is the structured conversation (role\x1Ftext records
// joined by \x1E, system first). We apply the model's own chat template so it answers as an assistant and
// stops at its end-of-turn token — dramatically faster + higher quality than the raw "User:/Assistant:"
// prompt. Streams pieces to `sink`; returns the full text.
JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeCompleteChatMeasured(JNIEnv* env, jobject thiz,
                                                               jlong handle, jstring payload,
                                                               jint max_tokens, jboolean disable_thinking,
                                                               jobject sink, jobject performance_sink) {
    LlamaHandle* h = as_handle(handle);
    if (!h) { LOGE("nativeCompleteChat: null handle (no model loaded)"); return make_jstring(env, ""); }
    if (h->specialist) return throw_generation_failed(env, "Hy-Memory requires its specialist workflow.");
    const char* p = quenderin::jni::get_chars(env, payload);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");
    std::string payloadStr(p);
    quenderin::jni::release_chars(p);

    bool templated = false;
    std::string prompt = buildChatPrompt(h->model, payloadStr, templated, disable_thinking == JNI_TRUE);
    LOGI("nativeCompleteChat: templated=%d no_think=%d prompt_bytes=%zu", (int) templated, (int) disable_thinking, prompt.size());
    if (prompt.empty()) return make_jstring(env, "");

    bool failed = false;
    quenderin::GenerationPerformance performance;
    std::string out = generate(h, prompt, max_tokens, env, sink, thiz, failed, nullptr, &performance);
    if (env->ExceptionCheck()) return nullptr;
    if (performance_sink) {
        jclass cls = env->GetObjectClass(performance_sink);
        if (!cls) return nullptr; // OOM already pending; never call GetMethodID with a null class.
        jmethodID report = env->GetMethodID(cls, "onMetrics", "(IIIDDDDII)V");
        env->DeleteLocalRef(cls);
        if (!report) { if (env->ExceptionCheck()) env->ExceptionClear(); }
        else {
            env->CallVoidMethod(performance_sink, report,
                (jint)performance.promptTokens, (jint)performance.prefillTokens, (jint)performance.decodedTokens,
                (jdouble)performance.prefillMs, (jdouble)performance.decodeMs,
                (jdouble)performance.firstTokenMs, (jdouble)performance.maxGapMs,
                (jint)performance.cacheMode, (jint)performance.status);
            if (env->ExceptionCheck()) return nullptr;
        }
    }
    if (failed) return throw_generation_failed(env, "llama_decode failed (context/model error)");
    return make_jstring(env, out);
}

JNIEXPORT void JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeFree(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    LlamaHandle* h = as_handle(handle);
    if (!h) return;
    if (h->sampler) llama_sampler_free(h->sampler);
    // Detach + free the pinned pool BEFORE freeing the context (pool must outlive attach use).
    if (h->ctx) {
        if (h->threadpool) llama_detach_threadpool(h->ctx);
        llama_free(h->ctx);
    }
    if (h->threadpool && g_threadpool_free) g_threadpool_free(h->threadpool);
    if (h->model)   llama_model_free(h->model);
    delete h;
}

// The n_ctx the context was actually created with (after q8_0→F16 shrink). Kotlin must
// publish THIS as loadedContextTokens, not the value it requested before the fallback.
JNIEXPORT jint JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeLoadedNCtx(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    LlamaHandle* h = as_handle(handle);
    return h ? (jint) llama_n_ctx(h->ctx) : 0;
}

JNIEXPORT jint JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeLoadedKVCache(JNIEnv*, jobject, jlong handle) {
    LlamaHandle* h = as_handle(handle);
    return h ? h->kvCacheNativeId : 0;
}

// Render the model's formatted chat prompt (read-only) so ChatModel can detect a pre-opened
// trailing `<think>` before streaming begins.
JNIEXPORT jstring JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeBuildChatPrompt(JNIEnv* env, jobject, jlong handle,
                                                         jstring payload, jboolean disable_thinking) {
    LlamaHandle* h = as_handle(handle);
    if (!h || !h->model) return make_jstring(env, "");
    const char* p = quenderin::jni::get_chars(env, payload);
    if (!p) return throw_oom(env, "Unable to read native UTF-8 string");
    std::string source(p);
    quenderin::jni::release_chars(p);
    bool templated = false;
    const auto prompt = buildChatPrompt(h->model, source, templated, disable_thinking == JNI_TRUE);
    return make_jstring(env, prompt);
}

// Inspects the exact assistant generation prefix (diff between add_ass=false and add_ass=true)
// so Hide/Show mode accurately detects pre-opened `<think>` prefixes without being fooled by
// literal tags in earlier user messages.
JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeChatPromptStartsInsideThinking(JNIEnv* env, jobject, jlong handle,
                                                                        jstring payload) {
    LlamaHandle* h = as_handle(handle);
    if (!h || !h->model) return JNI_FALSE;
    const char* p = quenderin::jni::get_chars(env, payload);
    if (!p) return JNI_FALSE;
    std::string source(p);
    quenderin::jni::release_chars(p);
    bool templated = false;
    bool startsInside = false;
    (void) buildChatPrompt(h->model, source, templated, false, &startsInside);
    return startsInside ? JNI_TRUE : JNI_FALSE;
}

// Read-only query under the Kotlin coordinator's idle lease. Never changes/rebuilds the KV.
JNIEXPORT jlongArray JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeChatExecutionProfile(JNIEnv* env, jobject, jlong handle,
                                                            jstring payload, jint max_tokens, jboolean disable_thinking) {
    LlamaHandle* h = as_handle(handle);
    if (!h) return nullptr;
    const char* p = quenderin::jni::get_chars(env, payload);
    if (!p) return nullptr;
    std::string source(p); quenderin::jni::release_chars(p);
    bool templated = false;
    const auto prompt = buildChatPrompt(h->model, source, templated, disable_thinking == JNI_TRUE);
    const auto tokens = tokenize(llama_model_get_vocab(h->model), prompt, !h->muse && !h->muse_glimmer && !h->beam && !h->specialist);
    const auto clamped = quenderin::clampToContext(tokens, h->ctx, max_tokens);
    const auto plan = quenderin::kvReusePlan(h->cached, clamped);
    const jlong values[4] = {(jlong)llama_n_ctx(h->ctx), (jlong)h->kvCacheNativeId, (jlong)tokens.size(),
        (jlong)(!plan.clearCache && plan.decodeFrom > 0 ? 1 : 0)};
    jlongArray result = env->NewLongArray(4);
    if (result) env->SetLongArrayRegion(result, 0, 4, values);
    return result;
}

JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeIsJais(JNIEnv*, jobject, jlong handle) {
    LlamaHandle* h = as_handle(handle);
    if (!h || !h->model) return JNI_FALSE;
    char architecture[256] = {};
    const int count = llama_model_meta_val_str(h->model, "general.architecture", architecture, sizeof(architecture));
    return count > 0 && count < (int)sizeof(architecture) && std::strcmp(architecture, "k2-horizon") == 0 ? JNI_TRUE : JNI_FALSE;
}

// Did the most recent generate() stop because it hit maxTokens? ChatModel reads this for "Continue".
JNIEXPORT jboolean JNICALL
Java_ai_quenderin_core_LlamaEngine_nativeLastHitTokenCap(JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    LlamaHandle* h = as_handle(handle);
    return (h && h->hitTokenCap) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
