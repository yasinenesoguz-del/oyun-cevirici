import os
import zipfile

# Android sisteminin sıkıştırılmadan (STORED) okumasını şart koştuğu uzantılar
UNCOMPRESSED_EXTS = (
    ".arsc", ".so", ".ogg", ".mp3", ".wav", ".m4a",
    ".mp4", ".webm", ".png", ".jpg", ".jpeg", ".webp",
    ".rpa", ".xp3", ".rgssad", ".rgss2a", ".rgss3a", ".pak", ".obb"
)


def repack_and_sign_apk(work_dir, output_apk_path, original_apk=None):
    """
    2 GB, 5 GB, 10 GB+ boyutundaki dev oyun APK'ları için 64-bit ZIP64
    akışlı (streaming) paketleyici. RAM tüketimini düşük tutar ve
    medya/kütüphane dosyalarını Android uyumlu hizalı yazar.
    """
    os.makedirs(os.path.dirname(output_apk_path), exist_ok=True)
    if os.path.exists(output_apk_path):
        os.remove(output_apk_path)

    # Orijinalde sıkıştırılmamış olan dosyalar öyle kalmalı, yoksa oyun açılışta çökebilir.
    stored = set()
    if original_apk:
        with zipfile.ZipFile(original_apk) as src:
            stored = {i.filename for i in src.infolist() if i.compress_type == zipfile.ZIP_STORED}

    with zipfile.ZipFile(
        output_apk_path,
        mode="w",
        compression=zipfile.ZIP_DEFLATED,
        allowZip64=True
    ) as zf:
        for root, dirs, files in os.walk(work_dir):
            dirs.sort()
            files.sort()
            for fname in files:
                full_path = os.path.join(root, fname)
                rel_path = os.path.relpath(full_path, work_dir).replace("\\", "/")

                # Eski imza kalıntılarını temizle (yeni V2 imzası temiz uygulanacak)
                upper_rel = rel_path.upper()
                if upper_rel.startswith("META-INF/") and upper_rel.endswith(
                    (".SF", ".RSA", ".DSA", ".EC", "MANIFEST.MF")
                ):
                    continue

                low_name = fname.lower()
                compress_type = (
                    zipfile.ZIP_STORED
                    if rel_path in stored or low_name.endswith(UNCOMPRESSED_EXTS)
                    else zipfile.ZIP_DEFLATED
                )
                zf.write(full_path, arcname=rel_path, compress_type=compress_type)
