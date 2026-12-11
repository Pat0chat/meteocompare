#!/usr/bin/env bash
# A single attempt, inside a fresh disposable emulator. No retries in this script.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
group="${1:?group required}"
number="${2:?attempt required}"
[[ "$number" == 1 || "$number" == 2 ]]
if [[ "$group" != profile ]]; then
  filter="$(python3 scripts/performance_shards.py filter "$group")"
fi
out="performance-ci/$group/attempt-$number"
mkdir -p "$out"
touch "$out/entered"
# All commands that can block on a broken transport have finite timeouts.
# No adb shell polling during the actual measurement window.
serial="${ANDROID_SERIAL:?CI emulator serial required}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
if [[ "$group" == profile ]]; then
  module=baselineprofile
else
  module=benchmark
  if [[ "${MC_PERF_PREBUILT_REQUIRED:-0}" == 1 ]]; then test -f benchmark-apks/manifest.json; fi
  if [[ -f benchmark-apks/manifest.json ]]; then
    python3 scripts/ci_artifacts.py verify benchmark-apks benchmark-apks
    sha256sum benchmark-apks/baseline-prof.txt | cut -d' ' -f1 > "$out/profile-sha256"
    cp benchmark-apks/manifest.json "$out/apk-manifest.json"
  else
    sha256sum app/src/benchmark/baselineProfiles/ci-baseline-prof.txt | cut -d' ' -f1 > "$out/profile-sha256"
  fi
fi
monitor_pid=''
crash_pid=''
host_sample() {
  date -u +%FT%TZ
  free -m
  df -h "$PWD" /tmp
  ps -eo pid,ppid,comm,rss,%cpu --sort=-rss | head -n 16 || true
  cat /proc/pressure/memory /proc/pressure/io 2>/dev/null || true
}
health() {
  timeout 15s adb devices -l
  local state boot
  state="$(timeout 15s adb -s "$serial" get-state)" || return 1
  [[ "$state" == device ]] || return 1
  boot="$(timeout 15s adb -s "$serial" shell getprop sys.boot_completed | tr -d '\r')" || return 1
  [[ "$boot" == 1 ]] || return 1
}
finish() {
  local rc=$?
  trap - EXIT
  set +e
  if [[ -n "$monitor_pid" ]]; then kill "$monitor_pid" 2>/dev/null; wait "$monitor_pid" 2>/dev/null; fi
  if [[ -n "$crash_pid" ]]; then kill "$crash_pid" 2>/dev/null; wait "$crash_pid" 2>/dev/null; fi
  if ! health > "$out/adb-after.log" 2>&1; then
    echo 1 > "$out/device-lost"
    # A missing transport is not success even if Gradle returned zero.
    if [[ "$rc" == 0 ]]; then rc=1; fi
  fi
  timeout 15s adb -s "$serial" logcat -d -b crash >> "$out/crash.log" 2>&1
  timeout 15s adb -s "$serial" logcat -d -b system -t 1000 > "$out/system-logcat.log" 2>&1
  timeout 15s adb -s "$serial" shell cat /proc/meminfo > "$out/android-memory-after.log" 2>&1
  host_sample > "$out/host-after.log" 2>&1
  timeout 15s sudo -n dmesg -T > "$out/kernel.log" 2>&1
  # Copy results before the action tears down the device, including partial outputs.
  for pair in 'androidTest-results/connected:results' 'connected_android_test_additional_output:outputs'; do
    src="$module/build/outputs/${pair%%:*}"
    if [[ -d "$src" ]]; then mkdir -p "$out/${pair#*:}"; cp -a "$src/." "$out/${pair#*:}/" || rc=1; fi
  done
  if [[ -d "$module/build/reports" ]]; then cp -a "$module/build/reports" "$out/reports" || rc=1; fi
  for log in performance-{device,isolation,profile,benchmark,signatures}.log; do
    if [[ -f "$log" ]]; then cp "$log" "$out/" || rc=1; fi
  done
  if [[ "$group" == profile && -d app/src/release/generated/baselineProfiles ]]; then
    cp -a app/src/release/generated/baselineProfiles "$out/profile" || rc=1
  fi
  echo "$rc" > "$out/completed"
  exit "$rc"
}
# Only remove files produced by this attempt. Earlier attempts live in their own directory.
rm -rf "$module/build/outputs/androidTest-results/connected" "$module/build/outputs/connected_android_test_additional_output" "$module/build/reports/androidTests/connected"
rm -f performance-{device,isolation,profile,benchmark}.log
if [[ "$group" == profile ]]; then
  rm -f app/src/release/generated/baselineProfiles/{baseline-prof,startup-prof}.txt app/src/benchmark/baselineProfiles/ci-baseline-prof.txt
fi
trap finish EXIT
{ echo "Commit: ${GITHUB_SHA:-unknown}"; echo "Runner image: ${ImageOS:-unknown} ${ImageVersion:-unknown}"; java -version; lscpu; } > "$out/environment.log" 2>&1
{ uname -a; timeout 15s emulator -version; adb version; } > "$out/tools.log" 2>&1 || true
host_sample > "$out/host-before.log" 2>&1
if ! health > "$out/adb-before.log" 2>&1; then
  echo 1 > "$out/device-lost"
  exit 1
fi
# Protect both profile and macro paths against accidental multi-device execution.
[[ "$(timeout 15s adb devices | awk 'NR > 1 && NF >= 2 {n++} END {print n+0}')" == 1 ]]
timeout 15s adb -s "$serial" shell cat /proc/meminfo > "$out/android-memory-before.log" 2>&1 || true
# Sample host only (lightweight); stream the dedicated crash buffer to keep crash evidence if ADB dies.
(while :; do host_sample; sleep 30; done) >> "$out/host-samples.log" 2>&1 & monitor_pid=$!
adb -s "$serial" logcat -b crash -v threadtime > "$out/crash.log" 2>&1 & crash_pid=$!
export MC_PERF_CI=1
export MC_PERF_GRADLE_LIMITS="--max-workers=2 -Dorg.gradle.parallel=false"
if [[ "$group" == profile ]]; then
  timeout --signal=TERM --kill-after=30s 30m bash scripts/run_performance_checks.sh profile 2>&1 | tee "$out/run.log"
elif [[ -f benchmark-apks/manifest.json ]]; then
  timeout --signal=TERM --kill-after=30s 25m bash scripts/run_prebuilt_android_tests.sh benchmark benchmark-apks "$filter" 2>&1 | tee "$out/run.log"
else
  timeout --signal=TERM --kill-after=30s 25m bash scripts/run_performance_checks.sh macro "-Pandroid.testInstrumentationRunnerArguments.class=$filter" 2>&1 | tee "$out/run.log"
fi
