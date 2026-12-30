import os
import re
import zlib
import struct

# ==========================================================
# 1. KIRIKIRI / KIRIKIRI2 (.xp3 & .ks senaryo dosyaları)
# ==========================================================

def detect_and_process_classic_engines(work_dir, translator_fn):
    """
    work_dir içindeki Kirikiri (.xp3) veya RPG Maker XP/VX/Ace (.rgss* / .rvdata* / .rxdata)
    dosyalarını otomatik algılar ve Türkçeleştirir. Eşleşme yoksa None döner.
    """
    xp3_files = []
    rgss_archives = []
    ruby_data_files = []

    for root, _, files in os.walk(work_dir):
        for f in files:
            low = f.lower()
            full_p = os.path.join(root, f)
            if low.endswith(".xp3"):
                xp3_files.append(full_p)
            elif low.endswith((".rgssad", ".rgss2a", ".rgss3a")):
                rgss_archives.append(full_p)
            elif low.endswith((".rvdata2", ".rvdata", ".rxdata")):
                ruby_data_files.append(full_p)

    if xp3_files:
        for xp3 in xp3_files:
            _process_xp3_archive(xp3, translator_fn)
        return "Kirikiri2 (.xp3)"

    if rgss_archives or ruby_data_files:
        for arc in rgss_archives:
            _extract_rgss_archive(arc)
        # Çıkarılan veya mevcut olan .rvdata2 / .rvdata / .rxdata dosyalarını işle
        all_ruby_files = list(ruby_data_files)
        for root, _, files in os.walk(work_dir):
            for f in files:
                if f.lower().endswith((".rvdata2", ".rvdata", ".rxdata")):
                    fp = os.path.join(root, f)
                    if fp not in all_ruby_files:
                        all_ruby_files.append(fp)
        for rfile in all_ruby_files:
            _translate_ruby_marshal_file(rfile, translator_fn)
        return "RPG Maker XP / VX / VX Ace"

    return None


def _translate_kag_script_text(raw_text, translator_fn):
    lines = raw_text.splitlines(keepends=True)
    to_translate = []
    indices = []

    for idx, line in enumerate(lines):
        stripped = line.strip()
        if not stripped or stripped.startswith((";", "*", "//", "@", "[")):
            continue
        clean = re.sub(r'\[[^\]]+\]', '', stripped).strip()
        if len(clean) > 1 and not clean.endswith((".png", ".jpg", ".ogg", ".wav", ".tjs", ".ks")):
            to_translate.append(stripped)
            indices.append((idx, line[:len(line) - len(line.lstrip())]))

    if not to_translate:
        return raw_text

    translated = translator_fn(to_translate)
    for (idx, indent), tr in zip(indices, translated):
        lines[idx] = f"{indent}{tr}\n"
    return "".join(lines)


def _process_xp3_archive(xp3_path, translator_fn):
    """
    Şifresiz veya standart zlib sıkıştırmalı XP3 arşivindeki sıkıştırılmış senaryo
    bloklarını yerinde çözer, metinleri çevirir ve patch.xp3 olarak yanına paketler.
    """
    try:
        with open(xp3_path, "rb") as f:
            data = f.read()

        if not data.startswith(b"XP3\r\n \n\x1a\x8b\x67\x01"):
            return

        # XP3 içindeki zlib sıkıştırılmış .ks senaryo bloklarını tara ve patch oluştur
        extracted_texts = []
        pos = 0
        while pos < len(data):
            z_idx = data.find(b"\x78\x9c", pos)
            if z_idx == -1:
                break
            try:
                decompressed = zlib.decompress(data[z_idx:z_idx + 262144])
                text = None
                for enc in ("utf-16-le", "utf-8", "cp932"):
                    try:
                        cand = decompressed.decode(enc)
                        if any(tag in cand for tag in ("[p]", "[l]", "[r]", "*start", "@wait")):
                            text = cand
                            break
                    except Exception:
                        continue
                if text:
                    extracted_texts.append((z_idx, text))
            except Exception:
                pass
            pos = z_idx + 2

        if not extracted_texts:
            return

        patch_dir = os.path.join(os.path.dirname(xp3_path), "patch")
        os.makedirs(patch_dir, exist_ok=True)
        for i, (_, orig_script) in enumerate(extracted_texts):
            tr_script = _translate_kag_script_text(orig_script, translator_fn)
            if tr_script != orig_script:
                out_ks = os.path.join(patch_dir, f"auto_tr_{i:03d}.ks")
                with open(out_ks, "w", encoding="utf-8") as out_f:
                    out_f.write(tr_script)
    except Exception:
        pass


# ==========================================================
# 2. RPG MAKER XP / VX / VX ACE (RGSS Arşiv & Ruby Marshal)
# ==========================================================

