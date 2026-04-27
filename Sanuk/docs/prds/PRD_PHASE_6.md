# PRD 6: Professionalizing the Educational Appliance (Stability, Onboarding & UI Fluidity)

## 1. Objective
Transform the prototype into a production-ready "Educational Appliance" by resolving critical stability issues (ANRs and native crashes), implementing a secure onboarding flow, and ensuring a zero-lag user interface even under heavy background load.

## 2. Technical Requirements

### 2.1 Stability & Performance (Fixing the Logs)
*   **ANR Mitigation (Main Thread Offloading):** 
    *   As identified in logs (Skipped 2582 frames), model loading and context processing are currently blocking the main thread.
    *   **Requirement:** Move all `LlamaEngine` calls (init, tokenize, generate) strictly to `Dispatchers.Default` or a dedicated background executor.
*   **Native Crash Fix (RMS Norm):**
    *   Logs report `assertion "scale > 0.0f" failed` in `ggml_compute_forward_rms_norm_f32`.
    *   **Requirement:** Investigate the JNI boundary to ensure prompt tokens are correctly passed and the model KV cache is not corrupted. Add sanity checks for model scale factors during initialization.
*   **Inference Throttling:** 
    *   Temporarily pause LLM token generation when administrative dialogs are active to prioritize system animation resources.

### 2.2 Onboarding & Security
*   **Persistent PIN Setup:**
    *   **Requirement:** On the first launch, the user must be prompted to set an Administrative PIN. 
    *   **Requirement:** Store this PIN securely using `EncryptedSharedPreferences` or `DataStore`. It must persist across device restarts and app updates.
*   **Kiosk Mode Lockdown:** 
    *   Ensure the `AdminPinDialog` cannot be dismissed without the correct PIN once Kiosk mode is active.

### 2.3 UX Feedback & Transparency
*   **Loading States:** 
    *   Replace the "black screen" or frozen UI during model initialization with a dedicated loading screen or a high-visibility progress indicator.
*   **Action Feedback (Toasts/Snackbars):** 
    *   Provide clear visual confirmation (e.g., "Kiosk Mode Enabled", "Invalid PIN") when administrative actions are performed. Currently, the UI clears input without indicating success or failure.

### 2.4 IME & Inset Handling
*   **Fluid Keyboard Animations:** 
    *   Resolve `IME_INSETS_SHOW_ANIMATION` timeouts by properly integrating `WindowInsets.ime`.
    *   Use `Modifier.imePadding()` to ensure the `AdminPinDialog` and chat inputs animate smoothly with the soft keyboard.
*   **Window Configuration:** 
    *   Set `windowSoftInputMode="adjustResize"` in the manifest and enable `enableEdgeToEdge()` in the Activity.

## 3. Acceptance Criteria
*   **No ANRs:** The app remains responsive during model loading (verified by absence of "Skipped frames" logs).
*   **Crash-Free Chat:** The LLM consistently generates responses without triggering native SIGABRT errors.
*   **First-Run Flow:** A fresh install prompts for PIN setup; the PIN works immediately and after a device reboot.
*   **Zero Overlap:** The keyboard never obscures the Admin PIN input field or action buttons.
*   **Clear Feedback:** Every administrative button press results in a visible UI change or notification.
