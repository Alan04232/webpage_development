# AhaBoard for Android and the web

An independent whiteboard tutor inspired by ahaboard.ai. Ask about a topic, review for an exam or work through homework one hint at a time.

## Connect OpenRouter

1. Create a personal [OpenRouter key](https://openrouter.ai/keys). Keep it out of source files and GitHub Actions.
2. On Android, open **API & Settings**, select **OpenRouter**, enter the key and save. On the web, use **Settings**. The default model is `openrouter/free`. Availability and rate limits vary. Other models may use paid credits.
3. Enter a question and choose a learning mode. Ask follow-ups on the same board. Clear the board or choose **New lesson** when switching subjects.

The website keeps the key in memory until reload. Android stores settings in private app preferences on the device. Questions and recent context go to the configured AI service. Android can also send attached material to the model and search external sources when web research is enabled. Check important answers independently.

## Website

Try the three sample lessons without a key. Step through a lesson, review earlier steps and select **Read aloud** in browsers that support speech synthesis.

Serve locally with `python3 -m http.server 3000 --directory docs` and visit http://localhost:3000/. There is no build step. To publish, push the files to main and select **Settings → Pages → Deploy from a branch → main → /docs → Save**. The expected address is https://alan04232.github.io/webpage_development/ once deployed.

For browser tests, install Python Playwright and Chromium, then run `python tests/web.py`. The tests intercept API calls and require no credits.

## Android

The native app includes voice input, spoken explanations, document attachments and a drawing canvas. [GitHub Releases](https://github.com/Alan04232/webpage_development/releases) lists published APKs. The Android workflow runs when Android files or update.json change on main.

For a local build, set JAVA_HOME to JDK 17 and ANDROID_SDK_ROOT to an SDK containing build-tools 34.0.0 and platform android-34. Run `bash android/build-apk.sh`. The output is android/ahaboard.apk.

For compatible updates, configure the same signing identity across builds using the workflow secrets ANDROID_KEYSTORE_B64, ANDROID_KEYSTORE_PASS, ANDROID_KEY_ALIAS and ANDROID_KEY_PASS. Without a persistent keystore, builds use a debug certificate and may require uninstalling an older copy, which erases its local data.
