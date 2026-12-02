#!/usr/bin/env bash
# Prepares the Pocket TTS Tamil files that ship inside the APK (app/src/main/assets/pocket):
#  - mimi_encoder_bos.onnx: the voice encoder with the model's BOS vector put in front of its output
#    (the bundle sets insert_bos_before_voice; sherpa-onnx passes the encoder output straight on)
#  - vocab.json, token_scores.json: the SentencePiece tokenizer in sherpa-onnx's JSON format
#  - geetha.wav: the reference voice
# The other four model files are downloaded by the app on first launch (ModelDownloader.kt).
# Needs: python3.
set -euo pipefail
APP=$(cd "$(dirname "$0")/.." && pwd)
A=$APP/app/src/main/assets/pocket
T=$(mktemp -d)
mkdir -p $A
python3 -m venv $T/venv
$T/venv/bin/pip -q install onnx numpy sentencepiece huggingface_hub
$T/venv/bin/python -I -c "from huggingface_hub import snapshot_download as s; s('prasadvittaldev/pocket-tts-tamil-onnx-int4', allow_patterns=['mimi_encoder_int8.onnx','bos_before_voice.npy','tokenizer.model','sample_geetha.wav'], local_dir='$T/b')"
$T/venv/bin/python -I $APP/tools/add_bos.py $T/b/mimi_encoder_int8.onnx $T/b/bos_before_voice.npy $A/mimi_encoder_bos.onnx
$T/venv/bin/python -I - "$T/b/tokenizer.model" "$A" <<'PY'
import json, sys, sentencepiece as spm
sp = spm.SentencePieceProcessor(model_file=sys.argv[1]); out = sys.argv[2]
json.dump({sp.id_to_piece(i): i for i in range(sp.get_piece_size())}, open(out + "/vocab.json", "w", encoding="utf-8"), ensure_ascii=False)
json.dump({sp.id_to_piece(i): sp.get_score(i) for i in range(sp.get_piece_size())}, open(out + "/token_scores.json", "w", encoding="utf-8"), ensure_ascii=False)
PY
cp $T/b/sample_geetha.wav $A/geetha.wav
rm -rf $T
ls -la $A
