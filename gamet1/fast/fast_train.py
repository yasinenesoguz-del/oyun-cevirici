"""GameT-1 Beta, short English to Turkish dialogue."""
import re
import hashlib
from pathlib import Path
import torch
from torch import nn

ROOT = Path(__file__).resolve().parent
ITEMS = """sword Kılıcı
shield Kalkanı
bow Yayı
helmet Miğferi
axe Baltayı
spear Mızrağı
dagger Hançeri
armor Zırhı
staff Asayı
crossbow Arbaleti
hammer Çekici
ring Yüzüğü
key Anahtarı
map Haritayı
book Kitabı
bag Çantayı
potion İksiri
torch Meşaleyi
rope İpi
scroll Parşömeni
amulet Muskayı
coin Parayı
chest Sandığı
gem Mücevheri""".splitlines()
PATTERNS = """Take the @.|@ al.
Drop the @.|@ bırak.
Find the @.|@ bul.
Sell the @.|@ sat.
Buy the @.|@ satın al.
Hide the @.|@ sakla.
Examine the @.|@ incele.
I found the @.|@ buldum.
I lost the @.|@ kaybettim.
I need the @.|@ almam gerekiyor.
Where did you find the @?|@ nerede buldun?
Did you see the @?|@ gördün mü?
Bring me the @.|@ bana getir.
Do not sell the @.|@ satma.
Do not drop the @.|@ bırakma.
We found the @.|@ bulduk.
We lost the @.|@ kaybettik.
Who took the @?|@ kim aldı?
Can you find the @?|@ bulabilir misin?
Can you bring the @?|@ getirebilir misin?
Keep the @.|@ sende tut.
Give me the @.|@ bana ver.
I sold the @.|@ sattım.
You found the @.|@ buldun.""".splitlines()


def split():
    train, game, real = [], [], []
    seen = set()
    for i, pattern in enumerate(PATTERNS):
        for j, item in enumerate(ITEMS):
            en, tr = pattern.split('|')
            noun, obj = item.split()
            pair = en.replace('@', noun), tr.replace('@', obj)
            seen.add(pair[0].lower().rstrip('.?!'))
            (game if (i + j) % 8 == 0 else train).append(pair)
    lines = (ROOT.parent / 'beta' / 'dialogue.tsv').read_text(encoding='utf8').splitlines()
    for i, line in enumerate(lines):
        en, tr, _ = line.split('\t')
        if en.lower().rstrip('.?!') not in seen:
            (real if i % 11 == 0 else train).append((en, tr))
    used = {en.lower().rstrip(".?!") for en, _ in train + game + real}
    path = ROOT / 'renpy.tsv'
    extra = path.read_text(encoding='utf8').splitlines() if path.exists() else []
    for i, line in enumerate(extra):
        en, tr, _ = line.split("\t")
        key = en.lower().rstrip(".?!")
        if key not in used:
            (real if i % 10 == 0 and en not in ("...", "…") else train).append((en, tr))
            used.add(key)
    return train, game, real


def tokens(s):
    return re.findall(r"\{w\}|\w+|[^\w\s]", s)


TRAIN, GAME, REAL = split()
VOCAB = ['<pad>', '<bos>', '<eos>', '<unk>'] + sorted(
    {w for pair in TRAIN for s in pair for w in tokens(s)})
IDS = {w: i for i, w in enumerate(VOCAB)}
SIGNATURE = hashlib.sha256(repr((TRAIN, VOCAB, 'extended1')).encode()).hexdigest()


def batch(lines, device, ids=IDS):
    rows = [torch.tensor([1] + [ids.get(w, 3) for w in tokens(s)] + [2]) for s in lines]
    return nn.utils.rnn.pad_sequence(rows, batch_first=True).to(device)


class GameT(nn.Module):
    def __init__(self, size=len(VOCAB)):
        super().__init__()
        self.word = nn.Embedding(size, 80, padding_idx=0)
        self.position = nn.Embedding(64, 80)
        self.net = nn.Transformer(d_model=80, nhead=4, num_encoder_layers=2,
                                  num_decoder_layers=2, dim_feedforward=192,
                                  dropout=0.1, batch_first=True)
        self.head = nn.Linear(80, size)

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
    for _ in range(40):
        pred = model(src, out)[:, -1].argmax(-1, keepdim=True)
        out = torch.cat((out, pred), dim=1)
        if out.eq(2).any(dim=1).all():
            break
    return [" ".join(VOCAB[i] for i in row[1:row.index(2)]).replace(" .", ".").replace(" ?", "?").replace(" !", "!").replace(" ,", ",")
            if 2 in row else "[eksik]" for row in out.tolist()]


def evaluate(model):
    for label, rows in [('Komut', GAME), ('Diyalog', REAL)]:
        results = translate(model, [x for x, _ in rows])
        correct = sum(pred == tr for pred, (_, tr) in zip(results, rows))
        print(label, correct, '/', len(rows), flush=True)
        for (en, tr), pred in list(zip(rows, results))[:4]:
            print(en, '→', pred, '|', tr)


def fit(path='beta.pt', steps=1200, resume=False, device='cpu'):
    if steps < 1:
        raise ValueError('Adım sayısı pozitif olmalı')
    path = Path(path)
    if path.exists() and not resume:
        raise FileExistsError('Mevcut kayıt için resume=True kullanın')
    torch.set_num_threads(2)
    torch.manual_seed(42)
    model = GameT().to(device)
    opt = torch.optim.AdamW(model.parameters(), lr=0.002)
    start = 0
    if resume:
        state = torch.load(path, map_location='cpu', weights_only=True)
        if state['signature'] != SIGNATURE:
            raise ValueError('Veri veya sürüm uyuşmuyor')
        model.load_state_dict(state['model'])
        opt.load_state_dict(state['optimizer'])
        opt.param_groups[0]["lr"] = 0.0008
        start = state['step']
        torch.set_rng_state(state['rng'])
        if str(device).startswith('cuda') and state['cuda'] is not None:
            torch.cuda.set_rng_state(state['cuda'])
    print('Parametre:', sum(p.numel() for p in model.parameters()), 'Başlangıç:', start,
          'Eğitim:', len(TRAIN), 'Sözlük:', len(VOCAB), flush=True)
    x, y = [batch(col, device) for col in zip(*TRAIN)]
    for step in range(start + 1, start + steps + 1):
        ids = torch.randint(len(TRAIN), (20,))
        src, tgt = x[ids], y[ids]
        src, tgt = src[:,:src.ne(0).sum(1).max()], tgt[:,:tgt.ne(0).sum(1).max()]
        opt.zero_grad(set_to_none=True)
        logits = model(src, tgt[:, :-1])
        loss = nn.functional.cross_entropy(logits.transpose(1, 2), tgt[:, 1:], ignore_index=0)
        loss.backward()
        nn.utils.clip_grad_norm_(model.parameters(), 1.0, error_if_nonfinite=True)
        opt.step()
        if step % 100 == 0 or step == start + steps:
            temp = path.with_suffix('.partial')
            torch.save(dict(model=model.state_dict(), optimizer=opt.state_dict(),
                            step=step, signature=SIGNATURE, rng=torch.get_rng_state(),
                            cuda=torch.cuda.get_rng_state() if str(device).startswith('cuda')
                            else None), temp)
            temp.replace(path)
            print(f'Adım {step} | kayıp {loss.item():.4f}', flush=True)
    evaluate(model)
    return model


if __name__ == '__main__':
    fit()
