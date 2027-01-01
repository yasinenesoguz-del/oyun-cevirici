"""Small demo. Do not silently drop unsupported text or game placeholders."""
import re
from beta import GameT, ROOT, SIGNATURE, TRAIN, tokens, translate, torch

SOURCE = {w for en, _ in TRAIN for w in tokens(en)}
TARGET = {w for _, tr in TRAIN for w in tokens(tr)}


def load():
    torch.set_num_threads(2)
    state = torch.load(ROOT / 'preview.pt', map_location='cpu', weights_only=True)
    if state['signature'] != SIGNATURE:
        raise ValueError('Ağırlıklarla sözlük uyuşmuyor.')
    model = GameT()
    model.load_state_dict(state['model'])
    return model.eval()


def preview(model, text):
    words = tokens(text)
    if not words or len(words) > 12 or re.search(r'[{}<>%$\[\]\\\d\n]', text):
        return text, 'Desteklenmeyen biçim. Kaynak korundu.'
    unknown = sorted(set(words) - SOURCE)
    if unknown:
        return text, 'Bilinmeyen sözcük veya işaret: ' + ', '.join(unknown)
    pred = translate(model, [text])[0]
    if not pred or set(tokens(pred)) - TARGET or pred == '[eksik]':
        return text, 'Geçersiz çıktı. Kaynak korundu.'
    return pred, 'Deneysel çıktı. Anlamı kontrol et.'


if __name__ == '__main__':
    print(preview(load(), input('İngilizce: ')))
