# AhaBoard — AI Whiteboard Tutor (Android)

**AhaBoard** is a standalone native Android AI whiteboard tutor inspired by [ahaboard.ai](https://ahaboard.ai/). It explains concepts step by step on a whiteboard, supports voice read-aloud, lets you attach notes or web links, and connects directly to any OpenAI-compatible AI API.

---

## Download APK (Android)

Tap the link below on your Android phone to download the latest signed APK directly:

> **[Download AhaBoard APK (v1.0.0)](https://github.com/Alan04232/webpage_development/raw/main/releases/ahaboard.apk)**

### How to Install on Your Phone
1. Tap **Download AhaBoard APK** above (or open `releases/ahaboard.apk` and tap **Raw**).
2. Open the downloaded `ahaboard.apk` file from your phone's notification shade or **Files / Downloads** app.
3. If prompted, allow **Install unknown apps** for your browser or file manager, then tap **Install**.

*(You can also install via ADB from a computer: `adb install -r releases/ahaboard.apk`)*

---

## Features
* **3 Learning Modes:** `Topic`, `Exam Prep`, and `Homework` (step-by-step hints without dumping final answers).
* **Connect Any AI Model via API:** Open **API & Settings** in the app to configure any OpenAI-compatible endpoint (`OpenAI`, `OpenRouter`, `Groq`, `Ollama`, or custom Base URL), API key, and model name—with a built-in **Test API Connection** button and offline **Demo Mode** fallback.
* **Voice Tutor (Read Aloud):** Tap **🔊 Speak** on the whiteboard to hear explanations read out loud via Android Text-to-Speech.
* **Attach Notes & Links:** Use **+ File** to attach text notes or **+ URL** to pull webpage text into your lesson.
* **Dark Mode & Customization:** Switch between **System**, **Light**, and **Dark** themes (or use the quick toggle in the top bar), plus customize language (10 languages), creativity (temperature), whiteboard font size, and custom tutor instructions.
* **In-App Updates:** Under **API & Settings → App Updates**, tap **Check for Updates** to pull newer APK releases automatically via [`releases/update.json`](releases/update.json).

---

## Repository Structure
```text
├── .github/workflows/build-apk.yml   # Automated GitHub Actions APK build
├── android/
│   ├── app/src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── java/ai/ahaboard/app/
│   │   │   ├── MainActivity.java     # Whiteboard, Settings, Guide & TTS UI
│   │   │   ├── TutorClient.java      # OpenAI-compatible SSE client & Demo Mode
│   │   │   ├── AppSettings.java      # SharedPreferences persistence
│   │   │   ├── ThemePalette.java     # Light & Dark mode palettes
│   │   │   ├── AppUpdater.java       # JSON update checker & APK downloader
│   │   │   └── ApkFileProvider.java  # ContentProvider for in-app APK installs
│   │   └── res/                      # App icon, strings, styles
│   ├── ahaboard.apk                  # Build output APK
│   └── build-apk.sh                  # Gradle-free build script (JDK 17 + SDK 34)
└── releases/
    ├── ahaboard.apk                  # Latest downloadable APK for phones
    └── update.json                   # In-app update manifest
```

---

## Building from Source
Requires **JDK 17** and **Android SDK** (`build-tools;34.0.0` and `platforms;android-34`):

```bash
export JAVA_HOME="$HOME/tools/jdk17"
export ANDROID_SDK_ROOT="$HOME/android-sdk"
./android/build-apk.sh
cp android/ahaboard.apk releases/ahaboard.apk
```
