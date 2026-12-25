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
tmp=$(mktemp -d out/tmp.XXXXXXXX)
trap 'rm -rf "$tmp"' EXIT
qr=out/zxing.jar
artifact=com/google/zxing/core/3.5.3/core-3.5.3.jar
verify_zxing() {
    printf '%s  %s\n' 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 "$1" | shasum -a 256 -c - >/dev/null
}
if [ ! -f "$qr" ] || ! verify_zxing "$qr"; then
    # Maven Central may rate-limit shared CI addresses. Only cache verified bytes.
    for base in https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2; do
        if curl -fsSL --proto '=https' --connect-timeout 8 --max-time 45 "$base/$artifact" -o "$tmp/qr.jar" &&
            verify_zxing "$tmp/qr.jar"; then
            mv "$tmp/qr.jar" "$qr"
            break
        fi
    done
    [ -f "$qr" ] && verify_zxing "$qr" || { echo "无法下载并验证 ZXing 3.5.3，请检查网络后重试。" >&2; exit 1; }
fi
"$bt/aapt2" compile --dir res -o "$tmp/res.zip"
"$bt/aapt2" link -o "$tmp/base.apk" -I "$a" --manifest AndroidManifest.xml -A assets "$tmp/res.zip"
javac --release 8 -encoding UTF-8 -classpath "$a:$qr" -d "$tmp/classes" src/*.java
"$bt/d8" --min-api 28 --lib "$a" --output "$tmp" "$tmp"/classes/org/u30lan/client/*.class "$qr"
(cd "$tmp"; "$bt/aapt" add base.apk classes.dex)
"$bt/zipalign" -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
"$bt/apksigner" sign --ks "$ANDROID_KEYSTORE" --ks-pass "file:$ANDROID_PASSWORD_FILE" --out out/U30LAN.apk "$tmp/aligned.apk"
"$bt/apksigner" verify out/U30LAN.apk
echo 'app/android/out/U30LAN.apk'
