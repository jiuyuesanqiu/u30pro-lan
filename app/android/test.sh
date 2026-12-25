#!/bin/sh
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 8 -encoding UTF-8 -d "$tmp" src/Protocol.java src/Dtmf.java ../../gateway/voice/Pairing.java ../../gateway/voice/Ussd.java tests/*.java
java -ea -cp "$tmp" org.u30lan.client.ProtocolTest "$tmp"
