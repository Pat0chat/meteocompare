#!/usr/bin/env bash
# Independent diagnostic, not a release-performance proof. One fresh AVD per mode.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
source scripts/performance_diagnostics.sh
group="${1:?home group required}"
mode="${2:?mode required}"
case "$group" in home25) screen=home_mixed25;; home50) screen=home_mixed50;; *) exit 2;; esac
case "$mode" in idle|install|detail|launch|static|scroll|macro|reference|compact|no_indicator|no_arc|fixed_width|legacy_arc) ;; *) exit 2;; esac
out="home-diagnostic/$group-$mode"
mkdir -p "$out"
serial="${ANDROID_SERIAL:?CI emulator serial required}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
adb_cmd() { timeout 45s adb -s "$serial" "$@"; }
monitor_pid=''; warning_pid=''; crash_pid=''
finish() {
  local rc=$?
  trap - EXIT
  set +e
  for pid in "$monitor_pid" "$warning_pid" "$crash_pid"; do
    if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null; wait "$pid" 2>/dev/null; fi
  done
  if ! { [[ "$(adb_cmd get-state)" == device ]] && [[ "$(adb_cmd shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]; } > "$out/adb-after.log" 2>&1; then
    touch "$out/device-lost"
    rc=1
  fi
  adb_cmd logcat -d -b crash >> "$out/crash.log" 2>&1
  mc_perf_host_sample > "$out/host-after.log" 2>&1
  mc_perf_crash_inventory > "$out/emulator-crash-inventory.log" 2>&1
  timeout 15s sudo -n dmesg -T > "$out/kernel.log" 2>&1
  printf '%s\n' "$rc" > "$out/exit-code"
  exit "$rc"
}
trap finish EXIT
{ date -u +%FT%TZ; echo "Commit: ${GITHUB_SHA:-unknown}"; uname -a; mc_perf_emulator_version; adb version; } > "$out/environment.log" 2>&1 || true
mc_perf_host_sample > "$out/host-before.log" 2>&1
[[ "$(adb_cmd shell getprop ro.kernel.qemu | tr -d '\r')" == 1 || "$(adb_cmd shell getprop ro.boot.qemu | tr -d '\r')" == 1 ]]
[[ "$(timeout 15s adb devices | awk 'NR > 1 && NF >= 2 {n++} END {print n+0}')" == 1 ]]
[[ "$(adb_cmd shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
# Stream logs before the first installation/launch; sample only the host during measurements.
(while :; do mc_perf_host_sample; sleep 10; done) >> "$out/host-samples.log" 2>&1 & monitor_pid=$!
adb -s "$serial" logcat -b main -b system -v threadtime '*:W' > "$out/android-warnings.log" 2>&1 & warning_pid=$!
adb -s "$serial" logcat -b crash -v threadtime > "$out/crash.log" 2>&1 & crash_pid=$!
(cd home-diagnostic-apks && sha256sum -c SHA256SUMS) | tee "$out/apk-checks.log"
cp home-diagnostic-apks/{provenance.txt,SHA256SUMS} "$out/"
adb_cmd shell getprop > "$out/device.log"
# Verify a fresh AVD even for the no-install idle control.
for package in com.meteocompare.app com.meteocompare.benchmark; do
  installed="$(adb_cmd shell pm list packages "$package" | tr -d '\r')"
  if grep -Fxq "package:$package" <<< "$installed"; then
    echo "Expected a clean AVD, found $package" >&2; exit 1
  fi
done
if [[ "$mode" != idle ]]; then
  adb_cmd install -t home-diagnostic-apks/app.apk
  adb_cmd install -t home-diagnostic-apks/test.apk
fi
if [[ "$mode" != macro ]]; then
  diagnostic_mode="$mode"
  variant_args=()
  case "$mode" in
    detail) screen=detail; diagnostic_mode=launch ;;
    reference|compact|no_indicator|no_arc|fixed_width|legacy_arc)
      diagnostic_mode=launch
      variant_args=(--variant "$mode")
      ;;
  esac
  timeout --signal=TERM --kill-after=15s 20m python3 -u scripts/diagnostic_home.py \
    --serial "$serial" --screen "$screen" --mode "$diagnostic_mode" --iterations 8 --output "$out/ui" "${variant_args[@]}" 2>&1 | tee "$out/run.log"
else
  mkdir -p "$out/results" "$out/outputs"
  filter="$(python3 scripts/performance_shards.py filter "$group")"
  component=com.meteocompare.benchmark/androidx.test.runner.AndroidJUnitRunner
  adb_cmd shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$component (target=com.meteocompare.benchmark)"
  rc=0
  timeout --signal=TERM --kill-after=15s 23m adb -s "$serial" shell am instrument -w -r \
    -e androidx.benchmark.suppressErrors EMULATOR -e androidx.benchmark.output.enable true \
    -e class "$filter" "$component" 2>&1 | tee "$out/results/instrumentation.log" || rc=$?
  python3 scripts/instrumentation_report.py "$out/results/instrumentation.log" "$out/results/TEST-instrumentation.xml" || rc=1
  adb_cmd pull /storage/emulated/0/Android/media/com.meteocompare.benchmark/. "$out/outputs/" || rc=1
  # Reuse the official strict JUnit, metric and eight nonempty Perfetto-trace checks.
  python3 - "$group" "$out" <<'PY' || rc=1
import sys
from pathlib import Path
from scripts.performance_shards import verify
errors = verify(sys.argv[1], Path(sys.argv[2]))
for error in errors:
    print(error, file=sys.stderr)
raise SystemExit(bool(errors))
PY
  exit "$rc"
fi
