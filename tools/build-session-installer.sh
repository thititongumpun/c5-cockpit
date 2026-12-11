#!/bin/bash
# Build the app_process installer dex (plan 050) -> build/session-installer/classes.dex, prints its path + sha256.
# Usage: tools/build-session-installer.sh   (ANDROID_HOME overrides local.properties sdk.dir)
set -euo pipefail
cd "$(dirname "$0")/.."
SDK=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties 2>/dev/null)}
JAR=$SDK/platforms/android-34/android.jar # android-<compileSdk from app/build.gradle.kts>
D8=$(ls -d "$SDK"/build-tools/*/d8 2>/dev/null | sort -V | tail -1) # newest installed (Mac has 34.0.0, Linux 36.0.0)
[ -f "$JAR" ] && [ -x "$D8" ] || { echo "need $JAR and $D8: set ANDROID_HOME" >&2; exit 1; }

OUT=build/session-installer
rm -rf "$OUT" && mkdir -p "$OUT/classes"
javac --release 11 -cp "$JAR" -d "$OUT/classes" tools/session-installer/SessionInstall.java
"$D8" --min-api 30 --lib "$JAR" --output "$OUT" $(find "$OUT/classes" -name '*.class')
echo "$PWD/$OUT/classes.dex"
shasum -a 256 "$OUT/classes.dex" | cut -d' ' -f1
