# Make the Tamil Pocket TTS voice encoder output [bos, latents...] instead of [latents...].
# The Tamil bundle sets insert_bos_before_voice=true; sherpa-onnx feeds the encoder output
# straight into lm_main as the voice conditioning, so the BOS vector is added inside the graph.
# Usage: add_bos.py ENCODER_IN BOS_NPY ENCODER_OUT
import sys, numpy as np, onnx
from onnx import helper, numpy_helper

src, bos_path, dst = sys.argv[1:4]
m = onnx.load(src)
g = m.graph
bos = np.load(bos_path).astype(np.float32).reshape(1, 1, -1)
out = g.output[0]
old = out.name
renamed = old + "_no_bos"
for n in g.node:
    for i, o in enumerate(n.output):
        if o == old:
            n.output[i] = renamed
g.initializer.append(numpy_helper.from_array(bos, "bos_before_voice"))
g.node.append(helper.make_node("Concat", ["bos_before_voice", renamed], [old], axis=1, name="insert_bos_before_voice"))
out.type.tensor_type.shape.dim[1].dim_param = "voice_len"  # one longer than before
onnx.checker.check_model(m)
onnx.save(m, dst)
print("ok", bos.shape)
