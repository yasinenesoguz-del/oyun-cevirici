"""Export single-sentence GameT Fast graphs and verify predictions against labels."""
import argparse
import hashlib
import json
from pathlib import Path
import re

import numpy as np
import onnxruntime as ort
import torch
from torch import nn
from torch.nn import functional as F

import engine
from adapt import groups
from fast_train import GAME, REAL, tokens


def attention(layer, query, memory, causal=False):
    # Explicit projections keep the sequence axes dynamic on Android ORT.
    heads = layer.num_heads
    width = layer.head_dim
    q, k, v = [
        F.linear(x, w, b).view(1, -1, heads, width).transpose(1, 2)
        for x, w, b in zip((query, memory, memory), layer.in_proj_weight.chunk(3),
                            layer.in_proj_bias.chunk(3))
    ]
    scores = (q @ k.transpose(-2, -1)) * (width ** -0.5)
    if causal:
        scores = scores.masked_fill(torch.ones_like(scores, dtype=torch.bool).triu(1), -torch.inf)
    out = (scores.softmax(-1) @ v).transpose(1, 2).reshape(1, -1, heads * width)
    return layer.out_proj(out)


class Encoder(nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, ids):
        x = self.model.embed(ids)
        encoder = self.model.net.encoder
        for layer in encoder.layers:
            x = layer.norm1(x + attention(layer.self_attn, x, x))
            x = layer.norm2(x + layer.linear2(layer.activation(layer.linear1(x))))
        return encoder.norm(x)


class Decoder(Encoder):
    def forward(self, ids, memory):
        x = self.model.embed(ids)
        decoder = self.model.net.decoder
        for layer in decoder.layers:
            x = layer.norm1(x + attention(layer.self_attn, x, x, causal=True))
            x = layer.norm2(x + attention(layer.multihead_attn, x, memory))
            x = layer.norm3(x + layer.linear2(layer.activation(layer.linear1(x))))
        return self.model.head(decoder.norm(x)[:, -1]).argmax(-1)


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


@torch.no_grad()
def export(checkpoint, folder):
    torch.set_num_threads(1)
    model = engine.load(checkpoint)
    folder.mkdir(exist_ok=True, parents=True)
    src = torch.tensor([[1, 4, 5, 2]])
    enc, dec = Encoder(model).eval(), Decoder(model).eval()
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    sessions = []
    for name, module, args, names, output, axes in [
        ('encoder', enc, (src,), ['input_ids'], 'memory',
         {'input_ids': {1: 'source'}, 'memory': {1: 'source'}}),
        ('decoder', dec, (src[:, :2], enc(src)), ['decoder_input_ids', 'encoder_hidden_states'],
         'rgt_next_id', {'decoder_input_ids': {1: 'target'}, 'encoder_hidden_states': {1: 'source'}})
    ]:
        path = folder / (name + '.onnx')
        torch.onnx.export(module, args, str(path), opset_version=17, dynamo=False,
                          input_names=names, output_names=[output], dynamic_axes=axes)
        sessions.append(ort.InferenceSession(str(path), options, providers=['CPUExecutionProvider']))

    def predict(line):
        ids = [1] + [model.ids.get(w, 3) for w in tokens(line)] + [2]
        memory, = sessions[0].run(None, {'input_ids': np.array([ids], dtype=np.int64)})
        out = [1]
        for _ in range(40):
            pred, = sessions[1].run(None, {'decoder_input_ids': np.array([out], dtype=np.int64),
                                           'encoder_hidden_states': memory})
            if pred[0] == 2:
                return re.sub(r' ([.,?!])', r'\1', ' '.join(model.vocab[k] for k in out[1:]))
            out.append(int(pred[0]))
        return ''

    rows, extra = groups()
    verified = {}
    for name, samples in [('train', rows), ('ui', extra), ('commands test', GAME), ('dialogue test', REAL)]:
        exact = 0
        for source, target in samples:
            if predict(source) != target:
                continue
            exact += 1
            if (name == 'train' and target != source and not re.search(r'[<>\[\]{}%]', source + target)
                    and all(w in model.ids for w in tokens(source))):
                verified[digest(source)] = digest(target)
        print(name, exact, '/', len(samples), flush=True)
    for source, _ in rows[::53]:
        if predict(source) != engine.fast(model, [source])[0]:
            raise ValueError('ONNX prediction differs from PyTorch')
    print('verified', len(verified))
    (folder / 'vocab.json').write_text(json.dumps(
        dict(vocab=model.vocab, verified=verified), ensure_ascii=False, sort_keys=True), encoding='utf8')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('checkpoint', type=Path)
    parser.add_argument('folder', type=Path)
    args = parser.parse_args()
    export(args.checkpoint, args.folder)
