#!/usr/bin/env bash
# Check the exact binary and metadata that will be published together.
set -euo pipefail
cd "$(dirname "$0")/.."
tools="${ANDROID_SDK_ROOT:?}/build-tools/34.0.0"
apk=android/ahaboard.apk
cert=$("$tools/apksigner" verify --print-certs "$apk" | awk '/Signer #1 certificate SHA-256 digest:/ {print $NF}')
if [[ "$cert" != ed773f2c439530e95691146aadad374ad87a72b286aaf87ea12837b400299a24 ]]; then
  echo "Signing certificate differs from AhaBoard 1.4.0. Refusing release." >&2
  exit 1
fi
mkdir -p android/build
"$tools/aapt" dump badging "$apk" > android/build/badging.txt
python3 - <<'PY'
import json
from pathlib import Path

manifest = json.loads(Path("update.json").read_text())
version = manifest['versionName']
code = manifest['versionCode']
package = Path("android/build/badging.txt").read_text().splitlines()[0]
if not package.startswith(f"package: name='ai.ahaboard.app' versionCode='{code}' versionName='{version}' "):
    raise SystemExit("APK package or version does not match update.json")
if manifest['apkUrl'] != f"https://github.com/Alan04232/webpage_development/releases/download/v{version}/ahaboard.apk":
    raise SystemExit("APK URL must point to the matching release tag")
print("Release verified", version, code)
PY
