package com.example.sanuk.llm

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

interface LlamaEngine {
    suspend fun initModel(modelPath: String): Long
    suspend fun deinitModel(modelPtr: Long)
    fun streamTokens(modelPtr: Long, prompt: String): Flow<String>
}

class NativeLlamaEngine : LlamaEngine {
    companion object {
        private const val TAG = "NativeLlamaEngine"
        init {
            try {
                System.loadLibrary("llama_bridge")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load llama_bridge: ${e.message}")
            }
        }
    }

    override suspend fun initModel(modelPath: String): Long = withContext(Dispatchers.IO) {
        try {
            return@withContext nInitModel(modelPath)
        } catch (e: Exception) {
            Log.e(TAG, "Error in initModel: ${e.message}")
            return@withContext 0L
        }
    }

    override suspend fun deinitModel(modelPtr: Long): Unit = withContext(Dispatchers.IO) {
        try {
            nDeinitModel(modelPtr)
        } catch (e: Exception) {
            Log.e(TAG, "Error in deinitModel: ${e.message}")
        }
    }

    private external fun nInitModel(modelPath: String): Long
    private external fun nDeinitModel(modelPtr: Long)
    private external fun nativeGenerateToken(modelPtr: Long, prompt: String, callback: TokenCallback)

    override fun streamTokens(modelPtr: Long, prompt: String): Flow<String> = callbackFlow {
        withContext(Dispatchers.Default) {
            try {
                nativeGenerateToken(modelPtr, prompt, object : TokenCallback {
                    override fun onToken(token: String) {
                        trySend(token)
                    }
                })
            } catch (e: Exception) {
                Log.e(TAG, "Error in nativeGenerateToken: ${e.message}")
                trySend("Error during inference")
            }
            close()
        }
        awaitClose { }
    }
}

interface TokenCallback {
    fun onToken(token: String)
}
