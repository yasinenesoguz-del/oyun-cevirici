import os
import zipfile

SIG_EXTS = (".SF", ".RSA", ".DSA", ".EC")


def repack_and_sign_apk(work_dir, output_apk_path, original_apk=None):
    """
    ARTIK ZIP YAZMAZ.

    Python'un zipfile modülü 2 GB üstünde ZIP64 yapıları yazar; Android bunları
    reddeder ve imza bloğunu "bulunamadı" sayıp V1'e düşer
    (INSTALL_PARSE_FAILED_NO_CERTIFICATES). Bu yüzden son APK'yı Java tarafı
    (LargeApkSigner.signDir) doğrudan work_dir'den, düz ZIP32 olarak yazar.

    Bu fonksiyon sadece hazırlık yapar:
      1) work_dir/META-INF içindeki eski V1 imza kalıntılarını siler,
      2) orijinal APK'da sıkıştırılmadan (STORED) duran dosyaların listesini
         '<output_apk_path>.stored.txt' dosyasına yazar.

    Not: Tek parça APK en fazla ~4 GB olabilir (ZIP32 sınırı).
    """
    out_dir = os.path.dirname(output_apk_path)
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
    if os.path.exists(output_apk_path):
        os.remove(output_apk_path)

    meta = os.path.join(work_dir, "META-INF")
    if os.path.isdir(meta):
        for fname in os.listdir(meta):
            full = os.path.join(meta, fname)
            up = fname.upper()
            if os.path.isfile(full) and (up == "MANIFEST.MF" or up.endswith(SIG_EXTS)):
                os.remove(full)

    stored = []
    if original_apk:
        with zipfile.ZipFile(original_apk) as src:
            stored = [
                i.filename for i in src.infolist()
                if i.compress_type == zipfile.ZIP_STORED and not i.filename.endswith("/")
            ]

    marker = output_apk_path + ".stored.txt"
    with open(marker, "w", encoding="utf-8") as f:
        f.write("\n".join(stored))
    return marker
