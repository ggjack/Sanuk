#include <jni.h>
#include <string>
#include <vector>
#include <android/log.h>
#include <thread>
#include <mutex>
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
static std::mutex g_engine_mutex;

extern "C"
JNIEXPORT jlong JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nInitModel(JNIEnv* env, jobject thiz, jstring modelPath) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);

    if (g_model) {
        LOGi("Model already initialized, returning existing pointer");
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
    ctx_params.n_ctx = 2048; // Faster memory mapping and cache lookups
    ctx_params.n_threads = 2; // Reduced to 2 to prevent bus contention/throttling
    ctx_params.n_threads_batch = 2;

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
    std::lock_guard<std::mutex> lock(g_engine_mutex);

    if (!g_context || !g_model || !g_sampler) {
        LOGe("Engine not initialized");
        return;
    }

    const char* pText = env->GetStringUTFChars(prompt, 0);
    std::string promptStr(pText);
    LOGi("Native prompt check: [%s]", pText);
    env->ReleaseStringUTFChars(prompt, pText);

    jclass callbackClass = env->GetObjectClass(callback);
    jmethodID onTokenMethod = env->GetMethodID(callbackClass, "onToken", "(Ljava/lang/String;)V");

    // Clear KV cache
    llama_memory_seq_rm(llama_get_memory(g_context), -1, -1, -1);
    g_n_past = 0;

    bool add_bos = llama_vocab_get_add_bos(llama_model_get_vocab(g_model));
    auto tokens = common_tokenize(g_context, promptStr, add_bos, true);

    if (tokens.empty()) {
        LOGe("Tokenization failed or empty prompt");
        return;
    }
    LOGi("Tokenized prompt into %zu tokens", tokens.size());

    // Evaluate prompt
    llama_batch batch = llama_batch_init(tokens.size(), 0, 1);
    for (size_t i = 0; i < tokens.size(); i++) {
        common_batch_add(batch, tokens[i], i, {0}, i == tokens.size() - 1);
    }

    LOGi("Starting initial decode of %zu tokens...", tokens.size());
    int decode_res = llama_decode(g_context, batch);
    if (decode_res != 0) {
        LOGe("Initial decode failed with code: %d", decode_res);
        llama_batch_free(batch);
        return;
    }
    g_n_past = tokens.size();
    llama_batch_free(batch);
    LOGi("Initial decode successful. KV cache position: %d", g_n_past);

    // Generation loop
    LOGi("Entering generation loop...");
    llama_batch single_batch = llama_batch_init(1, 0, 1);
    for (int i = 0; i < 256; i++) {
        llama_token id = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, id, true);

        LOGi("Sampling Heartbeat [Iteration %d]: Sampled Token ID %d", i, id);

        if (llama_vocab_is_eog(llama_model_get_vocab(g_model), id)) {
            LOGi("EOG detected (Token ID %d) at iteration %d. Generation stopping.", id, i);
            break;
        }

        std::string piece = common_token_to_piece(g_context, id);
        LOGi("Generated Piece: '%s'", piece.c_str());

        jstring jPiece = env->NewStringUTF(piece.c_str());
        env->CallVoidMethod(callback, onTokenMethod, jPiece);
        env->DeleteLocalRef(jPiece);

        common_batch_clear(single_batch);
        common_batch_add(single_batch, id, g_n_past, {0}, true);

        int sub_decode_res = llama_decode(g_context, single_batch);
        if (sub_decode_res != 0) {
            LOGe("Decoder stalled at pos %d with code: %d", g_n_past, sub_decode_res);
            break;
        }
        g_n_past++;

        std::this_thread::yield();
    }
    llama_batch_free(single_batch);
    LOGi("Generation loop successfully exited. Total tokens in context: %d", g_n_past);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_example_sanuk_llm_NativeLlamaEngine_nDeinitModel(JNIEnv* env, jobject thiz, jlong modelPtr) {
    std::lock_guard<std::mutex> lock(g_engine_mutex);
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
