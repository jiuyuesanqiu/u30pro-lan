#!/bin/sh
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 8 -encoding UTF-8 -d "$tmp" src/Protocol.java ../../gateway/voice/Pairing.java tests/*.java
java -ea -cp "$tmp" org.u30lan.client.ProtocolTest "$tmp"
