# PRD 7: Conversation-Centric Learning Interface & Thread Management

## 1. Objective
Pivot the application architecture from a category-based "Module" system to a conversation-centric chatbot interface. This phase focuses on multi-turn persistence, chat history management, and a modernized UI that mirrors standard AI assistants while maintaining the "Educational OS" guardrails.

## 2. Technical Requirements

### 2.1 UI Redesign: The Conversation Dashboard
*   **Remove Modules:** Delete the "Reading" and "Math" dashboard cards.
*   **Thread List Home:** The primary launcher screen should now display a list of recent conversation threads, sorted by most recent activity.
*   **"New Learning Session":** A prominent Action Button to start a fresh, empty conversation thread.
*   **Chat Interface:** A dedicated screen for active threads with message bubbles, auto-scrolling, and a persistent input field.

### 2.2 Thread Management & Persistence
*   **Local Chat Database:** Implement a **Room Database** to store `ChatThread` and `ChatMessage` entities. 
*   **Auto-Titling:** When a new thread starts, the LLM should be tasked with generating a brief (3-5 word) title based on the first user prompt.
*   **CRUD Operations:** Allow users to delete threads or rename them manually from the history list.

### 2.3 Continuous Context & UX Reliability
*   **Rolling Memory:** The `Orchestrator` must load the last N messages from the database when a thread is opened.
*   **Auto-Resume/Retry:** If a user re-enters a thread where the last message was from the user (and no response was generated), the AI should automatically trigger a generation attempt.
*   **Interruptible Generation:** Implement a "Stop" button available while the AI is "Thinking..." or streaming tokens. This should cancel the active coroutine job and release the engine mutex immediately.
*   **Context Efficiency:** Implement a strategy to summarize old messages if the thread exceeds 4096 tokens.

### 2.4 Educational Personalization & Vetted Research
*   **Thread Goals:** Allow users to "Attach Context" (textbooks/PDFs) to a specific thread.
*   **Wikipedia Research Mode:** A dedicated "Research" tool. When activated, it opens a restricted WebView that only allows navigation within `*.wikipedia.org`. Any attempts to leave the domain are blocked, maintaining the "Educational OS" guardrail while allowing vast knowledge exploration.
*   **AI Persona:** Maintain a consistent "Tutor" persona.

### 2.5 Voice Interactivity (Hands-Free Learning)
*   **Push-to-Talk (PTT):** Implement a prominent microphone button. Use Android's `SpeechRecognizer` (on-device if available) to capture user questions.
*   **Voice Response (TTS):** If a question was asked via PTT, the AI should automatically read its response aloud using Android's `TextToSpeech` engine.
*   **Audio Visualizer:** Provide simple UI feedback during voice capture to indicate the system is listening.

## 3. Brainstormed Feature Ideas (Future Scope)
*   **Topic Tagging:** Automatically tag threads with subjects.
*   **Learning Progress Tracking:** Analyze thread content for mastery reports.
*   **Kiosk App-Linking:** Ability for the AI to "suggest" opening a specific vetted educational app.

## 4. Acceptance Criteria
*   The app launches into a list of previous conversations.
*   Clicking a conversation thread restores the full message history.
*   The LLM correctly references context from 5+ turns ago.
*   Starting a "New Chat" creates a unique entry in the database.
*   The "Reading" and "Math" cards are completely removed.
