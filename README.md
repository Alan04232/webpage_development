# AhaBoard for Android and the web

An independent whiteboard tutor inspired by ahaboard.ai. Ask about a topic, review for an exam or work through homework one hint at a time.

## Connect OpenRouter

1. Create a personal [OpenRouter key](https://openrouter.ai/keys). Keep it out of source files and GitHub Actions.
2. On Android, open **API & Settings**, select **OpenRouter**, enter the key and save. On the web, use **Settings**. The default model is `openrouter/free`. Availability and rate limits vary. Other models may use paid credits.
3. Enter a question and choose a learning mode. Ask follow-ups on the same board. Clear the board or choose **New lesson** when switching subjects.

The website keeps the key in memory until reload. Android encrypts the API key with AES-GCM using Android Keystore. The saved API base URL is part of that protection. Changing the provider clears the key field. If the device cannot unlock the key, re-enter it in Settings. Questions and recent context go to the configured AI service. Android can also send attached material to the model and search external sources when web research is enabled. Check important answers independently.

## Learning and revision

- **Topic** walks through a subject with an example. Ask a follow-up in the same session. **Exam Prep** includes practice. **Homework** offers hints. **Revise** requests a short recap with a diagram, comparison and self-test.
- The web app shows the full answer, supports stepping through it and lets you reopen previous questions. Choose **Quick revision** to review a lesson without requesting another answer. On Android, tap **Guide → Try a sample lesson** for a stack diagram and table without an API key.
- For KTU courses, use **Search · KTU** on Android or **KTU notes & papers** on the website. Try CST201. Look up a course code on [KTU Notes](https://ktunotes.in/) or open [KTU Special](https://ktuspecial.in/pyq/) for previous papers. Verify the scheme and exam date. Paste an actual question or attach a text-based PDF on Android for help with that question. An index entry only identifies a resource.
- Enable search when you want the tutor to look up a topic. Search is optional. Topic keywords can go to Wikipedia, Crossref and the KTU sites. Avoid private information. Search does not send these sites your API key, chat history or attachments. IEEE and Nature Portfolio entries use public Crossref DOI records and abstracts when available. Check the linked papers for details. The source list shows what was retrieved, not a guarantee that every claim is supported.

## Website

Try the three sample lessons without a key. Step through a lesson, review earlier steps and select **Read aloud** in browsers that support speech synthesis.

Serve locally with `python3 -m http.server 3000 --directory docs` and visit http://localhost:3000/. There is no build step. To publish, push the files to main and select **Settings → Pages → Deploy from a branch → main → /docs → Save**. Visit https://alan04232.github.io/webpage_development/.

For browser tests, install Python Playwright and Chromium, then run `python tests/web.py`. The tests intercept API calls and require no credits.

## Android

The native app includes voice input, spoken explanations, document attachments and a drawing canvas. [GitHub Releases](https://github.com/Alan04232/webpage_development/releases) lists published APKs. The Android workflow runs when Android files or update.json change on main.

For a local build, set JAVA_HOME to JDK 17 and ANDROID_SDK_ROOT to an SDK containing build-tools 34.0.0 and platform android-34. Run `bash android/build-apk.sh`. The output is android/ahaboard.apk.

For compatible updates, configure the same signing identity across builds using the workflow secrets ANDROID_KEYSTORE_B64, ANDROID_KEYSTORE_PASS, ANDROID_KEY_ALIAS and ANDROID_KEY_PASS. Without a persistent keystore, local builds use a debug certificate. These builds are for testing only.

## App updates

Version 1.4.1 checks for updates on startup at most once a day after a successful check. Use **API & Settings → App Updates** to change that preference or select **Check for Updates** anytime. The app checks the APK package, version and signing certificate before asking Android to install it. Installation requires your approval.

The 1.4.0 workspace build and 1.4.1 use the same signing certificate. Older GitHub releases used different keys. If Android refuses an upgrade from those releases, save your settings and make sure you can recover your OpenRouter key before uninstalling. Uninstalling clears local data.

For each release, increase VERSION_CODE and VERSION_NAME in android/build-apk.sh and update the matching fields and tagged URL in update.json. Use the original keystore. The workflow checks the certificate and manifest with `bash android/check-release.sh` and skips publication if the signing secret is unavailable. For manual releases, run the same check with the Android SDK and JDK on PATH, then attach android/ahaboard.apk and update.json to the GitHub release for the matching tag. Keep a private backup of the signing key outside the repo.

If GitHub does not have the signing secret, you can publish a locally signed APK from a separate worktree. Start from the release source on main and create a branch named signed/vX.Y.Z matching update.json. Add only android/ahaboard.apk with `git add -f android/ahaboard.apk`, commit and push the branch. GitHub Actions verifies the APK and tags the parent source commit. Never add a keystore to a branch.
