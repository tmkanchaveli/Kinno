#!/usr/bin/env bash
#
# Performance gate for the NuvioTV TV app.
#
# The benchmark code lives in the :baselineprofile module (package com.nuvio.tv.baselineprofile):
#   * BaselineProfileGenerator  -> collects the baseline profile
#   * NuvioFrameMetricsBenchmark -> frame timing guard rails (frameDurationCpuMs / frameOverrunMs)
#   * NuvioStartupBenchmark      -> startup guard rail (timeToInitialDisplayMs)
#
# The script is bash and is run either from Git Bash or from a POSIX shell on Windows.
# On Windows the .bat wrapper is used, everywhere else the shell wrapper.
set -uo pipefail

MODULE=":baselineprofile"
GENERATOR_CLASS="com.nuvio.tv.baselineprofile.BaselineProfileGenerator"
BENCHMARK_CLASS="com.nuvio.tv.baselineprofile.NuvioFrameMetricsBenchmark"
STARTUP_CLASS="com.nuvio.tv.baselineprofile.NuvioStartupBenchmark"
# The androidx.baselineprofile plugin adds a "benchmark" flavor dimension to the module, so the
# connected test tasks are <flavor><BuildType>AndroidTest:
#   * benchmarkRelease    -> the app under test is the minified release build (macrobenchmark)
#   * nonMinifiedRelease -> the app under test is the non minified release build (profile collection)
BENCHMARK_TASK="${MODULE}:connectedBenchmarkReleaseAndroidTest"
PROFILE_TEST_TASK="${MODULE}:connectedNonMinifiedReleaseAndroidTest"
PROFILE_COLLECT_TASK="${MODULE}:collectNonMinifiedReleaseBaselineProfile"

# Where the module keeps the additional test output (the json files written by androidx.benchmark).
ADDITIONAL_OUTPUT_DIR="baselineprofile/build/outputs/connected_android_test_additional_output"
# Where the summary of the last run is written. It is a build directory, so it stays out of git.
METRICS_FILE="baselineprofile/build/outputs/perf-metrics.md"

# Home runs should reach their targets unless the caller explicitly opts a journey out.
DEGRADED_ALLOWED="${DEGRADED_ALLOWED:-}"

if [ "${OS:-}" = "Windows_NT" ]; then
  GRADLEW="./gradlew.bat"
else
  GRADLEW="./gradlew"
fi

