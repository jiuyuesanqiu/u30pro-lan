#!/bin/sh
set -eu
cd "$(dirname "$0")"
a="$ANDROID_HOME/platforms/android-35/android.jar"
bt="$ANDROID_HOME/build-tools/35.0.0"
out=../out/sender
mkdir -p "$out"
javac --release 8 -classpath "$a" -d "$out" Dispatch.java Result.java
"$bt/d8" --min-api 34 --lib "$a" --output "$out" "$out"/one/u30/lan/sender/*.class
"$bt/aapt" package -f -M AndroidManifest.xml -I "$a" -F "$out/base.apk"
cd "$out"
"$bt/aapt" add base.apk classes.dex
"$bt/zipalign" -f 4 base.apk aligned.apk
"$bt/apksigner" sign --ks "${SMS_KEYSTORE:?}" --ks-pass file:"${SMS_PASSWORD_FILE:?}" --out sender.apk aligned.apk
"$bt/apksigner" verify sender.apk
