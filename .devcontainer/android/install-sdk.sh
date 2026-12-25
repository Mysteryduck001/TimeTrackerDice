#!/bin/sh
# Installs the Android SDK. Running this accepts Google's Android SDK License
# Agreement: https://developer.android.com/studio/terms
set -eu

SDK="${ANDROID_HOME:?set ANDROID_HOME}"
# From https://developer.android.com/studio#command-line-tools-only
TOOLS=commandlinetools-linux-17093898_latest.zip
TOOLS_SHA1=004febf4fc1c08a429c3a8bb9811ce5b48c69652

tmp=$(mktemp -d)
curl -fsSL -o "$tmp/tools.zip" "https://dl.google.com/android/repository/$TOOLS"
echo "$TOOLS_SHA1  $tmp/tools.zip" | sha1sum -c -
unzip -q "$tmp/tools.zip" -d "$tmp"
mkdir -p "$SDK/cmdline-tools"
mv "$tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
rm -rf "$tmp"

manager="$SDK/cmdline-tools/latest/bin/sdkmanager"
yes | "$manager" --licenses >/dev/null
# Keep in step with compileSdk in android/app/build.gradle.kts.
"$manager" "platform-tools" "platforms;android-37.1" "build-tools;36.0.0" >/dev/null
