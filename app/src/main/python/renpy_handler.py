import os
import re

DIALOGUE_RE = re.compile(r'^(\s*(?:[a-zA-Z0-9_]+\s+)?)"((?:[^"\\]|\\.)*)"\s*$')

def process_renpy_game(renpy_dir, translator_fn):
    rpy_files = []
    for root, _, files in os.walk(renpy_dir):
        for f in files:
            if f.endswith(".rpy"):
                rpy_files.append(os.path.join(root, f))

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
                if len(text.strip()) > 1 and not text.endswith((".png", ".jpg", ".ogg", ".mp3", ".rpy")):
                    to_translate.append(text)
                    indices.append((idx, match.group(1)))

        if to_translate:
            translated = translator_fn(to_translate)
            for (idx, prefix), tr_text in zip(indices, translated):
                safe_tr = tr_text.replace('"', '\\"')
                lines[idx] = f'{prefix}"{safe_tr}"\n'

            with open(file_path, "w", encoding="utf-8") as f:
                f.writelines(lines)

def _process_rpyc_strings(renpy_dir, translator_fn):
    tl_dir = os.path.join(renpy_dir, "tl", "turkish")
    os.makedirs(tl_dir, exist_ok=True)
    init_file = os.path.join(tl_dir, "00_auto_turkish.rpy")
    with open(init_file, "w", encoding="utf-8") as f:
        f.write("init python:\n    config.language = 'turkish'\n")
