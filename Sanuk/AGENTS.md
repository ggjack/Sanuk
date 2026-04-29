# Sanuk: Local AI Educational OS

## Project Vision
Sanuk is an Android Custom Launcher designed solely for promoting learning and creating the optimal learning environment. It transforms a standard Android device into a dedicated educational appliance.

## Core Pillars
*   **AI-Driven Learning:** Local LLM inference powers personalized tutoring and content generation.
*   **Focus & Control:** Tight system restrictions (Kiosk Mode) prevent distractions and ensure a safe, dedicated space for students.
*   **Interactive Tools:** Native Android components triggered by the AI to provide hands-on learning experiences.
*   **Data Sovereignty:** All inference and data processing happen locally on-device.

## Architecture Overview
*   **UI:** Jetpack Compose Single-Activity Architecture.
*   **Engine:** `llama.cpp` integrated via NDK/JNI for local inference.
*   **Orchestration:** Kotlin-based layer for context management, tool calling, and workflow logic.
*   **Knowledge Access:** Direct file-based context (PDFs, Textbooks, Notes) and web search capabilities (planned).

## Documentation
*   [Phase 2, 3, 4 PRD Archive](docs/prds/PRD_PHASE_2_3_4.md)
*   [Phase 5 PRD: Fixes & File-Based Context](docs/prds/PRD_PHASE_5.md)
*   [Phase 6 PRD: IME & UI Performance](docs/prds/PRD_PHASE_6.md)
*   [Phase 7 PRD: Persistent Threads & UI Redesign](docs/prds/PRD_PHASE_7.md)
