#!/usr/bin/env bash
# Rebuilds src/test/resources/compat/legacy-consumer-1.3.1.jar: the legacy consumer sources,
# compiled by SDK 1.3.1's own build against SDK 1.3.1. Run from anywhere; needs JDK 17.
# Usage: JAVA_HOME=/path/to/jdk17 ./build-legacy-consumer.sh
set -euo pipefail

BASELINE=201e7a9 # SDK 1.3.1
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(git -C "$HERE" rev-parse --show-toplevel)"
OUT="$REPO/android-data-core-sdk/src/test/resources/compat/legacy-consumer-1.3.1.jar"
WORK="$(mktemp -d)"
trap 'git -C "$REPO" worktree remove --force "$WORK/sdk" >/dev/null 2>&1 || true; rm -rf "$WORK"' EXIT

git -C "$REPO" worktree add --detach "$WORK/sdk" "$BASELINE" >/dev/null 2>&1
cp -r "$HERE/src/io/fastpix/compat" "$WORK/sdk/android-data-core-sdk/src/main/java/io/fastpix/"
cp "$REPO/gradle/wrapper/"* "$WORK/sdk/gradle/wrapper/"
[ -f "$REPO/local.properties" ] && cp "$REPO/local.properties" "$WORK/sdk/"

(cd "$WORK/sdk" && "$JAVA_HOME/bin/java" -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain \
    -Pandroid.useAndroidX=true -Dorg.gradle.jvmargs=-Xmx4g -q :android-data-core-sdk:assembleRelease)

mkdir "$WORK/classes"
unzip -q -p "$WORK/sdk/android-data-core-sdk/build/outputs/aar/android-data-core-sdk-release.aar" classes.jar > "$WORK/classes.jar"
(cd "$WORK/classes" && unzip -q "$WORK/classes.jar" 'io/fastpix/compat/*' && rm -f "$OUT" && zip -qX -r "$OUT" io)
echo "Wrote $OUT"
