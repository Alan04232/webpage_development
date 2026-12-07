# AhaBoard (Android)

Standalone native Android AI whiteboard tutor inspired by [ahaboard.ai](https://ahaboard.ai/).

## Download APK
Download the latest signed APK from the **[Releases](https://github.com/Alan04232/webpage_development/releases/latest)** page:

> **[Download Latest AhaBoard APK](https://github.com/Alan04232/webpage_development/releases/latest/download/ahaboard.apk)**

### Install on Android
1. Tap **Download Latest AhaBoard APK** above (or open **Releases** on the right).
2. Open the downloaded `ahaboard.apk` and tap **Install** (allow *Install unknown apps* if prompted).

## Features
- **Handwritten Whiteboard Canvas:** Dot-grid board with pen-reveal animation, box-and-arrow diagrams, and mathematically computed `y = f(x)` graphs.
- **Grounded Web Research:** Checks **Wikipedia** and **DuckDuckGo** before teaching and lists verified **Sources**.
- **Teacher's Notes & Synchronized Voice:** Plans internal `[NOTES]` first, speaks each step via `TextToSpeech`, and lets you interrupt anytime with **🎙️ Speak**.
- **3 Learning Modes:** `Topic`, `Exam Prep`, and `Homework`.
- **AI API & Dark Mode:** Connect any OpenAI-compatible API (`OpenAI`, `OpenRouter`, `Groq`, or custom Base URL) in **API & Settings**, or use offline **Demo Mode**, with `System` / `Light` / `Dark` themes.
- **In-App Updates:** Tap **Check for Updates** in **API & Settings → App Updates**.

## Repository Structure
```text
├── .github/workflows/build-apk.yml   # Builds & publishes APK to GitHub Releases
├── android/
│   ├── app/src/main/                 # Android manifest, Java sources, resources
│   └── build-apk.sh                  # Gradle-free build script (JDK 17 + SDK 34)
├── update.json                       # In-app update manifest
└── README.md
```

## Build Locally
Requires **JDK 17** and **Android SDK** (`build-tools;34.0.0`, `platforms;android-34`):
```bash
export JAVA_HOME="$HOME/tools/jdk17"
export ANDROID_SDK_ROOT="$HOME/android-sdk"
./android/build-apk.sh
```
