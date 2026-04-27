# PRD 5: Model Loading Fixes, File Access & UI/UX Improvements

## 1. Objective
Refine the model loading process, improve system stability (Admin Mode PIN), enhance the user experience with better file handling, and pivot from a vector database to direct file-based context retrieval.

## 2. Technical Requirements

### 2.1 Model Loading & File Selection
*   **Fix `LoadModel` Reliability:** Investigate and fix why GGUF models fail to load. Ensure correct memory mapping and path resolution.
*   **System File Picker:** Replace the plain text file path input with a native Android file picker (`Intent.ACTION_OPEN_DOCUMENT`) to allow users to select `.gguf` files easily.
*   **Permission Management:** Ensure `READ_EXTERNAL_STORAGE` (or `READ_MEDIA_...` for newer Android versions) is correctly handled.

### 2.2 System Stability & Admin Mode
*   **Admin PIN Logic:** Fix errors in the `AdminPinDialog`. Ensure correct state management and reliable exiting of Kiosk mode.
*   **Security:** Ensure the PIN prompt cannot be bypassed via hardware buttons or system gestures.

### 2.3 Knowledge Base Pivot (File-Based Context)
*   **Remove Vector Database:** Remove ObjectBox dependencies and related logic.
*   **File-Based RAG:** Implement a simple text extractor (e.g., for PDFs or Text files) to allow users to "attach" context to a learning session.
*   **Prompt Injection:** Read attached files and inject their content into the LLM system prompt as context.

### 2.4 UI/UX Enhancements
*   **Theming:** Refine the `SanukTheme` for a more polished "Educational OS" look.
*   **Interaction Design:** Improve the dashboard layout and module transitions.
*   **Feedback Mechanism:** Provide better visual feedback during model loading and token generation.

## 3. Acceptance Criteria
*   The user can select a `.gguf` model from device storage using a file picker, and it loads successfully.
*   The Admin PIN works reliably to exit Kiosk mode.
*   The user can upload a text file/document, and the LLM correctly references its content in the chat.
*   The UI feels fluid and follows high-contrast, child-friendly design principles.
