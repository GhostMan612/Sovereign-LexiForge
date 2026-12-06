// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

#include <jni.h>
#include <android/log.h>
#include <sys/stat.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <string>
#include <vector>
#include <mutex>

#include "llama.h"

#define LOG_TAG "LexiForgeLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int MAX_GENERATION_MS = 30000;
using Clock = std::chrono::steady_clock;

struct Engine {
    std::string path;
    long long file_size = 0;
    long long file_mtime = 0;
    llama_model * model = nullptr;
    const llama_vocab * vocab = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    int ctx_size = 0;
    std::string cached_prefix_str;
    int cached_prefix_len = 0;
    std::vector<llama_token> cached_suffix_tokens;
};

std::mutex g_mutex;
Engine g_engine;
bool g_backend = false;
// SW-K1/SW-K2/SW-j1: native cancel is keyed, not a bare process-global bool.
// A generation key identifies one (provider instance, generation sequence)
// pair; the Kotlin provider allocates it and passes it to every native call.
// A cancel request names a key, and a generation only honours a request
// naming its own key — so a retired provider's close, or a turn-cancel
// issued while idle, can never cancel a fresh generation on a swapped-in
// provider. 0 means "no generation / no cancel requested" and never names
// a real generation (keys are built nonzero). Because keys are never reused,
// a stale value is inert: nothing here clears the flag at generation start
// (the old store(false) erased a pending close's signal), and the only
// clear is a conditional one at generation end, below.
std::atomic<uint64_t> g_cancel_key{0};

bool cancel_requested_for(uint64_t key) {
    return key != 0 && g_cancel_key.load(std::memory_order_acquire) == key;
}

void request_cancel_for(uint64_t key) {
    if (key == 0) return;
    g_cancel_key.store(key, std::memory_order_release);
}

void stat_file(const std::string & path, long long & size, long long & mtime) {
    struct stat st {};
    if (::stat(path.c_str(), &st) == 0) {
        size = static_cast<long long>(st.st_size);
        mtime = static_cast<long long>(st.st_mtime);
    } else {
        size = 0;
        mtime = 0;
    }
}

long long elapsed_ms(Clock::time_point start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - start).count();
}

void clear_context() {
    llama_memory_clear(llama_get_memory(g_engine.ctx), true);
    g_engine.cached_prefix_str.clear();
    g_engine.cached_prefix_len = 0;
    g_engine.cached_suffix_tokens.clear();
}

void release_engine() {
    if (g_engine.sampler) llama_sampler_free(g_engine.sampler);
    if (g_engine.ctx) llama_free(g_engine.ctx);
    if (g_engine.model) llama_model_free(g_engine.model);
    g_engine = Engine{};
}

bool ensure_engine(const std::string & path, int n_ctx, int n_threads, uint64_t generation_key) {
    if (!g_backend) {
        llama_backend_init();
        g_backend = true;
    }
    long long file_size = 0;
    long long file_mtime = 0;
    stat_file(path, file_size, file_mtime);
    if (g_engine.model && g_engine.path == path && g_engine.ctx_size == n_ctx &&
        g_engine.file_size == file_size && g_engine.file_mtime == file_mtime) {
        llama_set_n_threads(g_engine.ctx, n_threads, n_threads);
        return true;
    }
    // SW-j1: a cancel already pending for this generation aborts before the
    // load starts instead of paying for a model that is about to be dropped.
    if (cancel_requested_for(generation_key)) return false;
    release_engine();

    const auto start = Clock::now();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // pure on-device CPU inference
    // SW-j1: poll the cancel flag inside the model load. llama.cpp calls
    // this as tensors load and aborts the load when it returns false, so a
    // close issued during a multi-second load of a 2 GB model no longer
    // waits behind g_mutex for the whole load. The key is ensure_engine's
    // own parameter; the load is synchronous, so the pointer stays valid.
    mparams.progress_callback = [](float /* progress */, void * user_data) {
        const auto key = *static_cast<const uint64_t *>(user_data);
        return !cancel_requested_for(key);
    };
    mparams.progress_callback_user_data = &generation_key;
    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (!model) return false;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx);
    cparams.n_batch = static_cast<uint32_t>(n_ctx);
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        llama_model_free(model);
        return false;
    }

    auto * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_min_p(0.05f, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(0.2f));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    g_engine.path = path;
    g_engine.file_size = file_size;
    g_engine.file_mtime = file_mtime;
    g_engine.model = model;
    g_engine.vocab = llama_model_get_vocab(model);
    g_engine.ctx = ctx;
    g_engine.sampler = chain;
    g_engine.ctx_size = n_ctx;
    LOGI("loaded model in %lld ms (n_ctx=%d, n_threads=%d)", elapsed_ms(start), n_ctx, n_threads);
    return true;
}

