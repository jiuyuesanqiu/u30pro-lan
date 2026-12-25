#!/bin/sh
set -eu
cd "$(dirname "$0")"
umask 077
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Set ANDROID_HOME to your Android SDK}}
a="$sdk/platforms/android-35/android.jar"
bt="$sdk/build-tools/35.0.0"
[ -f "$a" ] && [ -x "$bt/aapt2" ] || { echo 'Install platforms;android-35 and build-tools;35.0.0' >&2; exit 1; }
mkdir -p out
if [ -z "${ANDROID_KEYSTORE:-}" ] && [ -z "${ANDROID_PASSWORD_FILE:-}" ]; then
    keys="${XDG_DATA_HOME:-$HOME/.local/share}/u30lan/android"
    mkdir -p "$keys"
    ANDROID_KEYSTORE="$keys/debug.p12"
    ANDROID_PASSWORD_FILE="$keys/password"
    if [ ! -e "$ANDROID_KEYSTORE" ] && [ ! -e "$ANDROID_PASSWORD_FILE" ]; then
        openssl rand -hex 32 > "$ANDROID_PASSWORD_FILE"
        keytool -genkeypair -alias debug -keystore "$ANDROID_KEYSTORE" -storetype PKCS12 \
            -storepass:file "$ANDROID_PASSWORD_FILE" -keyalg RSA -keysize 2048 \
            -validity 10000 -dname 'CN=U30 LAN Local Debug'
    fi
fi
[ -r "${ANDROID_KEYSTORE:?}" ] && [ -r "${ANDROID_PASSWORD_FILE:?}" ] || { echo 'Check signing key and password file' >&2; exit 1; }
qr=out/zxing.jar
if [ ! -f "$qr" ]; then
    curl --fail --location --retry 2 --max-time 60 \
        'https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar' -o "$qr.tmp"
    mv "$qr.tmp" "$qr"
fi
printf '%s  %s\n' 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 "$qr" | shasum -a 256 -c -
tmp=$(mktemp -d out/tmp.XXXXXXXX)
trap 'rm -rf "$tmp"' EXIT
"$bt/aapt2" compile --dir res -o "$tmp/res.zip"
"$bt/aapt2" link -o "$tmp/base.apk" -I "$a" --manifest AndroidManifest.xml -A assets "$tmp/res.zip"
javac --release 8 -encoding UTF-8 -classpath "$a:$qr" -d "$tmp/classes" src/*.java
"$bt/d8" --min-api 28 --lib "$a" --output "$tmp" "$tmp"/classes/org/u30lan/client/*.class "$qr"
(cd "$tmp"; "$bt/aapt" add base.apk classes.dex)
"$bt/zipalign" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
"$bt/apksigner" sign --ks "$ANDROID_KEYSTORE" --ks-pass "file:$ANDROID_PASSWORD_FILE" --out out/U30LAN.apk "$tmp/aligned.apk"
"$bt/apksigner" verify out/U30LAN.apk
echo 'app/android/out/U30LAN.apk'
