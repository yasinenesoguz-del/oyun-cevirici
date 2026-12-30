import os
import re
import zlib
import pickle

DIALOGUE_RE = re.compile(r'^(\s*(?:[a-zA-Z0-9_]+\s+)?)"((?:[^"\\]|\\.)*)"\s*$')
IGNORED_TL_LANGS = {
    "spanish", "espanol", "russian", "french", "francais", "german", "deutsch",
    "italian", "italiano", "portuguese", "portugues", "japanese", "korean",
    "chinese", "schinese", "tchinese", "polish", "arabic", "indonesian", "vietnamese"
}


def _should_skip_rpy_path(rel_path):
    parts = [p.lower() for p in rel_path.replace("\\", "/").split("/")]
    if "tl" in parts:
        tl_idx = parts.index("tl")
        if tl_idx + 1 < len(parts):
            lang_folder = parts[tl_idx + 1]
            if lang_folder in IGNORED_TL_LANGS:
                return True
            if lang_folder not in ("english", "turkish", "none"):
                return True
    return False


def process_renpy_game(renpy_dir, translator_fn):
    rpy_files = []
    for root, _, files in os.walk(renpy_dir):
        for f in files:
            if f.endswith(".rpy"):
                full_p = os.path.join(root, f)
                rel_p = os.path.relpath(full_p, renpy_dir)
                if not _should_skip_rpy_path(rel_p):
                    rpy_files.append(full_p)

    if not rpy_files:
        _process_rpyc_strings(renpy_dir, translator_fn)
        return

    for file_path in rpy_files:
        with open(file_path, "r", encoding="utf-8", errors="ignore") as f:
            lines = f.readlines()

        to_translate = []
        indices = []

        for idx, line in enumerate(lines):
            match = DIALOGUE_RE.match(line)
            if match:
                text = match.group(2)
                if (
                    len(text.strip()) > 1
                    and not text.endswith((".png", ".jpg", ".jpeg", ".webp", ".ogg", ".mp3", ".wav", ".rpy", ".rpyc", ".ttf", ".otf"))
                    and not text.startswith(("#", "gui.", "config.", "audio.", "images/"))
                ):
                    to_translate.append(text)
                    indices.append((idx, match.group(1)))

        if to_translate:
            translated = translator_fn(to_translate)
            for (idx, prefix), tr_text in zip(indices, translated):
                safe_tr = tr_text.replace('"', '\\"')
                lines[idx] = f'{prefix}"{safe_tr}"\n'

            with open(file_path, "w", encoding="utf-8") as f:
                f.writelines(lines)


def _extract_strings_from_rpyc(rpyc_path):
    found = []
    try:
        with open(rpyc_path, "rb") as f:
            raw = f.read()
        # RPYC2 header + zlib chunks
        idx = 0
        while idx < len(raw):
            pos = raw.find(b"\x78\x9c", idx)
            if pos == -1:
                break
            try:
                decompressed = zlib.decompress(raw[pos:])
                for m in re.findall(rb'[\x20-\x7e]{4,240}', decompressed):
                    s = m.decode("utf-8", errors="ignore").strip()
                    if " " in s and not s.endswith((".png", ".jpg", ".ogg", ".mp3", ".rpy", ".py")):
                        found.append(s)
            except Exception:
                pass
            idx = pos + 2
    except Exception:
        pass
    return found


def _process_rpyc_strings(renpy_dir, translator_fn):
    tl_dir = os.path.join(renpy_dir, "tl", "turkish")
    os.makedirs(tl_dir, exist_ok=True)

    all_strings = []
    for root, _, files in os.walk(renpy_dir):
        for f in files:
            if f.endswith(".rpyc"):
                all_strings.extend(_extract_strings_from_rpyc(os.path.join(root, f)))

    unique_strings = list(dict.fromkeys(all_strings))
    translated = translator_fn(unique_strings) if unique_strings else []

    init_file = os.path.join(tl_dir, "00_auto_turkish.rpy")
    with open(init_file, "w", encoding="utf-8") as f:
        f.write("init python:\n    config.language = 'turkish'\n\ntranslate turkish strings:\n")
        for orig, tr in zip(unique_strings, translated):
            if orig != tr:
                o_esc = orig.replace('"', '\\"')
                t_esc = tr.replace('"', '\\"')
                f.write(f'    old "{o_esc}"\n    new "{t_esc}"\n\n')
