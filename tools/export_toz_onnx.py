#!/usr/bin/env python3
"""Export Töz-Çevir-1 to separate ONNX encoder/decoder graphs.

The upstream project currently publishes a PyTorch checkpoint, not ready-made
Android ONNX graphs. This exporter creates the graphs consumed by the app's
ONNX Runtime adapter. Run on a desktop/CI machine, never on the phone.
"""
from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

import torch
import torch.nn.functional as F


class EncoderGraph(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, input_ids, attention_mask):
        return self.model.kodla(input_ids, attention_mask.to(torch.bool))


class DecoderGraph(torch.nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, decoder_input_ids, encoder_hidden_states, encoder_attention_mask):
        hidden = self.model.coz(
            decoder_input_ids,
            encoder_hidden_states,
            encoder_attention_mask.to(torch.bool),
        )
        return F.linear(hidden, self.model.emb.weight)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", default="dist/toz-cevir-1-onnx")
    parser.add_argument("--opset", type=int, default=17)
    args = parser.parse_args()

    import tozcevir

    out = Path(args.output).resolve()
    out.mkdir(parents=True, exist_ok=True)
    translator = tozcevir.load(device="cpu", revision="v1.0.0")
    model = translator.model.eval()
    sp = translator.sp

    # Export with non-empty, representative sequence lengths. Dynamic axes allow
    # arbitrary sentence and generated-prefix lengths at inference time.
    src = torch.tensor([[translator.etiket["tr"], *sp.encode("Hello there."), 3]], dtype=torch.long)
    # Keep the ONNX mask inputs INT64 to match the Android runtime tensors;
    # the wrappers convert them to bool before calling the model.
    src_mask = torch.ones_like(src, dtype=torch.long)
    memory = model.kodla(src, src_mask.to(torch.bool))
    decoder_ids = torch.tensor([[2, 100, 101]], dtype=torch.long)

    encoder_path = out / "encoder.onnx"
    decoder_path = out / "decoder.onnx"

    torch.onnx.export(
        EncoderGraph(model),
        (src, src_mask),
        str(encoder_path),
        input_names=["input_ids", "attention_mask"],
        output_names=["encoder_hidden_states"],
        dynamic_axes={
            "input_ids": {0: "batch", 1: "source_length"},
            "attention_mask": {0: "batch", 1: "source_length"},
            "encoder_hidden_states": {0: "batch", 1: "source_length"},
        },
        opset_version=args.opset,
        do_constant_folding=True,
        dynamo=False,
    )
    torch.onnx.export(
        DecoderGraph(model),
        (decoder_ids, memory, src_mask),
        str(decoder_path),
        input_names=["decoder_input_ids", "encoder_hidden_states", "encoder_attention_mask"],
        output_names=["logits"],
        dynamic_axes={
            "decoder_input_ids": {0: "batch", 1: "target_length"},
            "encoder_hidden_states": {0: "batch", 1: "source_length"},
            "encoder_attention_mask": {0: "batch", 1: "source_length"},
            "logits": {0: "batch", 1: "target_length"},
        },
        opset_version=args.opset,
        do_constant_folding=True,
        dynamo=False,
    )

    # Download the tokenizer from the exact same immutable model revision.
    from huggingface_hub import hf_hub_download
    tokenizer_path = Path(hf_hub_download("TozAI/Toz-Cevir-1", "tokenizer.model", revision="v1.0.0"))
    shutil.copy2(tokenizer_path, out / "tokenizer.model")

    # Also create dynamic-int8 graphs for CPU-first Android inference. Keep FP32
    # graphs in the package as a fallback if a device/runtime rejects quantized ops.
    from onnxruntime.quantization import QuantType, quantize_dynamic
    encoder_int8 = out / "encoder.int8.onnx"
    decoder_int8 = out / "decoder.int8.onnx"
    quantize_dynamic(str(encoder_path), str(encoder_int8), weight_type=QuantType.QInt8)
    quantize_dynamic(str(decoder_path), str(decoder_int8), weight_type=QuantType.QInt8)

    config = {
        "model": "TozAI/Toz-Cevir-1",
        "revision": "v1.0.0",
        "source_language": "en",
        "target_language": "tr",
        "target_tag_id": int(translator.etiket["tr"]),
        "reverse_target_tag_id": int(translator.etiket["en"]),
        "pad_token_id": 0,
        "unk_token_id": 1,
        "decoder_start_token_id": 2,
        "eos_token_id": 3,
        "vocab_size": 32000,
        "max_source_tokens": 254,
        "encoder_file": "encoder.int8.onnx",
        "decoder_file": "decoder.int8.onnx",
        "encoder_fallback_file": "encoder.onnx",
        "decoder_fallback_file": "decoder.onnx",
        "tokenizer_file": "tokenizer.model",
    }
    (out / "config.json").write_text(json.dumps(config, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Exported ONNX graphs to {out}")


if __name__ == "__main__":
    main()
