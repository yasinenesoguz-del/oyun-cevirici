import os
import re
import zlib
import struct
import pickle
import codecs

DIALOGUE_RE = re.compile(r'^(\s*(?:[a-zA-Z0-9_]+\s+)?)"((?:[^"\\]|\\.)*)"\s*$')
IGNORED_TL_LANGS = {
    "spanish", "espanol", "russian", "french", "francais", "german", "deutsch",
    "italian", "italiano", "portuguese", "portugues", "japanese", "korean",
    "chinese", "schinese", "tchinese", "polish", "arabic", "indonesian", "vietnamese"
}

SKIP_EXTS = (
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".bmp", ".svg",
    ".ogg", ".mp3", ".wav", ".flac", ".m4a", ".opus",
    ".mp4", ".webm", ".avi", ".mkv",
    ".rpy", ".rpyc", ".rpa", ".py", ".pyc", ".ttf", ".otf", ".woff", ".json", ".txt", ".xml"
)

SKIP_PREFIXES = (
    "#", "gui.", "config.", "audio.", "images/", "fonts/", "sfx/", "bgm/", "music/",
    "renpy.", "store.", "persistent.", "style.", "screen ", "label ", "transform "
)


def _strip_x_prefix(name):
    return name[2:] if name.startswith("x-") else name


def _should_skip_rpy_path(rel_path):
    parts = [_strip_x_prefix(p.lower()) for p in rel_path.replace("\\", "/").split("/")]
    if "tl" in parts:
        tl_idx = parts.index("tl")
        if tl_idx + 1 < len(parts):
            lang_folder = parts[tl_idx + 1]
            if lang_folder in IGNORED_TL_LANGS:
                return True
            if lang_folder not in ("english", "turkish", "none"):
                return True
    return False


ALLOWED_SINGLE_WORDS = {
    "continue", "start", "load", "save", "auto", "skip", "history", "settings",
    "preferences", "options", "controls", "audio", "music", "sound", "voice",
    "volume", "display", "fullscreen", "windowed", "language", "gallery", "extras",
    "credits", "help", "about", "return", "back", "next", "close", "cancel",
    "confirm", "ok", "yes", "no", "exit", "quit", "pause", "resume", "restart",
    "retry", "inventory", "items", "equipment", "skills", "status", "stats",
    "map", "quests", "journal", "shop", "buy", "sell", "use", "equip", "drop",
    "locked", "unlocked", "chapter", "episode", "day", "night", "morning",
    "afternoon", "evening", "monday", "tuesday", "wednesday", "thursday",
    "friday", "saturday", "sunday", "sleep", "rest", "work", "study", "talk",
    "chat", "flirt", "kiss", "leave", "enter", "open", "look", "wait", "follow"
}

CODE_PATTERNS = re.compile(
    r'^(?:[a-z]+_[a-z0-9_]+|[a-z]+[A-Z][a-zA-Z0-9]*|#[0-9a-fA-F]{3,8}|[0-9.+-]+|[a-zA-Z0-9_]+\.[a-zA-Z0-9_.]+)$'
)


def _is_translatable_game_text(text):
    s = text.strip()
    if len(s) < 2 or len(s) > 420:
        return False
    low = s.lower()
    if low.endswith(SKIP_EXTS) or low.startswith(SKIP_PREFIXES):
        return False
    if "/" in s or "\\" in s or "=" in s or "::" in s:
        return False
    if CODE_PATTERNS.match(s):
        return False
    if re.fullmatch(r'[\d\s\W_]+', s):
        return False
    if not re.search(r'[A-Za-z]', s):
        return False

    clean_words = re.sub(r'\[[^\[\]]+\]|\{[^{}]+\}', '', s).strip()
    words = [w for w in clean_words.split() if re.search(r'[A-Za-z]', w)]
    if not words:
        return False

    if len(words) == 1:
        w_clean = re.sub(r'[^a-zA-Z]', '', words[0]).lower()
        return w_clean in ALLOWED_SINGLE_WORDS

    if any(tok in s for tok in ("def ", "class ", "import ", "return ", "lambda ", "kwargs", "args")):
        return False

    return True