usage() {
  cat <<USAGE
Usage: $0 <generate-profile|collect-profile|benchmark|metrics|extract-metrics|release-with-profile>

Commands:
  generate-profile      Generate the app baseline profile on the connected device
                        (task :app:generateBaselineProfile, which drives the ${MODULE} module).
                        This rewrites app/src/main/generated/baselineProfiles/*.txt, so restore
                        those files afterwards when the profile is not the change under test.
  collect-profile       Collect the baseline profile with the generator of the ${MODULE} module
                        (tasks ${PROFILE_TEST_TASK} and ${PROFILE_COLLECT_TASK}).
  benchmark             Run qualified Home frame timings and startup on the connected device
                        (task ${BENCHMARK_TASK}).
  metrics               Run the macrobenchmarks and write the summary of the run to
                        ${METRICS_FILE}.
  extract-metrics       Only write the summary of the last run to ${METRICS_FILE}.
  release-with-profile  Build the release APK/AAB with the merged baseline profile artifacts.

Runner arguments (passed through to the instrumentation):
  -Pandroid.testInstrumentationRunnerArguments.degradedAllowed=<journey.key>
                        Opt a journey out of the degraded-journey assertion, e.g. \`home-scroll\`.
                        A journey that could not reach its target (no title to open, no
                        playable surface, an unreachable drawer entry) fails the benchmark by
                        default, because its numbers do not describe the guard rail.
                        The default requires every selected journey to reach its target.

Environment:
  ANDROID_SERIAL        Device to use (defaults to the only connected device).
  CI_USE_DEBUG_SIGNING  Set to true when no release keystore is available, the release build
                        of :app is then signed with the debug key.
  DEGRADED_ALLOWED      Comma separated list of journey keys that may degrade without failing
                        the gate (default: none).
USAGE
}

# A single instrumentation invocation keeps both frame and startup JUnit/metric outputs.
run_benchmark() {
  local IFS=,
  "$GRADLEW" "$BENCHMARK_TASK" --rerun \
    -Pandroid.testInstrumentationRunnerArguments.class="${selectors[*]}" \
    -Pandroid.testInstrumentationRunnerArguments.degradedAllowed="${DEGRADED_ALLOWED}" \
    -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
    "$@"
}

# Collects the baseline profile with the generator of the module.
run_profile_collection() {
  "$GRADLEW" "$PROFILE_TEST_TASK" \
    "$PROFILE_COLLECT_TASK" \
    -Pandroid.testInstrumentationRunnerArguments.class="${GENERATOR_CLASS}" \
    "$@"
}

# The python interpreter used for the extraction and the reporting.
find_python() {
  local candidate
  for candidate in python3 python; do
    if "$candidate" -c 'import sys; sys.exit(sys.version_info.major != 3)' >/dev/null 2>&1; then
      echo "$candidate"
      return
    fi
  done
}

# The runner and reporter use the exact same class and method selection.
selectors=()
for journey in homeScroll homeCards fastScroll; do
  for mode in WithBaselineProfile WithoutCompilation; do
    selectors+=("${BENCHMARK_CLASS}#${journey}${mode}")
  done
done
selectors+=("${STARTUP_CLASS}#startupWithBaselineProfile")

report() {
  local python
  python="$(find_python)"
  if [[ -z "$python" ]]; then
    echo "Python 3 is required to validate benchmark results" >&2
    return 1
  fi
  "$python" "$(dirname "${BASH_SOURCE[0]}")/benchmark_results.py" "$@" \
    --junit-dir "${MODULE#:}/build/outputs/androidTest-results/connected/benchmarkRelease" \
    --metric-dir "$ADDITIONAL_OUTPUT_DIR" --output "$METRICS_FILE" \
    --tests "${selectors[@]}"
}

cmd="${1:-}"
if [ -n "$cmd" ]; then
  shift
fi

case "$cmd" in
  generate-profile)
    # Canonical task of the baseline profile plugin, it drives the :baselineprofile module.
    "$GRADLEW" :app:generateBaselineProfile "$@" || exit $?
    # The task rewrites the generated profile of the app, so the working tree is checked
    # afterwards: a dirty profile directory means the profile of this change leaked into the
    # working tree and has to be reviewed before the change is committed.
    if [ -n "$(git status --porcelain -- app/src/main/generated/baselineProfiles 2>/dev/null)" ]; then
      echo "" >&2
      echo "WARNING: the generated baseline profile of :app is dirty:" >&2
      git status --porcelain -- app/src/main/generated/baselineProfiles >&2
      echo "WARNING: review (and usually restore) app/src/main/generated/baselineProfiles" >&2
      echo "WARNING: before committing, the generated profile must not leak into the change." >&2
      echo "" >&2
    fi
    ;;
  collect-profile)
    # Same generator, run directly from the module and collected by the module task.
    run_profile_collection "$@"
    ;;
  benchmark|metrics)
    if [[ "$cmd" == metrics ]]; then
      rm -f -- "$METRICS_FILE" || exit $?
    fi
    snapshot="$(mktemp)" || exit 1
    trap 'rm -f -- "$snapshot"' EXIT
    report snapshot --snapshot "$snapshot" || exit $?
    run_benchmark "$@" || exit $?
    report "$cmd" --snapshot "$snapshot" || exit $?
    ;;
  extract-metrics)
    report extract-metrics || exit $?
    ;;
  release-with-profile)
    "$GRADLEW" :app:assembleRelease :app:bundleRelease "$@"
    ;;
  *)
    usage
    exit 1
    ;;
esac
