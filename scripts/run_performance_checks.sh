#!/usr/bin/env bash
# Run only on an isolated CI emulator, never on a user's physical device.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
chmod +x ./gradlew
adb shell getprop > performance-device.log
# The source archive has no app-specific frozen profile. Generate a fresh one
# before building the custom benchmark variant, which does not inherit the
# release source set. Keep the generated files local to the CI checkout.
./gradlew --no-daemon :app:generateReleaseBaselineProfile \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  2>&1 | tee performance-profile.log
profile=app/src/release/generated/baselineProfiles/baseline-prof.txt
test -s "$profile"
mkdir -p app/src/benchmark/baselineProfiles
cp "$profile" app/src/benchmark/baselineProfiles/ci-baseline-prof.txt
# Only the emulator warning is suppressed; no dry-run or skip-on-emulator.
# Build/install after profile generation so both modes use the same APK.
./gradlew --no-daemon :benchmark:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
  2>&1 | tee performance-benchmark.log