jstring jstring_from(JNIEnv * env, const std::string & text) {
    return env->NewStringUTF(text.c_str());
}

std::string string_from(JNIEnv * env, jstring value) {
    const char * raw = env->GetStringUTFChars(value, nullptr);
    if (!raw) return {};
    std::string text(raw);
    env->ReleaseStringUTFChars(value, raw);
    return text;
}

bool tokenize_all(const std::string & text, bool add_special, std::vector<llama_token> & tokens) {
    tokens.resize(static_cast<size_t>(g_engine.ctx_size));
    int ntok = llama_tokenize(g_engine.vocab, text.c_str(), static_cast<int32_t>(text.size()),
                             tokens.data(), static_cast<int32_t>(tokens.size()), add_special, true);
    if (ntok < 0) {
        tokens.resize(static_cast<size_t>(-ntok));
        ntok = llama_tokenize(g_engine.vocab, text.c_str(), static_cast<int32_t>(text.size()),
                             tokens.data(), static_cast<int32_t>(tokens.size()), add_special, true);
    }
    if (ntok <= 0) return false;
    tokens.resize(static_cast<size_t>(ntok));
    return true;
}

bool decode_tokens(llama_token * tokens, int count, int start_pos) {
    llama_batch batch = llama_batch_init(count, 0, 1);
    batch.n_tokens = count;
    for (int i = 0; i < count; ++i) {
        batch.token[i] = tokens[i];
        batch.pos[i] = start_pos + i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == count - 1);
    }
    const int rc = llama_decode(g_engine.ctx, batch);
    // Include completed CPU work in timings, not just asynchronous graph submission.
    llama_synchronize(g_engine.ctx);
    llama_batch_free(batch);
    return rc == 0;
}

} // namespace

