#!/bin/sh
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
mkdir -p out/classes
javac --release 8 -d out/classes RestoreVoice.java ../../gateway/voice/LanConfig.java
"$sdk/build-tools/35.0.0/d8" --min-api 34 --lib "$sdk/platforms/android-35/android.jar" --output out/ims.jar out/classes/one/u30/voice/*.class
