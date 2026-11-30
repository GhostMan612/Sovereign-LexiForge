#include <jni.h>
#include <string>
#include <vector>
#include <mutex>

#include "llama.h"

namespace {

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

    g_engine.path = path;
    g_engine.model = model;
    g_engine.vocab = llama_model_get_vocab(model);
    g_engine.ctx = ctx;
    g_engine.sampler = chain;
    g_engine.ctx_size = n_ctx;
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
        return jstring_from(env, "GGUF_LOAD_FAILED");
    }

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

    llama_batch batch = llama_batch_get_one(tokens.data(), ntok);
    if (llama_decode(g_engine.ctx, batch) != 0) {
        return jstring_from(env, "GGUF_DECODE_FAILED");
    }

    std::string output;
    output.reserve(1024);
    for (int i = 0; i < maxTokens; ++i) {
        llama_token id = llama_sampler_sample(g_engine.sampler, g_engine.ctx, -1);
        if (id == llama_vocab_eos(g_engine.vocab) || id == llama_vocab_eot(g_engine.vocab)) break;

        char piece[256];
        int written = llama_token_to_piece(g_engine.vocab, id, piece, sizeof(piece), 0, true);
        if (written < 0) break;
        output.append(piece, static_cast<size_t>(written));
        if (output.find("<|im_end|>") != std::string::npos) break;

        batch = llama_batch_get_one(&id, 1);
        if (llama_decode(g_engine.ctx, batch) != 0) break;
    }
    return jstring_from(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_com_sovereign_lexiforge_ai_LocalGgufLlmProvider_nativeClose(JNIEnv * /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_engine();
}
