#!/usr/bin/env bash
# Disposable emulator only. Run the exact signed APK pair without a Gradle build.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
kind=${1:?quality or benchmark}; payload=${2:?verified APK directory}; filter=${3:-}
serial=${ANDROID_SERIAL:?CI emulator serial required}
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
adb_cmd() { timeout 120s adb -s "$serial" "$@"; }
[[ "$(adb_cmd shell getprop ro.kernel.qemu | tr -d '\r')" == 1 || "$(adb_cmd shell getprop ro.boot.qemu | tr -d '\r')" == 1 ]]
[[ "$(timeout 15s adb devices | awk 'NR > 1 && NF >= 2 {n++} END {print n+0}')" == 1 ]]
case "$kind" in
  quality) target=com.meteocompare.app.debug; test_package=com.meteocompare.app.debug.test; runner=com.meteocompare.app.HiltTestRunner; module=app; limit=40m ;;
  benchmark) target=com.meteocompare.app; test_package=com.meteocompare.benchmark; runner=androidx.test.runner.AndroidJUnitRunner; module=benchmark; limit=23m ;;
  *) exit 2 ;;
esac
# The test APK is self-instrumenting for benchmarks, Hilt instrumentation targets the debug app.
python3 scripts/ci_artifacts.py verify "$kind-apks" "$payload"
results="$module/build/outputs/androidTest-results/connected"
outputs="$module/build/outputs/connected_android_test_additional_output"
mkdir -p "$results" "$outputs"
adb_cmd shell getprop > "$results/device.log"
if [[ "$kind" == benchmark ]]; then cp "$results/device.log" performance-device.log; fi
for package in "$target" "$test_package"; do
  installed="$(adb_cmd shell pm list packages "$package" | tr -d '\r')"
  if grep -Fxq "package:$package" <<< "$installed"; then adb_cmd uninstall "$package"; fi
  ! grep -Fxq "package:$package" <<< "$(adb_cmd shell pm list packages "$package" | tr -d '\r')" || exit 1
done
echo "Benchmark isolation verified: clean installation required for $target" | tee "$results/isolation.log"
if [[ "$kind" == benchmark ]]; then cp "$results/isolation.log" performance-isolation.log; fi
adb_cmd install -t "$payload/app.apk"
adb_cmd install -t "$payload/test.apk"
component="$test_package/$runner"
# Check the actual installed instrumentation identity rather than trusting an APK filename.
expected_target="$target"; [[ "$kind" != benchmark ]] || expected_target="$test_package"
adb_cmd shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$component (target=$expected_target)"
args=()
if [[ "$kind" == benchmark ]]; then
  [[ -n "$filter" ]]
  # API 35 disposable AVDs run as user 0. Keep AndroidX's default external media
  # directory: overriding it with the /sdcard alias makes FileMover attempt to
  # move a trace onto itself (the same file under /storage/emulated/0).
  remote="/storage/emulated/0/Android/media/$test_package"
  args=(-e androidx.benchmark.suppressErrors EMULATOR -e androidx.benchmark.output.enable true -e class "$filter")
fi
rc=0
timeout --signal=TERM --kill-after=15s "$limit" adb -s "$serial" shell am instrument -w -r "${args[@]}" "$component" 2>&1 | tee "$results/instrumentation.log" || rc=$?
python3 scripts/instrumentation_report.py "$results/instrumentation.log" "$results/TEST-instrumentation.xml" || rc=1
if [[ "$kind" == benchmark ]]; then
  # AndroidX produces native JSON and traces; never synthesize benchmark metrics.
  adb_cmd pull "$remote/." "$outputs/" || rc=1
fi
exit "$rc"
