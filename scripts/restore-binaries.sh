#!/usr/bin/env bash
# Verifies the three binary assets of this repository and restores any that are
# missing, straight from their upstream sources:
#
#   gradle/wrapper/gradle-wrapper.jar                     (Gradle v8.9.0 wrapper jar)
#   app/src/main/assets/efficientdet_lite0.tflite         (MediaPipe, Apache-2.0)
#   app/src/main/assets/face_detection_short_range.tflite (MediaPipe, Apache-2.0)
#
# Every file is checked against a SHA-256 digest that was verified byte-for-byte
# against the artifacts used for the committed build. A download whose digest
# does not match aborts with a non-zero exit, so a corrupted restore can never
# pass silently.
#
# Idempotent: present-and-correct files are left untouched (no re-download).
# Used by .github/workflows/ci.yml and .github/workflows/restore-binaries.yml.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

restore() {
  local url="$1" out="$2" want="$3" desc="$4"
  if [[ -f "$out" ]] && echo "$want  $out" | sha256sum -c --quiet 2>/dev/null; then
    echo "OK (present): $desc"
    return 0
  fi
  echo "MISSING: $desc -> downloading from upstream"
  mkdir -p "$(dirname "$out")"
  curl -fL --retry 3 --silent --show-error --output "$out" "$url"
  echo "$want  $out" | sha256sum -c -   # aborts on digest mismatch
}

restore \
  "https://raw.githubusercontent.com/gradle/gradle/v8.9.0/gradle/wrapper/gradle-wrapper.jar" \
  "$ROOT/gradle/wrapper/gradle-wrapper.jar" \
  "498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17" \
  "gradle/wrapper/gradle-wrapper.jar (Gradle v8.9.0)"

restore \
  "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/float32/1/efficientdet_lite0.tflite" \
  "$ROOT/app/src/main/assets/efficientdet_lite0.tflite" \
  "40338edf5ec70d43e318b0a716a84d4564cd1802759a7a07170c7e43796dbf58" \
  "app/src/main/assets/efficientdet_lite0.tflite (EfficientDet-Lite0 float32)"

restore \
  "https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/1/blaze_face_short_range.tflite" \
  "$ROOT/app/src/main/assets/face_detection_short_range.tflite" \
  "b4578f35940bf5a1a655214a1cce5cab13eba73c1297cd78e1a04c2380b0152f" \
  "app/src/main/assets/face_detection_short_range.tflite (BlazeFace short-range float16)"

echo "All binary assets present and SHA-256 verified."
