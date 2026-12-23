#!/bin/sh
set -eu
umask 077
[ "$#" -eq 1 ] || { echo "Usage: $0 /new/private/pairing-directory" >&2; exit 2; }
mkdir "$1"
cd "$1"
openssl ecparam -name prime256v1 -genkey -noout -out key.pem
openssl pkcs8 -topk8 -nocrypt -in key.pem -outform DER -out key.der
openssl req -new -x509 -key key.pem -days 3650 -subj '/CN=U30 LAN Gateway' -outform DER -out cert.der
rm key.pem
printf 'Gateway certificate SHA256 (Base64): '
openssl dgst -sha256 -binary cert.der | openssl base64 -A
printf '\n'
