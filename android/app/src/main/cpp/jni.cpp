#include <jni.h>
#include <android/log.h>
#include <sys/stat.h>
#include <atomic>
#include <chrono>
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
// Set by nativeClose before it takes g_mutex, so a generation holding the
// mutex notices promptly instead of running to its deadline.
std::atomic<bool> g_cancel_requested{false};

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

bool ensure_engine(const std::string & path, int n_ctx, int n_threads) {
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
    release_engine();

    const auto start = Clock::now();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // pure on-device CPU inference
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
    if (nCtx <= 0 || nThreads <= 0 || !ensure_engine(path, nCtx, nThreads)) return -1;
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
    jint maxTokens) {

    std::lock_guard<std::mutex> lock(g_mutex);
    g_cancel_requested.store(false);
    const std::string path = string_from(env, jModelPath);
    if (env->ExceptionCheck()) return nullptr;
    const std::string system_prefix = string_from(env, jSystemPrefix);
    if (env->ExceptionCheck()) return nullptr;
    const std::string turn_suffix = string_from(env, jTurnSuffix);
    if (env->ExceptionCheck()) return nullptr;

    if (nCtx <= 0 || nThreads <= 0 || maxTokens <= 0 || maxTokens >= nCtx) {
        return jstring_from(env, "GGUF_INVALID_CONFIG");
    }
    if (!ensure_engine(path, nCtx, nThreads)) {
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
        if (g_cancel_requested.load()) {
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

    // Partial output must never masquerade as a complete answer.
    if (cancelled) return jstring_from(env, "GGUF_CANCELLED");
    if (deadline_hit) return jstring_from(env, "GGUF_DEADLINE");
    if (decode_failed) return jstring_from(env, "GGUF_DECODE_FAILED");

    const auto gen_ms = elapsed_ms(gen_start);
    const double tok_per_sec = gen_ms > 0 ? generated * 1000.0 / gen_ms : 0.0;
    LOGI("generated %d tokens in %lld ms (%.1f tok/s)", generated, gen_ms, tok_per_sec);
    return jstring_from(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeClose(JNIEnv * /* env */, jclass /* clazz */) {
    // Signal first: a generation holding g_mutex polls this flag per token and
    // breaks out, releasing the mutex so the close below can proceed.
    g_cancel_requested.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    release_engine();
    g_cancel_requested.store(false);
}
