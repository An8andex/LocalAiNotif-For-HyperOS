#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
sdk_dir=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-"$HOME/Android/Sdk"}}
android_jar=${ANDROID_JAR:-"$sdk_dir/platforms/android-${PLATFORM_API:-36}/android.jar"}
libxposed="libs/libxposed-api-102.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

find src -name '*.java' | LC_ALL=C sort > "$out/sources"
echo tests/MiMoWorkerContractTest.java >> "$out/sources"
javac --release 17 -proc:none -encoding UTF-8 -cp "$android_jar:$libxposed" \
    -d "$out/classes" @"$out/sources"
java -Xverify:all -cp "$out/classes:$android_jar:$libxposed" \
    io.github.internetbugs.localainotif.MiMoWorkerContractTest
