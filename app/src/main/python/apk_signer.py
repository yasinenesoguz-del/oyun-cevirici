import os
import zipfile

def repack_and_sign_apk(source_dir, output_apk):
    unsigned_apk = output_apk + ".unsigned.apk"
    if os.path.exists(unsigned_apk):
        os.remove(unsigned_apk)

    meta_inf = os.path.join(source_dir, "META-INF")
    if os.path.exists(meta_inf):
        for f in os.listdir(meta_inf):
            if f.endswith((".RSA", ".DSA", ".SF", ".MF")):
                os.remove(os.path.join(meta_inf, f))

    with zipfile.ZipFile(unsigned_apk, 'w', zipfile.ZIP_DEFLATED) as zf:
        for root, _, files in os.walk(source_dir):
            for file in files:
                full_path = os.path.join(root, file)
                rel_path = os.path.relpath(full_path, source_dir)
                if file == "resources.arsc" or file.endswith((".ogg", ".mp3", ".wav")):
                    zf.write(full_path, rel_path, compress_type=zipfile.ZIP_STORED)
                else:
                    zf.write(full_path, rel_path)

    os.replace(unsigned_apk, output_apk)
