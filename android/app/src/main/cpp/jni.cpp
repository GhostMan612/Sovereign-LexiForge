#include <jni.h>
#include <android/log.h>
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

struct Engine {
    std::string path;
    llama_model * model = nullptr;
    const llama_vocab * vocab = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    int ctx_size = 0;
};

std::mutex g_mutex;
Engine g_engine;
bool g_backend = false;

void release_engine() {
    if (g_engine.sampler) {
        llama_sampler_free(g_engine.sampler);
        g_engine.sampler = nullptr;
    }
    if (g_engine.ctx) {
        llama_free(g_engine.ctx);
        g_engine.ctx = nullptr;
    }
    if (g_engine.model) {
        llama_model_free(g_engine.model);
        g_engine.model = nullptr;
    }
    g_engine.path.clear();
    g_engine.vocab = nullptr;
    g_engine.ctx_size = 0;
}

bool ensure_engine(const std::string & path, int n_ctx, int n_threads) {
    if (!g_backend) {
        llama_backend_init();
        g_backend = true;
    }
    if (g_engine.model && g_engine.path == path && g_engine.ctx_size == n_ctx) {
        return true;
    }
    release_engine();

    const auto start = std::chrono::steady_clock::now();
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
    g_engine.model = model;
    g_engine.vocab = llama_model_get_vocab(model);
    g_engine.ctx = ctx;
    g_engine.sampler = chain;
    g_engine.ctx_size = n_ctx;

    const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - start).count();
    LOGI("loaded model in %lld ms (n_ctx=%d, n_threads=%d)", static_cast<long long>(ms), n_ctx, n_threads);
    return true;
}

jstring jstring_from(JNIEnv * env, const std::string & text) {
    return env->NewStringUTF(text.c_str());
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeComplete(
    JNIEnv * env,
    jobject /* thiz */,
    jstring jModelPath,
    jstring jPrompt,
    jint nCtx,
    jint nThreads,
    jint maxTokens) {

    std::lock_guard<std::mutex> lock(g_mutex);
    const char * rawPath = env->GetStringUTFChars(jModelPath, nullptr);
    const char * rawPrompt = env->GetStringUTFChars(jPrompt, nullptr);
    const std::string path(rawPath ? rawPath : "");
    const std::string prompt(rawPrompt ? rawPrompt : "");
    env->ReleaseStringUTFChars(jModelPath, rawPath);
    env->ReleaseStringUTFChars(jPrompt, rawPrompt);

    if (!ensure_engine(path, nCtx, nThreads)) {
        LOGW("model load failed: %s", path.c_str());
        return jstring_from(env, "GGUF_LOAD_FAILED");
    }

    // Each completion is an independent turn; stale KV state would leak prior prompts.
    llama_memory_clear(llama_get_memory(g_engine.ctx), true);
    llama_sampler_reset(g_engine.sampler);

    std::vector<llama_token> tokens(static_cast<size_t>(nCtx));
    int ntok = llama_tokenize(g_engine.vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                              tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    if (ntok < 0) {
        tokens.resize(static_cast<size_t>(-ntok));
        ntok = llama_tokenize(g_engine.vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                              tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    }
    if (ntok <= 0) return jstring_from(env, "");
    if (ntok > nCtx) {
        // Keep the tail of the prompt so the instruction survives.
        std::vector<llama_token> trimmed(tokens.end() - nCtx, tokens.end());
        tokens.swap(trimmed);
        ntok = nCtx;
    }

    const auto prefillStart = std::chrono::steady_clock::now();
    llama_batch batch = llama_batch_get_one(tokens.data(), ntok);
    if (llama_decode(g_engine.ctx, batch) != 0) {
        LOGW("prompt decode failed (%d tokens)", ntok);
        return jstring_from(env, "GGUF_DECODE_FAILED");
    }
    const auto prefillMs = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - prefillStart).count();
    LOGI("prefill %d tokens in %lld ms", ntok, static_cast<long long>(prefillMs));

    std::string output;
    output.reserve(1024);
    const auto genStart = std::chrono::steady_clock::now();
    int generated = 0;
    for (int i = 0; i < maxTokens; ++i) {
        const auto elapsedMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - genStart).count();
        if (elapsedMs >= MAX_GENERATION_MS) {
            LOGW("generation deadline hit after %d tokens", generated);
            break;
        }

        llama_token id = llama_sampler_sample(g_engine.sampler, g_engine.ctx, -1);
        if (id == llama_vocab_eos(g_engine.vocab) || id == llama_vocab_eot(g_engine.vocab)) break;

        char piece[256];
        int written = llama_token_to_piece(g_engine.vocab, id, piece, sizeof(piece), 0, true);
        if (written < 0) break;
        output.append(piece, static_cast<size_t>(written));
        ++generated;
        if (output.find("<|im_end|>") != std::string::npos) break;

        batch = llama_batch_get_one(&id, 1);
        if (llama_decode(g_engine.ctx, batch) != 0) break;
    }

    const auto genMs = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now() - genStart).count();
    const double tokPerSec = genMs > 0 ? (generated * 1000.0 / static_cast<double>(genMs)) : 0.0;
    LOGI("generated %d tokens in %lld ms (%.1f tok/s)", generated, static_cast<long long>(genMs), tokPerSec);
    return jstring_from(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeClose(JNIEnv * /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_engine();
}