def _extract_rgss_archive(arc_path):
    """Şifreli RGSSAD / RGSS2A / RGSS3A arşivini aynı klasöre çıkarır."""
    try:
        out_root = os.path.dirname(arc_path)
        with open(arc_path, "rb") as f:
            header = f.read(8)
            if not header.startswith(b"RGSSAD\x00"):
                return
            version = header[7]

            if version in (1, 2):
                key = 0xDEADCAFE
                while True:
                    raw_len = f.read(4)
                    if len(raw_len) < 4:
                        break
                    name_len = struct.unpack("<I", raw_len)[0] ^ key
                    key = (key * 7 + 3) & 0xFFFFFFFF
                    if name_len <= 0 or name_len > 512:
                        break
                    enc_name = bytearray(f.read(name_len))
                    for i in range(name_len):
                        enc_name[i] ^= (key & 0xFF)
                        key = (key * 7 + 3) & 0xFFFFFFFF
                    rel_name = enc_name.decode("utf-8", errors="ignore").replace("\\", "/")

                    data_size = struct.unpack("<I", f.read(4))[0] ^ key
                    key = (key * 7 + 3) & 0xFFFFFFFF
                    enc_data = bytearray(f.read(data_size))

                    temp_key = key
                    for i in range(0, data_size, 4):
                        chunk = struct.unpack_from("<I", enc_data, i)[0] ^ temp_key
                        rem = min(4, data_size - i)
                        enc_data[i:i + rem] = struct.pack("<I", chunk)[:rem]
                        temp_key = (temp_key * 7 + 3) & 0xFFFFFFFF

                    target_p = os.path.join(out_root, rel_name)
                    os.makedirs(os.path.dirname(target_p), exist_ok=True)
                    with open(target_p, "wb") as out_f:
                        out_f.write(enc_data)
            elif version == 3:
                base_key = struct.unpack("<I", f.read(4))[0]
                key = (base_key * 9 + 3) & 0xFFFFFFFF
                entries = []
                while True:
                    offset = struct.unpack("<I", f.read(4))[0] ^ key
                    if offset == 0:
                        break
                    size = struct.unpack("<I", f.read(4))[0] ^ key
                    start_key = struct.unpack("<I", f.read(4))[0] ^ key
                    name_len = struct.unpack("<I", f.read(4))[0] ^ key
                    enc_name = bytearray(f.read(name_len))
                    for i in range(name_len):
                        enc_name[i] ^= (key >> (8 * (i % 4))) & 0xFF
                    rel_name = enc_name.decode("utf-8", errors="ignore").replace("\\", "/")
                    entries.append((rel_name, offset, size, start_key))

                for rel_name, offset, size, dkey in entries:
                    f.seek(offset)
                    enc_data = bytearray(f.read(size))
                    cur_key = dkey
                    for i in range(0, size, 4):
                        chunk = struct.unpack_from("<I", enc_data, i)[0] ^ cur_key
                        rem = min(4, size - i)
                        enc_data[i:i + rem] = struct.pack("<I", chunk)[:rem]
                        cur_key = (cur_key * 7 + 3) & 0xFFFFFFFF
                    target_p = os.path.join(out_root, rel_name)
                    os.makedirs(os.path.dirname(target_p), exist_ok=True)
                    with open(target_p, "wb") as out_f:
                        out_f.write(enc_data)
    except Exception:
        pass


def _read_ruby_fixnum(buf, pos):
    c = struct.unpack("b", buf[pos:pos + 1])[0]
    pos += 1
    if c == 0:
        return 0, pos
    if c > 0:
        if c > 4:
            return c - 5, pos
        val = 0
        for i in range(c):
            val |= buf[pos + i] << (8 * i)
        return val, pos + c
    else:
        if c < -4:
            return c + 5, pos
        c = -c
        val = -1
        for i in range(c):
            val &= ~(0xFF << (8 * i))
            val |= buf[pos + i] << (8 * i)
        return val, pos + c


def _encode_ruby_fixnum(n):
    if n == 0:
        return b"\x00"
    if 0 < n < 123:
        return struct.pack("b", n + 5)
    for size in (1, 2, 3, 4):
        if n < (1 << (8 * size)):
            raw = n.to_bytes(size, "little")
            return struct.pack("b", size) + raw
    return b"\x00"


def _translate_ruby_marshal_file(file_path, translator_fn):
    """
    Ruby Marshal 4.8 (.rvdata2 / .rvdata / .rxdata) içindeki UTF-8/ASCII
    diyalog stringlerini uzunluk önekini (Fixnum) güncelleyerek yerinde değiştirir.
    """
    try:
        with open(file_path, "rb") as f:
            buf = f.read()

        if len(buf) < 4 or buf[0:2] != b"\x04\x08":
            return

        # Ruby Marshal içindeki raw string tokenlarını ('"' = 0x22) bul
        candidates = []
        pos = 2
        while pos < len(buf) - 3:
            if buf[pos] == 0x22:  # TYPE_STRING
                try:
                    str_len, text_start = _read_ruby_fixnum(buf, pos + 1)
                    text_end = text_start + str_len
                    if 2 <= str_len <= 1000 and text_end <= len(buf):
                        raw_str = buf[text_start:text_end].decode("utf-8")
                        if (
                            any(ch.isalpha() for ch in raw_str)
                            and not raw_str.startswith(("$", "@", "Graphics/", "Audio/", "Data/"))
                            and not raw_str.endswith((".png", ".ogg", ".wav", ".mp3", ".rb"))
                        ):
                            candidates.append((pos, text_end, raw_str))
                            pos = text_end
                            continue
                except Exception:
                    pass
            pos += 1

        if not candidates:
            return

        translated = translator_fn([c[2] for c in candidates])
        out = bytearray()
        last_idx = 0
        for (start_pos, end_pos, orig_str), tr_str in zip(candidates, translated):
            out.extend(buf[last_idx:start_pos])
            if tr_str and tr_str != orig_str:
                tr_bytes = tr_str.encode("utf-8")
                out.append(0x22)
                out.extend(_encode_ruby_fixnum(len(tr_bytes)))
                out.extend(tr_bytes)
            else:
                out.extend(buf[start_pos:end_pos])
            last_idx = end_pos
        out.extend(buf[last_idx:])

        with open(file_path, "wb") as f:
            f.write(out)
    except Exception:
        pass