def _extract_rpa_archives(renpy_dir):
    """RPA-2.0 ve RPA-3.0 arşivlerini geçici bellek/klasöre açar (oyun dosyalarını bozmaz)."""
    extracted_dir = os.path.join(renpy_dir, "_rpa_extracted_temp")
    for root, _, files in os.walk(renpy_dir):
        for fname in files:
            if not _strip_x_prefix(fname.lower()).endswith(".rpa"):
                continue
            rpa_path = os.path.join(root, fname)
            try:
                with open(rpa_path, "rb") as f:
                    header = f.readline().decode("utf-8", errors="ignore").strip()
                    parts = header.split()
                    if len(parts) < 2:
                        continue
                    index_offset = int(parts[1], 16)
                    key = int(parts[2], 16) if len(parts) >= 3 else 0

                    f.seek(index_offset)
                    index_data = zlib.decompress(f.read())
                    index = pickle.loads(index_data, encoding="latin1")

                    for archive_name, entries in index.items():
                        clean_name = archive_name.replace("\\", "/")
                        low_name = clean_name.lower()
                        if not (low_name.endswith(".rpy") or low_name.endswith(".rpyc")):
                            continue
                        if _should_skip_rpy_path(clean_name):
                            continue

                        out_path = os.path.join(extracted_dir, clean_name)
                        os.makedirs(os.path.dirname(out_path), exist_ok=True)
                        with open(out_path, "wb") as out_f:
                            for entry in entries:
                                offset = entry[0] ^ key
                                length = entry[1] ^ key
                                prefix = entry[2] if len(entry) > 2 else b""
                                if isinstance(prefix, str):
                                    prefix = prefix.encode("latin1")
                                if prefix:
                                    out_f.write(prefix)
                                f.seek(offset)
                                out_f.write(f.read(length))
            except Exception:
                pass
    return extracted_dir


def _extract_strings_from_rpyc(rpyc_path):
    """Ren'Py 6/7/8 RPYC1 ve RPYC2 dosyalarındaki tüm zlib sıkıştırma seviyelerini açar."""
    found = []
    try:
        with open(rpyc_path, "rb") as f:
            raw = f.read()

        chunks = []
        if raw.startswith(b"RENPY RPC2"):
            pos = 10
            while pos + 12 <= len(raw):
                slot, start, length = struct.unpack("<III", raw[pos:pos + 12])
                pos += 12
                if slot == 0:
                    break
                if start + length <= len(raw):
                    try:
                        chunks.append(zlib.decompress(raw[start:start + length]))
                    except Exception:
                        pass

        if not chunks:
            for sig in (b"\x78\x9c", b"\x78\xda", b"\x78\x01", b"\x78\x5e"):
                idx = 0
                while idx < len(raw):
                    pos = raw.find(sig, idx)
                    if pos == -1:
                        break
                    try:
                        chunks.append(zlib.decompress(raw[pos:]))
                    except Exception:
                        pass
                    idx = pos + 2

        for decompressed in chunks:
            # Pickle SHORT_BINUNICODE (\x8c + 1-byte len) ve BINUNICODE (\x8d + 4-byte len) taraması
            i = 0
            n = len(decompressed)
            while i < n:
                op = decompressed[i]
                if op == 0x8C and i + 2 <= n:  # SHORT_BINUNICODE
                    slen = decompressed[i + 1]
                    if i + 2 + slen <= n:
                        s = decompressed[i + 2:i + 2 + slen].decode("utf-8", errors="ignore").strip()
                        if _is_translatable_game_text(s):
                            found.append(s)
                        i += 2 + slen
                        continue
                elif op == 0x8D and i + 5 <= n:  # BINUNICODE
                    slen = struct.unpack("<I", decompressed[i + 1:i + 5])[0]
                    if 0 < slen <= 2000 and i + 5 + slen <= n:
                        s = decompressed[i + 5:i + 5 + slen].decode("utf-8", errors="ignore").strip()
                        if _is_translatable_game_text(s):
                            found.append(s)
                        i += 5 + slen
                        continue
                i += 1

            # Yedek düz metin taraması
            if not found:
                for m in re.findall(rb'[\x20-\x7e]{4,300}', decompressed):
                    s = m.decode("utf-8", errors="ignore").strip()
                    if " " in s and _is_translatable_game_text(s):
                        found.append(s)
    except Exception:
        pass
    return found


