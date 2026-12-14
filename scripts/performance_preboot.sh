#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
source scripts/performance_diagnostics.sh
out="performance-ci/${1:?group}/attempt-${2:?attempt}"
mkdir -p "$out"
{
  date -u +%FT%TZ
  free -m
  df -h "$PWD" /tmp
  uname -a
  lscpu
  ls -l /dev/kvm
  mc_perf_emulator_version
  adb version
  find "${ANDROID_AVD_HOME:-$HOME/.android/avd}" -maxdepth 2 -name config.ini -path "*mc-$1-$2.avd/*" -exec cat {} \;
} > "$out/preboot.log" 2>&1 || true
