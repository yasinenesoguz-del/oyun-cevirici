"""Fine-tune a copy of GameT Fast with local dialogue and game UI examples."""
import argparse
from pathlib import Path
import torch
from torch.nn import functional as F
import engine
from fast_train import ROOT, TRAIN, GAME, REAL, GameT, batch, tokens


def groups():
    key = lambda t: t.lower().rstrip('.?!')
    blocked = {key(s) for s, _ in TRAIN + REAL + GAME}
    extra = []
    for line in (ROOT / 'game_ui.tsv').read_text(encoding='utf8').splitlines():
        en, tr = line.split('\t')
        if key(en) not in blocked:
            extra.append((en, tr))
            blocked.add(key(en))
    return TRAIN + extra, extra


def adapt(output, steps):
    torch.set_num_threads(2)
    torch.manual_seed(51)
    base = engine.load()
    rows, extra = groups()
    if any(len(tokens(x)) > 62 or len(tokens(y)) >= 40 for x, y in rows):
        raise ValueError("Girdi veya hedef çok uzun")
    vocab = base.vocab + sorted({t for pair in rows for s in pair for t in tokens(s)} - set(base.vocab))
    ids = {w: i for i, w in enumerate(vocab)}
    model = GameT(len(vocab))
    with torch.no_grad():
        for name, value in base.state_dict().items():
            model.state_dict()[name][:value.size(0)].copy_(value)
    x, y = [batch(col, 'cpu', ids) for col in zip(*rows)]
    opt = torch.optim.AdamW(model.parameters(), lr=0.00042)
    print('rows, extra, vocab', len(rows), len(extra), len(vocab), flush=True)
    for i in range(steps):
        sample = torch.cat([torch.randint(len(rows), (20,)),
                            torch.randint(len(TRAIN), len(rows), (6,))])
        src, tgt = [t[sample, :t[sample].ne(0).sum(1).max()] for t in (x, y)]
        opt.zero_grad(set_to_none=True)
        loss = F.cross_entropy(model(src,tgt[:,:-1]).transpose(1,2), tgt[:,1:], ignore_index=0)
        loss.backward()
        torch.nn.utils.clip_grad_norm_(model.parameters(), 1, error_if_nonfinite=True)
        opt.step()
        if (i+1) % 100 == 0:
            print(i+1, loss.item(), flush=True)
    torch.save(dict(model=model.state_dict(), vocab=vocab, extra_steps=steps), output)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('output', type=Path)
    parser.add_argument('--steps', type=int, default=700)
    args = parser.parse_args()
    if args.output.exists() or args.steps <= 0:
        parser.error('Yeni bir çıktı yolu ve pozitif adım sayısı gerekli.')
    adapt(args.output, args.steps)
