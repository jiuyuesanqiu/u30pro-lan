#!/bin/sh
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
bt="$sdk/build-tools/35.0.0"
mkdir -p out
"$bt/aapt2" compile --dir res -o out/res.zip
"$bt/aapt2" link -I "$sdk/platforms/android-35/android.jar" --manifest AndroidManifest.xml --auto-add-overlay -o out/raw.apk out/res.zip
"$bt/zipalign" -f 4 out/raw.apk out/aligned.apk
"$bt/apksigner" sign --ks "${SMS_KEYSTORE:?}" --ks-pass "file:${SMS_PASSWORD_FILE:?}" --out out/voice-capable.apk out/aligned.apk
"$bt/apksigner" verify out/voice-capable.apk
