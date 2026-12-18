#!/usr/bin/env bash
# Fetches the two bundled TensorFlow-Lite models into app/src/main/assets/.
#
# Why this script exists: this GitHub mirror was produced through the GitHub
# Contents API, which can only commit text payloads; binary blobs were
# excluded. The verified copies shipped in AutoFramer-src.zip already contain
# both files. On a fresh clone, run this script once before building.
#
# Both URLs and SHA-256 digests below were verified byte-for-byte against the
# artifacts used for the committed build.
set -euo pipefail

ASSETS="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/assets"
mkdir -p "$ASSETS"

fetch() {
  local url="$1" out="$2" want="$3"
  if [[ -f "$out" ]] && echo "$want  $out" | sha256sum -c --quiet 2>/dev/null; then
    echo "OK (cached): $out"
    return
  fi
  echo "Downloading $url"
  curl -fL --retry 3 -o "$out" "$url"
  echo "$want  $out" | sha256sum -c -
}

fetch \
  "https://storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/float32/1/efficientdet_lite0.tflite" \
  "$ASSETS/efficientdet_lite0.tflite" \
  "40338edf5ec70d43e318b0a716a84d4564cd1802759a7a07170c7e43796dbf58"

fetch \
  "https://storage.googleapis.com/mediapipe-models/face_detector/blaze_face_short_range/float16/1/blaze_face_short_range.tflite" \
  "$ASSETS/face_detection_short_range.tflite" \
  "b4578f35940bf5a1a655214a1cce5cab13eba73c1297cd78e1a04c2380b0152f"

echo "Models ready in $ASSETS"
