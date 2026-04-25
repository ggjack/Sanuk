#include <jni.h>
#include <string>
#include <vector>
#include <android/log.h>
#include "llama.h"
#include "common.h"
#include "sampling.h"

#define LOG_TAG "SanukLLM"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static llama_model* g_model = nullptr;
static llama_context* g_context = nullptr;
static common_sampler* g_sampler = nullptr;

extern "C"
JNIEXPORT jlong JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_initModel(JNIEnv* env, jobject thiz, jstring modelPath) {
    const char* path = env->GetStringUTFChars(modelPath, 0);

    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    g_model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(modelPath, path);

    if (!g_model) {
        LOGe("Failed to load model");
        return 0;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = 2048;
    ctx_params.n_threads = 4;
    ctx_params.n_threads_batch = 4;

    g_context = llama_init_from_model(g_model, ctx_params);
    if (!g_context) {
        LOGe("Failed to initialize context");
        return 0;
    }

    common_params_sampling sparams;
    g_sampler = common_sampler_init(g_model, sparams);

    return reinterpret_cast<jlong>(g_model);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nativeGenerateToken(JNIEnv* env, jobject thiz, jlong modelPtr, jstring prompt, jobject callback) {
    if (!g_context || !g_model || !g_sampler) return;

    const char* pText = env->GetStringUTFChars(prompt, 0);
    std::string promptStr(pText);
    env->ReleaseStringUTFChars(prompt, pText);

    jclass callbackClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(callbackClass, "onToken", "(Ljava/lang/String;)V");

    auto tokens = common_tokenize(g_context, promptStr, true, true);

    llama_batch batch = llama_batch_get_one(tokens.data(), tokens.size());
    if (llama_decode(g_context, batch) != 0) {
        LOGe("Initial decode failed");
        return;
    }

    for (int i = 0; i < 128; i++) {
        llama_token id = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, id, true);

        if (llama_vocab_is_eog(llama_model_get_vocab(g_model), id)) break;

        std::string piece = common_token_to_piece(g_context, id);
        jstring jPiece = env->NewStringUTF(piece.c_str());
        env->CallVoidMethod(callback, onTokenMethod, jPiece);
        env->DeleteLocalRef(jPiece);

        batch = llama_batch_get_one(&id, 1);
        if (llama_decode(g_context, batch) != 0) {
            LOGe("Subsequent decode failed");
            break;
        }
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_deinitModel(JNIEnv* env, jobject thiz, jlong modelPtr) {
    if (g_sampler) common_sampler_free(g_sampler);
    if (g_context) llama_free(g_context);
    if (g_model) llama_model_free(g_model);
    llama_backend_free();
    g_sampler = nullptr;
    g_context = nullptr;
    g_model = nullptr;
}
