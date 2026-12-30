import os
from PIL import Image

src = "raw_icon.jpg"
if not os.path.exists(src):
    raise FileNotFoundError("raw_icon.jpg bulunamadı!")

img = Image.open(src).convert("RGBA")

# Kenarlardaki olası boşlukları kırpıp tam kare yap
w, h = img.size
side = min(w, h)
left = (w - side) // 2
top = (h - side) // 2
img = img.crop((left, top, left + side, top + side))

sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

base_res = "app/src/main/res"
for folder, px in sizes.items():
    out_dir = os.path.join(base_res, folder)
    os.makedirs(out_dir, exist_ok=True)
    resized = img.resize((px, px), Image.Resampling.LANCZOS)
    resized.save(os.path.join(out_dir, "ic_launcher.png"), "PNG")
    resized.save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG")

# Uygulama içi yüksek çözünürlüklü ikon
drawable_dir = os.path.join(base_res, "drawable")
os.makedirs(drawable_dir, exist_ok=True)
img.resize((512, 512), Image.Resampling.LANCZOS).save(
    os.path.join(drawable_dir, "app_logo.png"), "PNG"
)
print("İkonlar tam dolu olarak üretildi.")
