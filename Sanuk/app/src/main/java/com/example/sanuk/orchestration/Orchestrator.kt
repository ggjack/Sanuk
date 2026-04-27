package com.example.sanuk.orchestration

import com.example.sanuk.llm.LlamaEngine
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.util.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Message(val role: String, val content: String)

class Orchestrator(private val llamaEngine: LlamaEngine) {
    private val messages = mutableListOf<Message>()
    private val maxContextMessages = 10
    private var attachedContext = ""
    private val _isPaused = MutableStateFlow(false)
    private val engineMutex = Mutex()
    
    fun setPaused(paused: Boolean) {
        _isPaused.value = paused
    }

    fun addContext(text: String) {
        attachedContext += "\n$text"
    }

    fun streamResponse(modelPtr: Long, userPrompt: String): Flow<OrchestratorEvent> = flow {
        engineMutex.withLock {
            // 1. RAG (File-based)
            val augmentedPrompt = if (attachedContext.isNotEmpty()) {
                "Attached Context: $attachedContext\n\nUser Question: $userPrompt"
            } else {
                userPrompt
            }

            // 2. Context Window Management
            messages.add(Message("user", augmentedPrompt))
            if (messages.size > maxContextMessages) {
                messages.removeAt(0)
            }

            // 3. Construct System Prompt
            val systemPrompt = "You are an educational assistant. Ground your answers in the provided context if available. If a tool is needed, output structured JSON like {\"tool\": \"name\", \"params\": {}}"
            val fullPrompt = buildFullPrompt(systemPrompt)

            // 4. LLM Call & Interception
            var fullResponse = ""
            llamaEngine.streamTokens(modelPtr, fullPrompt).collect { token ->
                // Throttling: Pause if needed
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
                            emit(OrchestratorEvent.ToolCall(json.getString("tool"), json.optJSONObject("params")))
                            return@collect
                        }
                    } catch (e: Exception) {
                        // Not a complete JSON yet
                    }
                }
                
                emit(OrchestratorEvent.Token(token))
            }
            
            messages.add(Message("assistant", fullResponse))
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