def _collect_strings_from_rpy(rpy_path):
    found = []
    try:
        with open(rpy_path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                match = DIALOGUE_RE.match(line)
                if match:
                    text = match.group(2)
                    if _is_translatable_game_text(text):
                        found.append(text)
    except Exception:
        pass
    return found


def _escape_renpy_str(s):
    return (
        s.replace("\\", "\\\\")
         .replace('"', '\\"')
         .replace("\r", "")
         .replace("\n", "\\n")
    )


def process_renpy_game(renpy_dir, translator_fn):
    # Android APK'larda klasör 'assets/x-game' ise dosyalar 'x-' ön eki kullanır
    use_x_prefix = os.path.basename(renpy_dir).startswith("x-")

    # 1. Varsa .rpa arşivlerini geçici olarak aç
    extracted_rpa_dir = _extract_rpa_archives(renpy_dir)

    all_strings = []
    for root, _, files in os.walk(renpy_dir):
        for f in files:
            full_p = os.path.join(root, f)
            rel_p = os.path.relpath(full_p, renpy_dir)
            if _should_skip_rpy_path(rel_p):
                continue

            clean_f = _strip_x_prefix(f.lower())
            if clean_f.endswith(".rpy"):
                all_strings.extend(_collect_strings_from_rpy(full_p))
            elif clean_f.endswith(".rpyc"):
                all_strings.extend(_extract_strings_from_rpyc(full_p))

    # Geçici çıkartılan .rpa dosyalarını APK boyutunu şişirmemek için temizle
    if os.path.exists(extracted_rpa_dir):
        import shutil
        shutil.rmtree(extracted_rpa_dir, ignore_errors=True)

    # Tekrarları temizle
    unique_strings = list(dict.fromkeys(all_strings))

    # Hedef çeviri klasörünü Android x- kuralına uygun oluştur
    if use_x_prefix:
        tl_dir = os.path.join(renpy_dir, "x-tl", "x-turkish")
        init_filename = "x-00_auto_turkish.rpy"
    else:
        tl_dir = os.path.join(renpy_dir, "tl", "turkish")
        init_filename = "00_auto_turkish.rpy"

    os.makedirs(tl_dir, exist_ok=True)
    translated = translator_fn(unique_strings) if unique_strings else []

    init_file = os.path.join(tl_dir, init_filename)
    with open(init_file, "w", encoding="utf-8") as f:
        f.write(
            "init -999 python:\n"
            "    config.default_language = 'turkish'\n"
            "    config.language = 'turkish'\n\n"
            "init 999 python:\n"
            "    try:\n"
            "        renpy.change_language('turkish', force=True)\n"
            "    except Exception:\n"
            "        config.language = 'turkish'\n\n"
            "translate turkish strings:\n"
        )
        written = 0
        for orig, tr in zip(unique_strings, translated):
            if orig and tr and orig.strip() != tr.strip():
                o_esc = _escape_renpy_str(orig)
                t_esc = _escape_renpy_str(tr)
                f.write(f'    old "{o_esc}"\n    new "{t_esc}"\n\n')
                written += 1

        # En az 1 girdi olması için güvenli yedek
        if written == 0:
            f.write('    old "Start"\n    new "Başla"\n')
