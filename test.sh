#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# Use Gradle's Java 17 compiler, UTF-8 encoding and existing JUnit/ASM classpath.
case "${OSTYPE:-}" in
  msys*|cygwin*) exec ./gradlew.bat --no-daemon coreChecks test ;;
esac
exec ./gradlew --no-daemon coreChecks test
