"""Specialize the bundled greedy decoder without changing quantization ranges."""
from pathlib import Path
from hashlib import sha256
from statistics import median
from time import perf_counter
import numpy as np
import onnx
from onnx import helper, TensorProto
import onnxruntime as ort

root = Path(__file__).resolve().parents[1] / "app/src/main"
decoder = root / "assets/toz-cevir-1-android-onnx/decoder.int8.onnx"
activity = root / "java/com/ceviri/oyun/MainActivity.kt"
original = "ea453a0c5778ba5a28a06223a456583ace1c6c2240c1fbd904ba16e9c1f49b48"
source = activity.read_text()
if sha256(decoder.read_bytes()).hexdigest() != original or source.count(original) != 1:
    raise ValueError("Unexpected decoder revision. Review the projection before optimizing.")

model = onnx.load(decoder)
graph = model.graph
projection, = [n for n in graph.node if n.name == "/MatMul_quant"]
if projection.op_type != "MatMulInteger" or graph.output[0].name != "logits":
    raise ValueError("Unexpected projection")
# Gather AFTER DynamicQuantizeLinear. Earlier slicing would change its min/max.
index = list(graph.node).index(projection)
gather = helper.make_node("Gather", [projection.input[0], "rgt_last"], ["rgt_hidden"], axis=1)
projection.input[0] = "rgt_hidden"
graph.initializer.append(helper.make_tensor("rgt_last", TensorProto.INT64, [1], [-1]))
graph.node.insert(index, gather)
graph.node.append(helper.make_node("ArgMax", ["logits"], ["rgt_next_id"], axis=2, keepdims=0))
graph.output[0].CopyFrom(helper.make_tensor_value_info("rgt_next_id", TensorProto.INT64, ["batch", 1]))
onnx.checker.check_model(model)
optimized = model.SerializeToString()

# Test both models with identical inputs before packaging. Include output transfer.
options = ort.SessionOptions()
options.intra_op_num_threads = 2
def session(data):
    return ort.InferenceSession(data, sess_options=options, providers=["CPUExecutionProvider"])

baseline, fast = session(str(decoder)), session(optimized)
rng = np.random.default_rng(42)
for length in (1, 8, 24, 64, 128):
    feed = dict(decoder_input_ids=rng.integers(2, 32000, (1, length), dtype=np.int64),
                encoder_hidden_states=rng.standard_normal((1, 20, 512), dtype=np.float32),
                encoder_attention_mask=np.ones((1, 20), dtype=np.int64))
    timings = [[], []]
    for trial in range(7):
        outputs = {}
        for i in ([0, 1] if trial % 2 else [1, 0]):
            begin = perf_counter()
            value = (baseline, fast)[i].run(None, feed)[0]
            outputs[i] = int(value[0, 0]) if i else int(value[0, -1].argmax())
            timings[i].append((perf_counter() - begin) * 1000)
        if outputs[0] != outputs[1]:
            raise ValueError(f"Different token for {length}: {outputs}")
    old, new = (median(t[1:]) for t in timings)
    print(f"DecoderBench length={length} original={old:.2f}ms optimized={new:.2f}ms ratio={old/new:.2f}")

decoder.write_bytes(optimized)
activity.write_text(source.replace(original, sha256(optimized).hexdigest()))
