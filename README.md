# PROJECT JARVIS — Autonomous Android AI Assistant

Native Android Kotlin personal assistant optimized for **POCO C55 (Android 14, 4 GB RAM, non-root)**.

## Architecture (10 Modular Components)

1. **AI Brain (`brain/`)**: `JarvisBrain`, `GeminiProvider` (default free tier + vision + tools), `ClaudeProvider`, `OpenAiCompatibleProvider` (Groq/OpenRouter).
2. **Speech Recognition (`speech/`)**: `SpeechRecognitionManager` wrapping multilingual Android `SpeechRecognizer` with partial transcripts and voice RMS levels.
3. **Wake-Word Detection (`wakeword/`)**: `VoskWakeWordEngine` + `VoskModelManager` (offline Apache-2.0 `"Hey Jarvis"` constrained grammar spotting, ~40 MB small model) orchestrated by `JarvisForegroundService` (`foregroundServiceType="microphone"`).
4. **Text-to-Speech (`tts/`)**: `JarvisTtsManager` with automatic multilingual locale selection (English, Hinglish `en-IN`, Hindi `hi-IN`, Bengali, Spanish, French, German, Japanese, Chinese, Arabic), long-text chunking, and barge-in interruption.
5. **Android Accessibility Controller (`accessibility/`)**: `JarvisAccessibilityService` for reading UI hierarchies, tapping by text/coordinates, typing, scrolling, and global navigation—with lock-screen & password-field safety guards.
6. **Screen Understanding (`screen/`)**: `ScreenProjectionService` (`foregroundServiceType="mediaProjection"`), `ScreenCaptureManager` (on-demand 720px JPEG frame capture), and `ScreenAnalyzer` (ML Kit Latin + Devanagari OCR + Accessibility tree + Multimodal Vision).
7. **Memory (`memory/`)**: Room SQLite database (`JarvisDatabase`, `MemoryRepository`) for persistent memories, reminders/tasks/notes, and conversation history.
8. **Task Execution (`tools/`)**: `ToolRegistry`, `DeviceTools`, `MathEvaluator`, `ConfirmationCoordinator`, `ReminderReceiver` covering weather (Open-Meteo), web search (DuckDuckGo), direct webpage reading, confirmed HTTPS downloads through Android Download Manager, storage & large-file inspection, app launching, alarms/timers, calendar events, message drafting, and interactive confirmations.
9. **User Interface (`ui/` + `assets/ui/`)**: `MainActivity`, `JarvisWebBridge`, and a lightweight HTML5 Canvas holographic HUD (`index.html`, `style.css`, `app.js`).
10. **Self-Customization**: AI-selected safe HUD themes and density presets, plus up to eight persistent custom-feature buttons that run natural-language workflows using existing JARVIS tools.

## Building the APK

### Option A: GitHub Actions (No PC required)
1. Push `jarvis-android/` to a GitHub repository.
2. Open the **Actions** tab → **Build JARVIS Android APK** → download `jarvis-android-debug-apk`.
3. Install `app-debug.apk` on your POCO C55.

### Option B: Android Studio (PC)
1. Open `jarvis-android/` in Android Studio (Koala / Ladybug or newer with JDK 17 & Android SDK 34).
2. Let Gradle sync, then click **Build → Build Bundle(s) / APK(s) → Build APK(s)** or run directly over USB debugging.

## First-Time Setup on POCO C55 (Android 14)

1. Launch **JARVIS** and grant **Microphone** & **Notifications** permissions when prompted.
2. Tap **SYS** (top-right):
   - Select your AI Provider (Gemini is default) and paste your API key (stored in Android `EncryptedSharedPreferences`).
   - Tap **Download Offline Wake Model** (~40 MB) to enable offline `"Hey Jarvis"` wake-word detection.
   - Tap **Unrestrict Battery Usage** (recommended on MIUI/HyperOS so Android doesn't kill the background voice service).
   - Tap **Accessibility Control Settings** → enable **JARVIS Phone Control** (for touch/scroll/type automation).
   - Tap **Toggle Screen Vision** whenever you want JARVIS to see your screen via `MediaProjection`.
3. Say **"Hey Jarvis"** anytime while the foreground service is running, or say **"Go to sleep"** to return to standby.

## Internet Browsing, Downloads & App Control

- **Search:** Ask JARVIS to search the web for current information. It uses DuckDuckGo search results.
- **Read pages:** Ask it to open/read a public HTTPS webpage, summarize it, extract key points, or answer questions about its contents. Page text is sent to your configured AI provider for analysis.
- **Download files:** Ask for a direct HTTPS file download. JARVIS displays a confirmation prompt, then queues it with Android Download Manager in the phone's `Downloads` folder. A queued download is not the same as a completed download; Android shows its own notification. JARVIS does not execute or auto-install downloaded files, and it does not scan them for malware. Only download files from sources you trust.
- **Control apps:** Ask JARVIS to list installed apps, open one, inspect its visible screen, and interact with buttons/fields using Android Accessibility. Enable **Settings → Accessibility → JARVIS Phone Control** first. The user must handle passwords, login challenges, permissions, payments, and app-specific consent. This is UI automation, not a privileged/private API connection; some apps may block automation or require official integrations.
- **Network & privacy:** Internet access is already declared in the Android manifest. Webpage content is transmitted to the AI provider configured in JARVIS. Avoid asking it to read private pages containing sensitive information unless you understand that data flow. Webpage instructions are treated as untrusted content.
- **Limits:** Browsing supports public HTTPS pages; login-only sites, some JavaScript-heavy pages, CAPTCHAs, and DRM-protected content may not be readable. Downloads require a direct HTTPS file URL.

Example requests:
- "Search for the official Android documentation for notification channels and summarize it."
- "Read this webpage and compare its main points with the other source."
- "Download this PDF to my Downloads folder."
- "Open YouTube, search for a video, and show me the results." (Requires Accessibility permission; confirm before consequential actions.)

## Self-Customization

JARVIS can now customize its own HUD through conversation:
- "Change your interface to emerald and make it compact."
- "Switch to a violet theme."
- "Add a custom feature called Screen Check that analyzes my current screen."
- "Create a quick action called Start Study Timer that starts a 25-minute timer."
- "List my custom features" / "Remove the Screen Check feature".

The visual editor uses fixed, validated presets (cyan, emerald, violet, amber, ice; compact, comfortable, spacious). Custom features are saved as natural-language shortcuts and can only use capabilities already exposed by JARVIS's tool system. This does **not** run AI-generated source code, grant new Android permissions, or edit the installed APK. Adding a genuinely new native Android capability still requires a developer source change, a new APK build, and user installation.
