#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${sdk:?Android SDK location required}"
compile="$(python3 -c 'import tomllib; print(tomllib.load(open("gradle/libs.versions.toml", "rb"))["versions"]["compileSdk"])')"
mode=${1:-build}
[[ "$mode" == build || "$mode" == release || "$mode" == device ]]
packages=()
if [[ "$mode" == build || "$mode" == release ]]; then
  [[ -s "$sdk/platforms/android-$compile/android.jar" ]] || packages+=("platforms;android-$compile")
  [[ -x "$sdk/build-tools/36.0.0/apksigner" ]] || packages+=("build-tools;36.0.0")
fi
[[ -x "$sdk/platform-tools/adb" ]] || packages+=(platform-tools)
if [[ "$mode" == release ]]; then
  [[ -x "$sdk/build-tools/34.0.0/apksigner" ]] || packages+=("build-tools;34.0.0")
fi
if ((${#packages[@]})); then
  manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
  [[ -x "$manager" ]] || manager="$(command -v sdkmanager)"
  "$manager" "${packages[@]}"
else
  echo 'Required Android SDK packages already installed'
fi
