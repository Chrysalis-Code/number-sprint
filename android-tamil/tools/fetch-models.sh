#!/usr/bin/env bash
# Downloads the sherpa-onnx Android library (Kotlin API + native libs) into app/libs.
# The Tamil listening model (137 MB) is downloaded by the app itself on first
# launch (see ModelDownloader.kt), which keeps the APK small.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/libs
AAR=app/libs/sherpa-onnx-1.12.21.aar
[ -s "$AAR" ] || curl -fL --retry 4 -o "$AAR" \
  https://huggingface.co/csukuangfj/sherpa-onnx-libs/resolve/main/android/aar/sherpa-onnx-1.12.21.aar
echo "Ready: $AAR"
