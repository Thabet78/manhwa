
#include <jni.h>
#include <string>
#include <vector>
#include <mutex>
#include <algorithm>
#include "llama.h"

static llama_model *g_model = nullptr;
static llama_context *g_ctx = nullptr;
static const llama_vocab *g_vocab = nullptr;
static std::mutex g_mutex;
static bool g_backend_ready = false;

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_manhwa_NativeTranslator_nativeLoad(
        JNIEnv *env, jobject thiz, jstring modelPath, jint threads) {

    std::lock_guard<std::mutex> lock(g_mutex);

    if (g_model != nullptr) {
        return JNI_TRUE;
    }

    if (modelPath == nullptr) return JNI_FALSE;

    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    if (!path) return JNI_FALSE;

    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }

    auto modelParams = llama_model_default_params();
    modelParams.n_gpu_layers = 0;

    g_model = llama_model_load_from_file(path, modelParams);

    env->ReleaseStringUTFChars(modelPath, path);

    if (!g_model) return JNI_FALSE;

    g_vocab = llama_model_get_vocab(g_model);

    auto ctxParams = llama_context_default_params();
    ctxParams.n_ctx = 2048;
    ctxParams.n_batch = 512;
    ctxParams.n_ubatch = 512;
    ctxParams.n_threads = std::max(1, (int)threads);
    ctxParams.n_threads_batch = std::max(1, (int)threads);

    g_ctx = llama_init_from_model(g_model, ctxParams);

    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        return JNI_FALSE;
    }

    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_app_manhwa_NativeTranslator_nativeTranslate(
        JNIEnv *env, jobject thiz, jstring input, jint maxTokens) {

    std::lock_guard<std::mutex> lock(g_mutex);

    if (!g_model || !g_ctx || !g_vocab || !input) {
        return nullptr;
    }

    const char *text = env->GetStringUTFChars(input, nullptr);
    if (!text) return nullptr;

    std::string prompt(text);
    env->ReleaseStringUTFChars(input, text);

    llama_memory_clear(llama_get_memory(g_ctx), true);

    int32_t needed = llama_tokenize(
        g_vocab, prompt.c_str(), (int32_t)prompt.size(),
        nullptr, 0, true, false
    );

    if (needed == 0 || needed == INT32_MIN) return nullptr;

    std::vector<llama_token> tokens((size_t)(-needed));

    int32_t count = llama_tokenize(
        g_vocab, prompt.c_str(), (int32_t)prompt.size(),
        tokens.data(), (int32_t)tokens.size(), true, false
    );

    if (count <= 0 || count + maxTokens >= (int)llama_n_ctx(g_ctx)) {
        return nullptr;
    }

    tokens.resize(count);

    llama_batch batch = llama_batch_get_one(
        tokens.data(), (int32_t)tokens.size()
    );

    if (llama_decode(g_ctx, batch) != 0) {
        return nullptr;
    }

    llama_sampler *sampler = llama_sampler_init_greedy();
    if (!sampler) return nullptr;

    std::string result;
    int limit = std::clamp((int)maxTokens, 1, 512);

    for (int i = 0; i < limit; ++i) {
        llama_token token = llama_sampler_sample(sampler, g_ctx, -1);

        if (llama_vocab_is_eog(g_vocab, token)) break;

        char piece[256];

        int n = llama_token_to_piece(
            g_vocab, token, piece, sizeof(piece), 0, false
        );

        if (n < 0) {
            std::vector<char> larger((size_t)(-n));
            n = llama_token_to_piece(
                g_vocab, token, larger.data(),
                (int32_t)larger.size(), 0, false
            );
            if (n > 0) result.append(larger.data(), n);
        } else if (n > 0) {
            result.append(piece, n);
        }

        llama_batch next = llama_batch_get_one(&token, 1);

        if (llama_decode(g_ctx, next) != 0) break;
    }

    llama_sampler_free(sampler);

    return env->NewStringUTF(result.c_str());
}

JNIEXPORT void JNICALL
Java_app_manhwa_NativeTranslator_nativeClose(
        JNIEnv *env, jobject thiz) {

    std::lock_guard<std::mutex> lock(g_mutex);

    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }

    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }

    g_vocab = nullptr;
}

}
