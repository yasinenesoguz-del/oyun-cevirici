import json
import hashlib
from pathlib import Path

cells = []


def add(source, code=True):
    cell = {"metadata": {}, "source": source.splitlines(True), "cell_type": "markdown"}
    if code:
        cell.update(cell_type="code", execution_count=None, outputs=[])
    cells.append(cell)


add("""# GameT-1 Alpha · İngilizce → Türkçe
İlk iki hücreyi sırayla çalıştır. İlk hücre doğrulanmış ağırlıkları indirir. İkincisinde fiil ve eşya seçebilirsin. Eğitim isteğe bağlıdır. CPU yeterlidir.
""", False)
base = "https://raw.githubusercontent.com/yasinenesoguz-del/oyun-cevirici/gamet-1-alpha/gamet1/"
checks = {f: hashlib.sha256(Path(f).read_bytes()).hexdigest() for f in ['train.py','alpha.pt']}
add(f'''#@title 1. Modeli yükle
from pathlib import Path
import hashlib, urllib.request, runpy, torch
for name, digest in {checks!r}.items():
    data = urllib.request.urlopen("{base}" + name, timeout=30).read()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError("Sürüm uyuşmuyor. Güncel defteri aç.")
    Path(name).write_bytes(data)
gt = runpy.run_path("train.py")
torch.set_num_threads(2)
model = gt["GameT"]()
model.load_state_dict(torch.load("alpha.pt", map_location="cpu", weights_only=True))
print("GameT-1 hazır")''')
add('''#@title 2. Bir komut çevir
fiil = "Take" #@param ["Take","Drop","Find","Sell","Buy","Hide","Examine","Repair"]
esya = "sword" #@param ["sword","shield","bow","helmet","axe","spear","dagger","armor","staff","crossbow","hammer","ring"]
s = f"{fiil} the {esya}."
print(s, "→", gt["translate"](model, [s])[0])''')
add("""### İsteğe bağlı eğitim
Sıfırdan denemek için aşağıda **başlat** seç. Her 50 adımda oturuma kayıt yapılır. Oturum silinirse yerel kayıt da silinir. Eğitim bitince indirilen gamet1.pt dosyasını sakla. Yeni oturumda önce 1. hücreyi çalıştır, sonra **yükle** seçip yalnızca kendi kaydını yükle. Aynı oturumda **devam** seçebilirsin. Adım sayısı ek eğitim miktarıdır.""", False)
add('''#@title 3. Eğitim ve kayıt
mod = "atla" #@param ["atla","başlat","devam","yükle"]
adim = 200 #@param {type:"integer"}
if mod != "atla":
    from google.colab import files
    path = Path("gamet1.pt")
    if mod == "yükle":
        if path.exists():
            raise ValueError("Oturumda kayıt var. Devam seç veya yeni oturum aç.")
        uploaded = files.upload()
        if len(uploaded) != 1:
            raise ValueError("Tek kayıt seç.")
        path.write_bytes(next(iter(uploaded.values())))
    model = gt["fit"](path, adim, mod != "başlat")
    files.download(str(path))''')
Path("GameT-1.ipynb").write_text(json.dumps(dict(nbformat=4, nbformat_minor=4,
    metadata={"kernelspec":dict(name="python3",display_name="Python 3",language="python")},
    cells=cells), ensure_ascii=False, indent=1) + "\n")
