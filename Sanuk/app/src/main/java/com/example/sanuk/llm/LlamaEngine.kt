package com.example.sanuk.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

interface LlamaEngine {
    fun initModel(modelPath: String): Long
    fun deinitModel(modelPtr: Long)
    fun streamTokens(modelPtr: Long, prompt: String): Flow<String>
}

class NativeLlamaEngine : LlamaEngine {
    companion object {
        init {
            try {
                System.loadLibrary("llama_bridge")
            } catch (e: UnsatisfiedLinkError) {
                // Ignore for previews/unit tests
            }
        }
    }

    override external fun initModel(modelPath: String): Long
    override external fun deinitModel(modelPtr: Long)
    private external fun nativeGenerateToken(modelPtr: Long, prompt: String, callback: TokenCallback)

    override fun streamTokens(modelPtr: Long, prompt: String): Flow<String> = callbackFlow {
        withContext(Dispatchers.Default) {
            try {
                nativeGenerateToken(modelPtr, prompt, object : TokenCallback {
                    override fun onToken(token: String) {
                        trySend(token)
                    }
                })
            } catch (e: UnsatisfiedLinkError) {
                trySend("Native engine not available")
            }
            close()
        }
        awaitClose { }
    }
}

interface TokenCallback {
    fun onToken(token: String)
}
