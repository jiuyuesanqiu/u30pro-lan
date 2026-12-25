#!/bin/sh
set -eu
cd "$(dirname "$0")"
sdk=${ANDROID_HOME:?}
a=$sdk/platforms/android-35/android.jar
mkdir -p out/gateway-classes
javac --release 8 -classpath "$a" -d out/gateway-classes Gateway.java Pairing.java LanConfig.java Routes.java Wire.java CallHistory.java Inbox.java Sender.java SimNumber.java Ussd.java UssdRadio.java
"$sdk/build-tools/35.0.0/d8" --min-api 34 --lib "$a" --output out/router.jar out/gateway-classes/one/u30/voice/*.class
