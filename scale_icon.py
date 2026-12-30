import os
import glob
from PIL import Image, ImageChops

# raw_icon.jpg, raw_icon.png veya raw_icon.jpeg dosyalarından hangisi varsa bul
candidates = glob.glob("raw_icon.*")
if candidates:
    img = Image.open(candidates[0]).convert("RGBA")
    # Etrafındaki beyaz boşluğu otomatik tespit edip kırp
    bg = Image.new("RGBA", img.size, (255, 255, 255, 255))
    diff = ImageChops.difference(img.convert("RGB"), bg.convert("RGB"))
    diff = ImageChops.add(diff, diff, 2.0, -25)
    bbox = diff.getbbox()
    if bbox:
        img = img.crop(bbox)
    print(f"İkon bulundu ve kırpıldı: {candidates[0]}")
else:
    # Görsel henüz yüklenmediyse derleme hata vermesin diye yedek ikon oluştur
    img = Image.new("RGBA", (512, 512), (183, 36, 36, 255))
    print("Uyarı: raw_icon bulunamadı, geçici yedek ikon oluşturuldu.")

sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

for folder, size in sizes.items():
    out_dir = os.path.join("app", "src", "main", "res", folder)
    os.makedirs(out_dir, exist_ok=True)
    resized = img.resize((size, size), Image.Resampling.LANCZOS)
    resized.save(os.path.join(out_dir, "ic_launcher.png"), "PNG")
    resized.save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG")

print("Tüm telefon ikon boyutları hazır!")
