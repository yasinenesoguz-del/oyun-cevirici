import json
import hashlib
from pathlib import Path

cells = []


def add(source, code=True):
    cell = {"metadata": {}, "source": source.splitlines(True), "cell_type": "markdown"}
    if code:
        cell.update(cell_type="code", execution_count=None, outputs=[])
    cells.append(cell)


add("""# GameT-1 Beta · İngilizce → Türkçe
İlk iki hücreyi çalıştır. İkinci hücrede kısa bir cümle yazıp tekrar dene. Örnekler: **Take the sword.**, **Wait here.**, **Who took the map?** Büyük harf ve noktalama önemli. Model yanlış çeviri üretebilir.

Veri: [ManyThings](https://www.manythings.org/anki/) üzerinden [Tatoeba](https://tatoeba.org/) · [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/). Yazarlar ve cümle kimlikleri dialogue.tsv içinde.""", False)
base = "https://raw.githubusercontent.com/yasinenesoguz-del/oyun-cevirici/gamet-1-beta/gamet1/beta/"
checks = {f: hashlib.sha256(Path(f).read_bytes()).hexdigest()
          for f in ['beta.py', 'dialogue.tsv', 'demo.py', 'preview.pt']}
add(f'''#@title 1. GameT-1 Beta'yı yükle
from pathlib import Path
import hashlib, urllib.request, sys, importlib
folder = Path("gamet_beta").resolve()
folder.mkdir(exist_ok=True)
for name, digest in {checks!r}.items():
    data = urllib.request.urlopen("{base}" + name, timeout=60).read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError("Sürüm uyuşmuyor. Güncel defteri aç.")
    (folder / name).write_bytes(data)
sys.path.insert(0, str(folder))
for name in ["beta", "demo"]:
    sys.modules.pop(name, None)
import beta, demo
model = demo.load()
print("Beta hazır")''')
add('''#@title 2. Çeviri dene
metin = "Take the sword." #@param {type:"string"}
sonuc, bilgi = demo.preview(model, metin)
print(sonuc)
print(bilgi)''')
add('''#@title 3. Ayrılmış örneklerde ölç
beta.evaluate(model)''')
add("""### İsteğe bağlı eğitim
Sıfırdan denemek için aşağıda **başlat** seç. Her 100 adımda oturuma kayıt yapılır. Oturum silinirse yerel kayıt da silinir. Eğitim bitince indirilen gamet-beta.pt dosyasını sakla. Yeni oturumda önce 1. hücreyi çalıştır, sonra **yükle** seçip yalnızca kendi kaydını yükle. Aynı oturumda **devam** seçebilirsin. Adım sayısı ek eğitim miktarıdır.""", False)
add('''#@title 4. Eğitim ve kayıt
mod = "atla" #@param ["atla","başlat","devam","yükle"]
adim = 1200 #@param {type:"integer"}
if mod != "atla":
    from google.colab import files
    path = Path("gamet-beta.pt")
    if mod == "yükle":
        if path.exists():
            raise ValueError("Oturumda kayıt var. Devam seç veya yeni oturum aç.")
        uploaded = files.upload()
        if len(uploaded) != 1:
            raise ValueError("Tek kayıt seç.")
        path.write_bytes(next(iter(uploaded.values())))
    model = beta.fit(path, adim, mod != "başlat")
    files.download(str(path))''')
Path("GameT-1-Beta.ipynb").write_text(json.dumps(dict(nbformat=4, nbformat_minor=4,
    metadata={"kernelspec":dict(name="python3",display_name="Python 3",language="python")},
    cells=cells), ensure_ascii=False, indent=1) + "\n")
