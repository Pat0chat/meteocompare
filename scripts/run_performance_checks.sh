#!/usr/bin/env bash
# Run only on an isolated CI emulator, never on a user's physical device.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
chmod +x ./gradlew
# Bound CI transport calls; the local all-mode remains usable without GNU timeout.
adb() {
  if [[ "${MC_PERF_CI:-0}" == 1 ]]; then timeout 30s adb "$@"
  else command adb "$@"; fi
}

verify_emulator() {
adb shell getprop > performance-device.log
# This script later deletes the profile-generation installation and its data.
# Refuse physical devices before any build/installation or destructive command.
if ! grep -Eq '^\[ro\.(kernel|boot)\.qemu\]: \[1\][[:space:]]*$' performance-device.log; then
  echo "Performance checks require a disposable Android emulator" >&2
  exit 1
fi
}

generate_profile() {
# The source archive has no app-specific frozen profile. Generate a fresh one
# before building the custom benchmark variant, which does not inherit the
# release source set. Keep the generated files local to the CI checkout.
./gradlew --no-daemon :app:generateReleaseBaselineProfile ${MC_PERF_GRADLE_LIMITS:-} \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  2>&1 | tee performance-profile.log
profile=app/src/release/generated/baselineProfiles/baseline-prof.txt
test -s "$profile"
mkdir -p app/src/benchmark/baselineProfiles
cp "$profile" app/src/benchmark/baselineProfiles/ci-baseline-prof.txt
}

assemble() {
# Build after profile generation so both modes use the same APK.
# Gradle's connected task can report success even when installation failed.
# Verify both APK signatures before attempting any instrumentation.
./gradlew --no-daemon :app:assembleBenchmark :benchmark:assembleBenchmark \
  2>&1 | tee performance-assemble.log
sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${sdk_root:?Android SDK location is required}"
apksigner="$sdk_root/build-tools/36.0.0/apksigner"
test -x "$apksigner"
{
  for apk in app/build/outputs/apk/benchmark/app-benchmark.apk \
             benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk; do
    echo "Verifying signature: $apk"
    test -s "$apk"
    "$apksigner" verify --verbose --print-certs "$apk"
  done
} 2>&1 | tee performance-signatures.log
}

isolate() {
# The profile generator uses the same package as the benchmark target and can
# leave a WorkManager database, jobs and alarms behind. A force-stop alone is
# insufficient: WorkManager can reschedule that persisted work on the next
# launch. Remove the profile-generation APK AND its data before the connected
# task installs the benchmark APK. The copied, embedded profile is unaffected.
# This script is intentionally restricted to a disposable CI emulator.
{
  target_package=com.meteocompare.app
  installed_packages="$(adb shell pm list packages "$target_package" | tr -d '\r')"
  if grep -Fxq "package:$target_package" <<< "$installed_packages"; then
    echo "Removing profile-generation installation and its background work: $target_package"
    adb uninstall "$target_package"
  fi
  installed_packages="$(adb shell pm list packages "$target_package" | tr -d '\r')"
  if grep -Fxq "package:$target_package" <<< "$installed_packages"; then
    echo "Benchmark isolation failed: $target_package is still installed" >&2
    exit 1
  fi
  echo "Benchmark isolation verified: clean installation required for $target_package"
} 2>&1 | tee performance-isolation.log
}

macrobenchmark() {
# Only the emulator warning is suppressed; no dry-run or skip-on-emulator.
./gradlew --no-daemon :benchmark:connectedBenchmarkAndroidTest ${MC_PERF_GRADLE_LIMITS:-} \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  "$@" 2>&1 | tee performance-benchmark.log
}

# All remains available for an isolated local emulator. CI invokes the phases separately.
case "${1:-all}" in
  all) verify_emulator; generate_profile; assemble; isolate; macrobenchmark ;;
  profile) verify_emulator; generate_profile ;;
  assemble) assemble ;;
  macro) shift; verify_emulator; isolate; macrobenchmark "$@" ;;
  *) echo "Unknown performance phase" >&2; exit 2 ;;
esac