// Count with the SAME loaded model/tokenizer and BOS policy as generation. This does not
// decode, clear KV memory, or reload a warm engine. Character estimates cannot bound Unicode.
extern "C" JNIEXPORT jint JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeTokenCount(
    JNIEnv * env, jclass /* clazz */, jstring jModelPath, jstring jSystemPrefix,
    jstring jTurnSuffix, jint nCtx, jint nThreads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const std::string path = string_from(env, jModelPath);
    if (env->ExceptionCheck()) return -1;
    const std::string prefix = string_from(env, jSystemPrefix);
    if (env->ExceptionCheck()) return -1;
    const std::string suffix = string_from(env, jTurnSuffix);
    if (env->ExceptionCheck()) return -1;
    // Token counting is not a generation: key 0 never matches a cancel
    // request, so a pending turn-cancel cannot abort the count.
    if (nCtx <= 0 || nThreads <= 0 || !ensure_engine(path, nCtx, nThreads, 0)) return -1;
    std::vector<llama_token> tokens;
    int prefix_len = g_engine.cached_prefix_len;
    if (prefix_len <= 0 || prefix != g_engine.cached_prefix_str) {
        if (!tokenize_all(prefix, true, tokens)) return -1;
        prefix_len = static_cast<int>(tokens.size());
    }
    if (!tokenize_all(suffix, false, tokens)) return -1;
    return prefix_len + static_cast<int>(tokens.size());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeGenerateWithPrefix(
    JNIEnv * env,
    jclass /* clazz */,
    jstring jModelPath,
    jstring jSystemPrefix,
    jstring jTurnSuffix,
    jint nCtx,
    jint nThreads,
    jint maxTokens,
    jlong jGenerationKey) {

    std::lock_guard<std::mutex> lock(g_mutex);
    // SW-K1/SW-j1: no flag clear at generation start. The old
    // g_cancel_requested.store(false) here erased a pending close's signal
    // when the generation acquired the mutex first. Cancellation is keyed
    // now: this generation only honours a request naming its own key.
    const uint64_t generation_key = static_cast<uint64_t>(jGenerationKey);
    const std::string path = string_from(env, jModelPath);
    if (env->ExceptionCheck()) return nullptr;
    const std::string system_prefix = string_from(env, jSystemPrefix);
    if (env->ExceptionCheck()) return nullptr;
    const std::string turn_suffix = string_from(env, jTurnSuffix);
    if (env->ExceptionCheck()) return nullptr;

    if (nCtx <= 0 || nThreads <= 0 || maxTokens <= 0 || maxTokens >= nCtx) {
        return jstring_from(env, "GGUF_INVALID_CONFIG");
    }
    if (!ensure_engine(path, nCtx, nThreads, generation_key)) {
        // SW-j1: a load aborted by the progress callback (or refused before
        // it started) is a cancellation of this generation, not a broken
        // model — report it as such so the caller does not surface a
        // misleading "model could not be loaded" error for a turn the user
        // cancelled.
        if (cancel_requested_for(generation_key)) {
            LOGW("model load cancelled");
            return jstring_from(env, "GGUF_CANCELLED");
        }
        LOGW("model load failed: %s", path.c_str());
        return jstring_from(env, "GGUF_LOAD_FAILED");
    }

    const auto prefill_start = Clock::now();
    llama_memory_t mem = llama_get_memory(g_engine.ctx);
    bool cache_hit = g_engine.cached_prefix_len > 0 &&
                     g_engine.cached_prefix_str == system_prefix &&
                     llama_memory_seq_pos_min(mem, 0) == 0 &&
                     llama_memory_seq_pos_max(mem, 0) >= g_engine.cached_prefix_len - 1;

    std::vector<llama_token> prefix_tokens;
    std::vector<llama_token> suffix_tokens;
    // Only the prefix may insert BOS; a suffix is a continuation of the same sequence.
    if (!tokenize_all(turn_suffix, false, suffix_tokens)) {
        return jstring_from(env, "GGUF_TOKENIZE_FAILED");
    }
    int reused_suffix_len = 0;
    if (cache_hit) {
        // Exact token equality only: unchanged leading turn context may retain its KV cells.
        // Always decode at least the final token to obtain fresh next-token logits.
        const int limit = static_cast<int>(suffix_tokens.size()) - 1;
        while (reused_suffix_len < limit &&
               reused_suffix_len < static_cast<int>(g_engine.cached_suffix_tokens.size()) &&
               suffix_tokens[reused_suffix_len] == g_engine.cached_suffix_tokens[reused_suffix_len]) {
            ++reused_suffix_len;
        }
        if (llama_memory_seq_pos_max(mem, 0) < g_engine.cached_prefix_len + reused_suffix_len - 1) {
            reused_suffix_len = 0;
        }
    }
    if (cache_hit && !llama_memory_seq_rm(mem, 0, g_engine.cached_prefix_len + reused_suffix_len, -1)) {
        LOGW("prefix trim unsupported; rebuilding full prefix");
        cache_hit = false;
        reused_suffix_len = 0;
    }
    if (!cache_hit && !tokenize_all(system_prefix, true, prefix_tokens)) {
        clear_context();
        return jstring_from(env, "GGUF_TOKENIZE_FAILED");
    }
    const int prefix_len = cache_hit ? g_engine.cached_prefix_len : static_cast<int>(prefix_tokens.size());
    const int suffix_len = static_cast<int>(suffix_tokens.size());
    // Never truncate the cached system instruction or silently drop a user request/tool result.
    if (prefix_len + suffix_len > nCtx - maxTokens) {
        LOGW("context full: prefix=%d suffix=%d reserved_output=%d n_ctx=%d",
             prefix_len, suffix_len, maxTokens, nCtx);
        return jstring_from(env, "Prompt exceeds the on-device context window; shorten the request or tool results.");
    }

    llama_sampler_reset(g_engine.sampler);
    long long prefix_ms = 0;
    if (!cache_hit) {
        clear_context();
        const auto prefix_start = Clock::now();
        if (!decode_tokens(prefix_tokens.data(), prefix_len, 0)) {
            LOGW("system prefix decode failed (%d tokens)", prefix_len);
            clear_context();
            return jstring_from(env, "GGUF_DECODE_FAILED");
        }
        prefix_ms = elapsed_ms(prefix_start);
        g_engine.cached_prefix_str = system_prefix;
        g_engine.cached_prefix_len = prefix_len;
    }

    const auto suffix_start = Clock::now();
    if (!decode_tokens(suffix_tokens.data() + reused_suffix_len, suffix_len - reused_suffix_len, prefix_len + reused_suffix_len)) {
        LOGW("turn suffix decode failed (%d tokens at pos %d)", suffix_len, prefix_len);
        clear_context();
        return jstring_from(env, "GGUF_DECODE_FAILED");
    }
    g_engine.cached_suffix_tokens = suffix_tokens;
    LOGI("prefill cache_hit=%d prefix_tokens=%d suffix_tokens=%d suffix_reused_tokens=%d decoded_tokens=%d prefix_ms=%lld suffix_ms=%lld total_ms=%lld",
         cache_hit ? 1 : 0, prefix_len, suffix_len, reused_suffix_len, (cache_hit ? 0 : prefix_len) + suffix_len - reused_suffix_len,
         prefix_ms, elapsed_ms(suffix_start), elapsed_ms(prefill_start));

    std::string output;
    output.reserve(1024);
    const auto gen_start = Clock::now();
    int generated = 0;
    int pos = prefix_len + suffix_len;
    bool cancelled = false;
    bool deadline_hit = false;
    bool decode_failed = false;
    for (int i = 0; i < maxTokens; ++i) {
        if (cancel_requested_for(generation_key)) {
            LOGW("generation cancelled after %d tokens", generated);
            cancelled = true;
            break;
        }
        if (elapsed_ms(gen_start) >= MAX_GENERATION_MS) {
            LOGW("generation deadline hit after %d tokens", generated);
            deadline_hit = true;
            break;
        }
        llama_token id = llama_sampler_sample(g_engine.sampler, g_engine.ctx, -1);
        if (llama_vocab_is_eog(g_engine.vocab, id)) break;

        char piece[256];
        const int written = llama_token_to_piece(g_engine.vocab, id, piece, sizeof(piece), 0, true);
        if (written < 0) {
            std::vector<char> large_piece(static_cast<size_t>(-written));
            const int size = llama_token_to_piece(g_engine.vocab, id, large_piece.data(), -written, 0, true);
            if (size < 0) { decode_failed = true; break; }
            output.append(large_piece.data(), static_cast<size_t>(size));
        } else {
            output.append(piece, static_cast<size_t>(written));
        }
        ++generated;
        const auto end = output.find("<|im_end|>");
        if (end != std::string::npos) {
            output.resize(end);
            break;
        }
        if (!decode_tokens(&id, 1, pos++)) {
            LOGW("generation decode failed at pos %d", pos - 1);
            clear_context();
            decode_failed = true;
            break;
        }
    }

    // SW-j1: clear at the END of the generation, and only if the pending
    // request still names this generation. A request naming another
    // generation's key must survive: the keyed comparison makes it inert
    // for this generation, but its owner may still be waiting on it.
    uint64_t expected = generation_key;
    g_cancel_key.compare_exchange_strong(expected, 0, std::memory_order_acq_rel);

    // Partial output must never masquerade as a complete answer.
    if (cancelled) return jstring_from(env, "GGUF_CANCELLED");
    if (deadline_hit) return jstring_from(env, "GGUF_DEADLINE");
    if (decode_failed) return jstring_from(env, "GGUF_DECODE_FAILED");

    const auto gen_ms = elapsed_ms(gen_start);
    const double tok_per_sec = gen_ms > 0 ? generated * 1000.0 / gen_ms : 0.0;
    LOGI("generated %d tokens in %lld ms (%.1f tok/s)", generated, gen_ms, tok_per_sec);
    return jstring_from(env, output);
}

// SW-K2: the book's dedicated abort entry (Local AI Pack 5 §5.1). Requests
// cancellation of the named generation WITHOUT destroying the engine: a
// turn-cancel stops decode but keeps the loaded model warm, so the next
// turn does not pay a full reload. Called from LocalGgufLlmProvider via
// AiVoiceViewModel.stopAll() and turn supersede. Never takes g_mutex, so a
// cancel issued while a generation holds it lands immediately.
extern "C" JNIEXPORT void JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeCancelGeneration(
    JNIEnv * /* env */, jclass /* clazz */, jlong jGenerationKey) {
    request_cancel_for(static_cast<uint64_t>(jGenerationKey));
}

extern "C" JNIEXPORT void JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeClose(
    JNIEnv * /* env */, jclass /* clazz */, jlong jGenerationKey) {
    // Signal first: a generation holding g_mutex polls this key per token and
    // breaks out, releasing the mutex so the close below can proceed. The
    // request names the closing provider's own in-flight generation (or
    // nothing, when idle), so it can never cancel a fresh generation on a
    // swapped-in provider (SW-K1).
    request_cancel_for(static_cast<uint64_t>(jGenerationKey));
    std::lock_guard<std::mutex> lock(g_mutex);
    release_engine();
    // No unconditional clear (SW-j1): erasing the flag here could drop a
    // cancel issued for a generation that starts after this mutex is
    // released. Keys are unique per generation, so a stale value is inert.
}
