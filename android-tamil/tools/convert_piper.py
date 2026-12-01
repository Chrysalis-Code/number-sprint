# Adds the metadata sherpa-onnx needs to a Piper voice and writes tokens.txt.
# Usage: convert_piper.py voice.onnx voice.onnx.json OUT_DIR
import json, sys, onnx
src, cfgp, out = sys.argv[1:4]
cfg = json.load(open(cfgp, encoding='utf-8'))
with open(out + '/tokens.txt', 'w', encoding='utf-8') as f:
    for s, i in cfg['phoneme_id_map'].items():
        if s == '\n': continue
        f.write(f"{s} {i[0] if isinstance(i, list) else i}\n")
m = onnx.load(src)
del m.metadata_props[:]
for k, v in dict(model_type='vits', comment='piper', language='Tamil', voice=cfg['espeak']['voice'],
                 version=1, has_espeak=1, has_g2pw=0, n_speakers=cfg['num_speakers'],
                 sample_rate=cfg['audio']['sample_rate']).items():
    p = m.metadata_props.add(); p.key = k; p.value = str(v)
onnx.save(m, out + '/ta_IN-HemaLatha-medium.onnx')
