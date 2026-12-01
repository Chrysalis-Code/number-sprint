#!/usr/bin/env bash
# Downloads sherpa-onnx (Android) and the Tamil models into the app, and
# converts the Piper Tamil voice for sherpa-onnx. Needs: curl, python3.
set -euo pipefail
cd "$(dirname "$0")/.."
A=app/src/main/assets
HF=https://huggingface.co
mkdir -p app/libs "$A/asr" "$A/tts"

get() { [ -s "$2" ] || { echo "↓ $2"; curl -fL --retry 4 -o "$2.part" "$1" && mv "$2.part" "$2"; }; }

# sherpa-onnx Android library (Kotlin API + native libs)
get $HF/csukuangfj/sherpa-onnx-libs/resolve/main/android/aar/sherpa-onnx-1.12.21.aar app/libs/sherpa-onnx-1.12.21.aar

# Listen: AI4Bharat IndicConformer Tamil, NeMo CTC int8 (MIT)
get $HF/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/model.int8.onnx "$A/asr/model.int8.onnx"
get $HF/csndhanasekar/sherpa-onnx-indicconformer-ta-int8/resolve/main/tokens.txt     "$A/asr/tokens.txt"

# Speak: Piper ta_IN HemaLatha (medium)
T=$(mktemp -d)
if [ ! -s "$A/tts/ta_IN-HemaLatha-medium.onnx" ]; then
  get $HF/Jeyaram-K/piper-tamil-voices/resolve/main/ta_IN-HemaLatha-medium/ta_IN-HemaLatha-medium.onnx      "$T/voice.onnx"
  get $HF/Jeyaram-K/piper-tamil-voices/resolve/main/ta_IN-HemaLatha-medium/ta_IN-HemaLatha-medium.onnx.json "$T/voice.onnx.json"
  python3 -m venv "$T/venv" && "$T/venv/bin/pip" -q install onnx huggingface_hub
  "$T/venv/bin/python" -I tools/convert_piper.py "$T/voice.onnx" "$T/voice.onnx.json" "$A/tts"
fi

# espeak-ng data (letters -> sounds for the Piper voice); keep only the Tamil dictionary
if [ ! -d "$A/tts/espeak-ng-data" ]; then
  [ -x "$T/venv/bin/python" ] || { python3 -m venv "$T/venv" && "$T/venv/bin/pip" -q install huggingface_hub; }
  "$T/venv/bin/python" -I -c "from huggingface_hub import snapshot_download as s; s('csukuangfj/vits-piper-en_US-amy-low', allow_patterns=['espeak-ng-data/*'], local_dir='$T/esp')"
  cp -r "$T/esp/espeak-ng-data" "$A/tts/"
  find "$A/tts/espeak-ng-data" -maxdepth 1 -name '*_dict' ! -name ta_dict -delete
fi
rm -rf "$T"
echo "Models ready in $A"
