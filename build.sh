#!/bin/bash
# Buduje darmowy menedżer plików na TV: ./build.sh [Debug|Release]
set -e; cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17}" ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
V=${1:-Release}
"${GRADLE:-./gradlew}" -q --console=plain "assemble$V"
ls -l app/build/outputs/apk/*/*.apk
