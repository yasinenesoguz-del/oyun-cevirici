"""GameT-1 Alpha. A controlled English to Turkish experiment."""
import argparse
import hashlib
from pathlib import Path
import re
import torch
from torch import nn

# Original examples. Turkish objects are already in the accusative case.
VERBS = dict(Take="al", Drop="bırak", Find="bul", Sell="sat", Buy="satın al",
             Hide="sakla", Examine="incele", Repair="onar")
ITEMS = dict(sword="Kılıcı", shield="Kalkanı", bow="Yayı", helmet="Miğferi",
             axe="Baltayı", spear="Mızrağı", dagger="Hançeri", armor="Zırhı",
             staff="Asayı", crossbow="Arbaleti", hammer="Çekici", ring="Yüzüğü")


def pairs():
    train, test = [], []
    for i, (v, action) in enumerate(VERBS.items()):
        for j, (item, obj) in enumerate(ITEMS.items()):
            group = test if (i + j) % 6 == 0 else train
            group.append((f"{v} the {item}.", f"{obj} {action}."))
    return train, test


def tokens(s):
    return re.findall(r"\w+|[^\w\s]", s)


TRAIN, TEST = pairs()
VOCAB = ["<pad>", "<bos>", "<eos>"] + sorted(
    {w for pair in TRAIN for s in pair for w in tokens(s)})
IDS = {w: i for i, w in enumerate(VOCAB)}
SIGNATURE = hashlib.sha256(repr((TRAIN, VOCAB, "alpha1")).encode()).hexdigest()


def batch(lines, device):
    rows = [torch.tensor([1] + [IDS[w] for w in tokens(s)] + [2]) for s in lines]
    return nn.utils.rnn.pad_sequence(rows, batch_first=True).to(device)


class GameT(nn.Module):
    def __init__(self):
        super().__init__()
        self.word = nn.Embedding(len(VOCAB), 64, padding_idx=0)
        self.position = nn.Embedding(32, 64)
        self.net = nn.Transformer(d_model=64, nhead=4, num_encoder_layers=2,
                                  num_decoder_layers=2, dim_feedforward=128,
                                  dropout=0.1, batch_first=True)
        self.head = nn.Linear(64, len(VOCAB))

    def embed(self, x):
        return self.word(x) + self.position(torch.arange(x.size(1), device=x.device))

    def forward(self, src, tgt):
        mask = torch.ones(tgt.size(1), tgt.size(1), device=tgt.device,
                          dtype=torch.bool).triu(1)
        h = self.net(self.embed(src), self.embed(tgt), tgt_mask=mask,
                     src_key_padding_mask=src.eq(0), memory_key_padding_mask=src.eq(0),
                     tgt_key_padding_mask=tgt.eq(0))
        return self.head(h)


@torch.inference_mode()
def translate(model, lines):
    model.eval()
    src = batch(lines, next(model.parameters()).device)
    out = src[:, :1]
    for _ in range(8):
        pred = model(src, out)[:, -1].argmax(-1, keepdim=True)
        out = torch.cat((out, pred), dim=1)
        if out.eq(2).any(dim=1).all():
            break
    return [" ".join(VOCAB[i] for i in row[1:row.index(2)]).replace(" .", ".")
            if 2 in row else "[eksik]" for row in out.tolist()]


def fit(path="gamet1.pt", steps=200, resume=False, device="cpu"):
    if steps < 1:
        raise ValueError("En az bir adım gerekli")
    path = Path(path)
    if path.exists() and not resume:
        raise FileExistsError("Mevcut kayıt için resume=True kullanın")
    torch.set_num_threads(2)
    torch.manual_seed(42)
    model = GameT().to(device)
    opt = torch.optim.AdamW(model.parameters(), lr=0.003)
    start = 0
    if resume:
        state = torch.load(path, map_location="cpu", weights_only=True)
        if state["signature"] != SIGNATURE:
            raise ValueError("Veri veya sürüm uyuşmuyor")
        model.load_state_dict(state["model"])
        opt.load_state_dict(state["optimizer"])
        start = state["step"]
        torch.set_rng_state(state["rng"])
        if str(device).startswith("cuda") and state["cuda"] is not None:
            torch.cuda.set_rng_state(state["cuda"])
    print("Parametre:", sum(p.numel() for p in model.parameters()), "Başlangıç:", start)
    x, y = [batch(col, device) for col in zip(*TRAIN)]
    for step in range(start + 1, start + steps + 1):
        opt.zero_grad(set_to_none=True)
        logits = model(x, y[:, :-1])
        loss = nn.functional.cross_entropy(logits.transpose(1, 2), y[:, 1:], ignore_index=0)
        loss.backward()
        nn.utils.clip_grad_norm_(model.parameters(), 1.0, error_if_nonfinite=True)
        opt.step()
        if step % 50 == 0 or step == start + steps:
            temp = path.with_suffix(".partial")
            torch.save(dict(model=model.state_dict(), optimizer=opt.state_dict(),
                            step=step, signature=SIGNATURE, vocab=VOCAB,
                            rng=torch.get_rng_state(),
                            cuda=torch.cuda.get_rng_state() if str(device).startswith("cuda")
                            else None), temp)
            temp.replace(path)
            print(f"Adım {step} | kayıp {loss.item():.4f}", flush=True)
    for label, rows in [("Eğitim", TRAIN), ("Ayrılan", TEST)]:
        predictions = translate(model, [s for s, _ in rows])
        print(label, sum(a == b for a, (_, b) in zip(predictions, rows)), "/", len(rows))
        if label == "Ayrılan":
            for (s, target), pred in zip(rows, predictions):
                print(s, "→", pred, "| beklenen:", target)
    return model


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--path", default="gamet1.pt")
    parser.add_argument("--steps", type=int, default=200)
    parser.add_argument("--resume", action="store_true")
    parser.add_argument("--device", default="cpu")
    fit(**vars(parser.parse_args()))
