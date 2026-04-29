package com.example.sanuk.orchestration

import com.example.sanuk.llm.LlamaEngine
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.util.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import android.util.Log

data class Message(val role: String, val content: String)

class Orchestrator(private val llamaEngine: LlamaEngine) {
    private val TAG = "Orchestrator"
    private val messages = mutableListOf<Message>()
    private val maxContextTokens = 3000 // Simplified token limit check
    private var attachedContext = ""
    private val _isPaused = MutableStateFlow(false)
    private val engineMutex = Mutex()
    
    fun setPaused(paused: Boolean) {
        _isPaused.value = paused
    }

    fun addContext(text: String) {
        attachedContext += "\n$text"
    }

    fun clearHistory() {
        messages.clear()
    }

    fun loadHistory(history: List<Message>) {
        messages.clear()
        messages.addAll(history)
    }

    suspend fun generateTitle(modelPtr: Long, firstPrompt: String): String {
        val titlePrompt = "Task: Generate a 3-5 word title for a conversation starting with: \"$firstPrompt\". Output ONLY the title text."
        var title = ""
        try {
            withTimeoutOrNull(5000) {
                llamaEngine.streamTokens(modelPtr, titlePrompt).collect { token ->
                    title += token
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error generating title: ${e.message}")
        }
        return title.trim().removeSurrounding("\"").ifEmpty { "New Session" }
    }

    fun streamResponse(modelPtr: Long, userPrompt: String): Flow<OrchestratorEvent> = flow {
        try {
            engineMutex.withLock {
                Log.d(TAG, "Acquired lock for streamResponse")
                // 1. RAG (File-based)
                val augmentedPrompt = if (attachedContext.isNotEmpty()) {
                    "Attached Context: $attachedContext\n\nUser Question: $userPrompt"
                } else {
                    userPrompt
                }

                // 2. Context Window Management
                messages.add(Message("user", augmentedPrompt))
                while (messages.sumOf { it.content.length } > maxContextTokens * 4) {
                    messages.removeAt(0)
                }

                // 3. Construct System Prompt
                // Simple, rigid format to prevent looping/hallucination
                val fullPrompt = "User: $userPrompt\nAssistant: "

                Log.d(TAG, "Sending simplified prompt to LLM...")

                // 4. LLM Call & Interception
                var fullResponse = ""
                
                withTimeoutOrNull(60000) { // 60s timeout for safety
                    llamaEngine.streamTokens(modelPtr, fullPrompt).collect { token ->
                        while (_isPaused.value) {
                            delay(100)
                        }

                        fullResponse += token
                        
                        // Check for tool call pattern
                        val trimmed = fullResponse.trim()
                        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                            try {
                                val json = JSONObject(trimmed)
                                if (json.has("tool")) {
                                    val toolName = json.getString("tool")
                                    val params = json.optJSONObject("params")
                                    emit(OrchestratorEvent.ToolCall(toolName, params))
                                    return@collect
                                }
                            } catch (e: Exception) { }
                        }
                        
                        emit(OrchestratorEvent.Token(token))
                        
                        // Explicitly yield to allow UI thread to refresh
                        yield()
                    }
                }
                
                if (fullResponse.trim().isEmpty()) {
                    Log.w(TAG, "Engine produced only whitespace or EOG immediately")
                    emit(OrchestratorEvent.Token("I'm sorry, I'm having trouble thinking clearly right now. Could you please rephrase or try again?"))
                }
                
                messages.add(Message("assistant", fullResponse))
                Log.d(TAG, "Finished streamResponse, released lock")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in streamResponse: ${e.message}")
            emit(OrchestratorEvent.Token("\n[System Error: ${e.message}]"))
        }
    }

    private fun buildFullPrompt(systemPrompt: String): String {
        val sb = StringBuilder()
        sb.append("System: $systemPrompt\n")
        for (msg in messages) {
            val role = msg.role.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
            sb.append("$role: ${msg.content}\n")
        }
        sb.append("Assistant: ")
        return sb.toString()
    }
}

sealed class OrchestratorEvent {
    data class Token(val text: String) : OrchestratorEvent()
    data class ToolCall(val name: String, val params: JSONObject?) : OrchestratorEvent()
}
