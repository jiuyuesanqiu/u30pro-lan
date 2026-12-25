#!/bin/sh
# Assemble a fresh installation directory, intentionally excluding any private keys.
set -eu
cd "$(dirname "$0")/.."
[ "$#" = 1 ] || { echo "Usage: $0 /new/staging-directory" >&2; exit 2; }
stage=$1
mkdir "$stage"
cp gateway/voice/out/router.jar gateway/voice/start.sh gateway/voice/env gateway/voice/gateway.properties.example "$stage/"
cp gateway/voice/out/sender/sender.apk device/ims/out/ims.jar device/ims/u30-ims.sh device/start-lan.sh device/preflight.sh device/install-on-device.sh "$stage/"
cp device/overlay/out/voice-capable.apk device/overlay/module.prop "$stage/"
(cd "$stage" && shasum -a 256 router.jar sender.apk ims.jar voice-capable.apk > SHA256SUMS)
echo "Staged only build artifacts and scripts. Use ./u30 setup for fresh installs or add gateway.properties, key.der, cert.der and iphone.pin manually."
