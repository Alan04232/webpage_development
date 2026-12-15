#!/usr/bin/env bash
#
# Builds a signed, installable APK for the AhaBoard client without Gradle.
#
# Needs a JDK 17 and an Android SDK with build-tools 34.0.0 and platforms/android-34:
#
#   export JAVA_HOME="$HOME/tools/jdk17"
#   export ANDROID_SDK_ROOT="$HOME/android-sdk"
#   ./android/build-apk.sh        # -> android/ahaboard.apk
#
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_SDK_ROOT:?set ANDROID_SDK_ROOT}"
JDK="${JAVA_HOME:?set JAVA_HOME}"
export PATH="$JDK/bin:$PATH"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"

OUT=build
VERSION_NAME=1.5.0
VERSION_CODE=10
MIN_SDK=23
TARGET_SDK=34

rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "==> resources"
"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/res/resources.zip"
"$BT/aapt2" link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  -R "$OUT/res/resources.zip" \
  --java "$OUT/gen" \
  --min-sdk-version "$MIN_SDK" \
  --target-sdk-version "$TARGET_SDK" \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  --auto-add-overlay

echo "==> java"
"$JDK/bin/javac" -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -classpath "$ANDROID_JAR" \
  -d "$OUT/classes" \
  $(find app/src/main/java "$OUT/gen" -name '*.java')
"$JDK/bin/jar" cf "$OUT/classes.jar" -C "$OUT/classes" .

echo "==> dex"
"$BT/d8" --release --lib "$ANDROID_JAR" --min-api "$MIN_SDK" --output "$OUT/dex" "$OUT/classes.jar"

echo "==> package"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X -0 ../unsigned.apk classes.dex)
"$BT/zipalign" -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "==> sign"
# Use a persistent release keystore when provided, otherwise fall back to debug.keystore.
KEYSTORE="${ANDROID_KEYSTORE:-${ANDROID_DEBUG_KEYSTORE:-$HOME/.android/debug.keystore}}"
KS_PASS="${ANDROID_KEYSTORE_PASS:-android}"
KEY_PASS="${ANDROID_KEY_PASS:-android}"
KEY_ALIAS="${ANDROID_KEY_ALIAS:-androiddebugkey}"
mkdir -p "$(dirname "$KEYSTORE")"
if [ ! -f "$KEYSTORE" ]; then
  "$JDK/bin/keytool" -genkeypair -keystore "$KEYSTORE" \
    -storepass "$KS_PASS" -keypass "$KEY_PASS" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign \
  --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KEY_PASS" \
  --ks-key-alias "$KEY_ALIAS" \
  --out ahaboard.apk "$OUT/aligned.apk"

"$BT/apksigner" verify --print-certs ahaboard.apk
echo "==> built $(pwd)/ahaboard.apk"
