import os
from PIL import Image, ImageDraw

SOURCE = "raw_icon.jpg"
BASE_RES = "app/src/main/res"
BACKGROUND = (38, 112, 218, 255)  # Blue brand field; avoids a black tile around the artwork.


def remove_edge_background(image):
    """Make a near-uniform edge background transparent without erasing inner whites."""
    image = image.convert("RGBA")
    corners = [
        image.getpixel((0, 0)),
        image.getpixel((image.width - 1, 0)),
        image.getpixel((0, image.height - 1)),
        image.getpixel((image.width - 1, image.height - 1)),
    ]
    bg = tuple(sorted(c[i] for c in corners)[len(corners) // 2] for i in range(3))
    transparent = (0, 0, 0, 0)
    for point in (
        (0, 0),
        (image.width - 1, 0),
        (0, image.height - 1),
        (image.width - 1, image.height - 1),
    ):
        ImageDraw.floodfill(image, point, transparent, thresh=24)
    return image


def fit_center(image, size, fill_ratio, background=None):
    canvas = Image.new("RGBA", (size, size), background or (0, 0, 0, 0))
    max_px = int(size * fill_ratio)
    image = image.copy()
    image.thumbnail((max_px, max_px), Image.Resampling.LANCZOS)
    canvas.alpha_composite(image, ((size - image.width) // 2, (size - image.height) // 2))
    return canvas


if not os.path.exists(SOURCE):
    raise FileNotFoundError(f"{SOURCE} bulunamadı!")

image = Image.open(SOURCE).convert("RGBA")
image = remove_edge_background(image)
bbox = image.getbbox()
if bbox:
    image = image.crop(bbox)

# Add a small transparent safety margin so launcher masks never cut the artwork.
pad = max(2, int(max(image.size) * 0.035))
expanded = Image.new("RGBA", (image.width + pad * 2, image.height + pad * 2), (0, 0, 0, 0))
expanded.alpha_composite(image, (pad, pad))
image = expanded

sizes = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

# Legacy launcher PNGs are opaque and contain no accidental white canvas.
for folder, px in sizes.items():
    out_dir = os.path.join(BASE_RES, folder)
    os.makedirs(out_dir, exist_ok=True)
    icon = fit_center(image, px, 0.94, BACKGROUND)
    icon.convert("RGB").save(os.path.join(out_dir, "ic_launcher.png"), "PNG")
    icon.convert("RGB").save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG")

drawable_dir = os.path.join(BASE_RES, "drawable")
os.makedirs(drawable_dir, exist_ok=True)
fit_center(image, 512, 0.94, BACKGROUND).convert("RGB").save(
    os.path.join(drawable_dir, "app_logo.png"), "PNG"
)

# Adaptive icon foreground stays inside Android's 66% safe area.
fit_center(image, 432, 0.66).save(
    os.path.join(drawable_dir, "ic_launcher_foreground.png"), "PNG"
)

mipmap_v26 = os.path.join(BASE_RES, "mipmap-anydpi-v26")
os.makedirs(mipmap_v26, exist_ok=True)
adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
'''
for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
    with open(os.path.join(mipmap_v26, name), "w", encoding="utf-8") as f:
        f.write(adaptive)

values_dir = os.path.join(BASE_RES, "values")
os.makedirs(values_dir, exist_ok=True)
colors = '''<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#2670DA</color>
</resources>
'''
with open(os.path.join(values_dir, "ic_launcher_colors.xml"), "w", encoding="utf-8") as f:
    f.write(colors)

print("Launcher ikonları kırpıldı, şeffaf arka planı düzeltildi ve adaptive icon üretildi.")
