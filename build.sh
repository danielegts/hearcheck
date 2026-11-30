#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z "$sdk" ]]; then
    echo "Set ANDROID_HOME to your Android SDK directory." >&2
    exit 1
fi

platform="$sdk/platforms/android-36/android.jar"
tools="$sdk/build-tools/35.0.0"
if [[ ! -f "$platform" || ! -x "$tools/aapt2" || ! -x "$tools/d8" ]]; then
    echo "Install Android SDK Platform 36 and Build Tools 35.0.0." >&2
    exit 1
fi

javac=javac
java=java
if [[ -n "${JAVA_HOME:-}" ]]; then
    javac="$JAVA_HOME/bin/javac"
    java="$JAVA_HOME/bin/java"
fi

mkdir -p build/classes build/dex
"$javac" --release 8 -cp "$platform" -d build/classes src/com/danielegts/hearcheck/*.java
"$tools/d8" --lib "$platform" --min-api 23 --output build/dex build/classes/com/danielegts/hearcheck/*.class
temporary_apk=build/unsigned-unaligned.apk
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -o "$temporary_apk"
(cd build/dex && zip -q -0 ../unsigned-unaligned.apk classes.dex)
"$tools/zipalign" -f 4 "$temporary_apk" build/hearcheck-unsigned.apk
rm "$temporary_apk"

mkdir -p build/tests
"$javac" -d build/tests src/com/danielegts/hearcheck/{Signal,TestArchive,SessionCsv,SessionMetrics}.java tests/*.java
"$java" -cp build/tests com.danielegts.hearcheck.SignalCheck
"$java" -cp build/tests com.danielegts.hearcheck.ArchiveCheck
"$java" -cp build/tests com.danielegts.hearcheck.SessionCheck
echo "Built build/hearcheck-unsigned.apk"
