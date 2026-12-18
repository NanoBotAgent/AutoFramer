#!/usr/bin/env bash
# Restores gradle/wrapper/gradle-wrapper.jar, which is absent from this GitHub
# mirror because the Contents API push used here can only carry text payloads.
#
# The URL below is the wrapper jar committed in the Gradle project's own
# repository at tag v8.9.0 (same version as gradle-wrapper.properties); it was
# verified byte-identical to the jar generated locally with `gradle wrapper`.
# Alternative: any Gradle >= 8.9 installation — run `gradle wrapper` once in
# this directory to regenerate the jar.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$ROOT/gradle/wrapper/gradle-wrapper.jar"
WANT="498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17"

if [[ -f "$JAR" ]] && echo "$WANT  $JAR" | sha256sum -c --quiet 2>/dev/null; then
  echo "OK (cached): $JAR"
  exit 0
fi

mkdir -p "$ROOT/gradle/wrapper"
echo "Downloading gradle-wrapper.jar (Gradle v8.9.0)"
curl -fL --retry 3 -o "$JAR" \
  "https://raw.githubusercontent.com/gradle/gradle/v8.9.0/gradle/wrapper/gradle-wrapper.jar"

if echo "$WANT  $JAR" | sha256sum -c -; then
  echo "Wrapper jar restored and verified."
else
  echo "WARNING: checksum differs; if ./gradlew still works, continue. Otherwise run 'gradle wrapper'."
fi
