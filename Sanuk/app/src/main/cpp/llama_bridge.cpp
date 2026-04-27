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
static int32_t g_n_past = 0;

extern "C"
JNIEXPORT jlong JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nInitModel(JNIEnv* env, jobject thiz, jstring modelPath) {
    if (g_model) {
        LOGi("Model already initialized, clean up first");
        return reinterpret_cast<jlong>(g_model);
    }

    const char* path = env->GetStringUTFChars(modelPath, 0);
    LOGi("Initializing model from: %s", path);

    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    model_params.use_mmap = true;

    g_model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(modelPath, path);

    if (!g_model) {
        LOGe("Failed to load model from file");
        return 0;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = 4096;
    ctx_params.n_threads = 4;
    ctx_params.n_threads_batch = 4;

    g_context = llama_init_from_model(g_model, ctx_params);
    if (!g_context) {
        LOGe("Failed to initialize context");
        llama_model_free(g_model);
        g_model = nullptr;
        return 0;
    }

    common_params_sampling sparams;
    g_sampler = common_sampler_init(g_model, sparams);
    g_n_past = 0;

    LOGi("Model initialized successfully");
    return reinterpret_cast<jlong>(g_model);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nativeGenerateToken(JNIEnv* env, jobject thiz, jlong modelPtr, jstring prompt, jobject callback) {
    if (!g_context || !g_model || !g_sampler) {
        LOGe("Engine not initialized");
        return;
    }

    const char* pText = env->GetStringUTFChars(prompt, 0);
    std::string promptStr(pText);
    env->ReleaseStringUTFChars(prompt, pText);

    jclass callbackClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(callbackClass, "onToken", "(Ljava/lang/String;)V");

    // Correct way to clear memory/KV cache
    llama_memory_clear(llama_get_memory(g_context), false);
    g_n_past = 0;

    bool add_bos = llama_vocab_get_add_bos(llama_model_get_vocab(g_model));
    auto tokens = common_tokenize(g_context, promptStr, add_bos, true);

    if (tokens.empty()) {
        LOGe("Tokenization failed or empty prompt");
        return;
    }

    // Evaluate prompt
    llama_batch batch = llama_batch_init(tokens.size(), 0, 1);
    for (size_t i = 0; i < tokens.size(); i++) {
        common_batch_add(batch, tokens[i], i, {0}, i == tokens.size() - 1);
    }

    if (llama_decode(g_context, batch) != 0) {
        LOGe("Initial decode failed");
        llama_batch_free(batch);
        return;
    }
    g_n_past = tokens.size();
    llama_batch_free(batch);

    // Generation loop
    llama_batch single_batch = llama_batch_init(1, 0, 1);
    for (int i = 0; i < 256; i++) {
        llama_token id = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, id, true);

        if (llama_vocab_is_eog(llama_model_get_vocab(g_model), id)) {
            LOGi("EOG reached");
            break;
        }

        std::string piece = common_token_to_piece(g_context, id);
        jstring jPiece = env->NewStringUTF(piece.c_str());
        env->CallVoidMethod(callback, onTokenMethod, jPiece);
        env->DeleteLocalRef(jPiece);

        // Correctly prepare single token batch with allocated arrays
        common_batch_clear(single_batch);
        common_batch_add(single_batch, id, g_n_past, {0}, true);

        if (llama_decode(g_context, single_batch) != 0) {
            LOGe("Subsequent decode failed at pos %d", g_n_past);
            break;
        }
        g_n_past++;
    }
    llama_batch_free(single_batch);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nDeinitModel(JNIEnv* env, jobject thiz, jlong modelPtr) {
    LOGi("Deinitializing model");
    if (g_sampler) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_context) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    llama_backend_free();
    g_n_past = 0;
}
