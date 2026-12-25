#!/bin/sh
# Offline only. Requires Xcode and JDK 17.
set -eu
cd "$(dirname "$0")"
mkdir -p .derived
work=$(mktemp -d .derived/interop.XXXXXX)
trap 'rm -rf "$work"' EXIT
xcrun swiftc -swift-version 6 Sources/Pairing.swift Sources/U30.swift Sources/U30CallHistory.swift \
    Sources/U30Inbox.swift Sources/U30SMS.swift Sources/U30DTMF.swift Sources/U30Service.swift Tests/main.swift -o "$work/test"
"$work/test" "$work"
javac --release 8 -d "$work" Tests/Interop.java ../../gateway/voice/Pairing.java ../../gateway/voice/Ussd.java
java -cp "$work" one.u30.voice.Interop "$work"
