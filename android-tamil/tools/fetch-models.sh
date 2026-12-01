#!/usr/bin/env bash
# Downloads what goes inside the APK: the sherpa-onnx Android library and the
# espeak-ng data the Piper voice needs (Tamil only, ~2 MB).
# The big models (~200 MB) are downloaded by the app itself on first launch
# (see ModelDownloader.kt), which keeps the APK small. Needs: curl, python3.
set -euo pipefail
cd "$(dirname "$0")/.."
A=app/src/main/assets
mkdir -p app/libs "$A/tts"

AAR=app/libs/sherpa-onnx-1.12.21.aar
[ -s "$AAR" ] || curl -fL --retry 4 -o "$AAR" \
  https://huggingface.co/csukuangfj/sherpa-onnx-libs/resolve/main/android/aar/sherpa-onnx-1.12.21.aar

if [ ! -d "$A/tts/espeak-ng-data" ]; then
  T=$(mktemp -d)
  python3 -m venv "$T/venv" && "$T/venv/bin/pip" -q install huggingface_hub
  "$T/venv/bin/python" -I -c "from huggingface_hub import snapshot_download as s; s('csukuangfj/vits-piper-en_US-amy-low', allow_patterns=['espeak-ng-data/*'], local_dir='$T/esp')"
  cp -r "$T/esp/espeak-ng-data" "$A/tts/"
  find "$A/tts/espeak-ng-data" -maxdepth 1 -name '*_dict' ! -name ta_dict -delete
  rm -rf "$T"
fi
echo "Ready: $AAR and $A/tts/espeak-ng-data"
