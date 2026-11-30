#!/usr/bin/env bash
# Targeted, Java-only tests for the 0.1.7 candidate; no world or legacy test suite.
set -euo pipefail
cd "$(dirname "$0")/.."
classes="$(mktemp -d)"
trap 'rm -rf -- "$classes"' EXIT
if [[ -n "${ECJ_JAR:-}" ]]; then
  compiler=(java -jar "$ECJ_JAR" -17 -encoding UTF-8)
else
  compiler=(javac --release 17 -encoding UTF-8)
fi
base=src/main/java/dev/societybots
tests=src/test/java/dev/societybots
"${compiler[@]}" -d "$classes" \
  "$base/core/SpawnOffsets.java" "$tests/core/SpawnOffsetsTest.java" \
  "$base/client/UiMetrics.java" "$tests/client/UiMetricsSmoke.java"
java -cp "$classes" dev.societybots.core.SpawnOffsetsTest
java -cp "$classes" dev.societybots.client.UiMetricsSmoke
if [[ -n "${JUNIT_CONSOLE_JAR:-}" ]]; then
  "${compiler[@]}" -cp "$JUNIT_CONSOLE_JAR" -d "$classes" \
    "$base/core/IndependentAutonomyPolicy.java" "$tests/core/IndependentAutonomyPolicyTest.java"
  java -jar "$JUNIT_CONSOLE_JAR" execute --class-path "$classes" \
    --select-class dev.societybots.core.IndependentAutonomyPolicyTest --disable-ansi-colors --details=summary
else
  echo 'Set JUNIT_CONSOLE_JAR to also run the five autonomy policy assertions.'
fi
