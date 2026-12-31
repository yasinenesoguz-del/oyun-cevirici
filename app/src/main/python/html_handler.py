import os
import re
import json
from bs4 import BeautifulSoup

RPG_TEXT_KEYS = {
    "name", "description", "message1", "message2", "message3", "message4",
    "nickname", "profile", "title", "text", "label", "caption", "dialog", "dialogue"
}
NON_TEXT_FILE_NAMES = {
    "package.json", "manifest.json", "tsconfig.json", "project.json",
    "animations.json", "tilesets.json", "weapons.json", "armors.json"
}
SKIP_SCAN_DIRS = {
    ".git", "node_modules", "cache", "caches", "save", "saves",
    "audio", "bgm", "se", "voice", "voices", "movie", "movies",
    "video", "videos", "fonts", "screenshots", "thumbnails",
}

OTHER_LANG_CODES = {
    "ru", "es", "fr", "de", "it", "pt", "ja", "ko", "zh", "zh-cn", "zh-tw",
    "pl", "ar", "id", "vi", "russian", "spanish", "french", "german", "japanese"
}

TYRANO_CHOICE_RE = re.compile(r'(\[(?:glink|link)\b[^\]]*?\btext\s*=\s*")([^"]+)(")', re.IGNORECASE)


def _is_ignored_locale_file(rel_path):
    parts = [p.lower() for p in rel_path.replace("\\", "/").split("/")]
    fname_no_ext = os.path.splitext(parts[-1])[0]
    if any(folder in parts for folder in ("locales", "locale", "lang", "langs", "i18n", "languages")):
        if fname_no_ext in OTHER_LANG_CODES:
            return True
    if fname_no_ext in OTHER_LANG_CODES:
        return True
    return False


def process_html_game(www_dir, translator_fn, progress_cb=None):
    """Translate player-facing HTML/JSON/Tyrano content and report real scan counters."""
    has_tyrano = False
    stats = {
        "files_scanned": 0,
        "text_candidates": 0,
        "html_files": 0,
        "json_files": 0,
        "ks_files": 0,
    }

    def tracked_translator(lines, source_file=""):
        stats["text_candidates"] += len(lines)
        try:
            return translator_fn(lines, source_file=source_file)
        except TypeError as exc:
            if "unexpected keyword" not in str(exc):
                raise
            return translator_fn(lines)

    for root, dirs, files in os.walk(www_dir):
        dirs[:] = [
            d for d in dirs
            if d.lower() not in SKIP_SCAN_DIRS and not d.startswith(".")
        ]
        for file in files:
            full_path = os.path.join(root, file)
            rel_path = os.path.relpath(full_path, www_dir)
            low_name = file.lower()

            if low_name in NON_TEXT_FILE_NAMES or _is_ignored_locale_file(rel_path):
                continue

            if low_name.endswith((".html", ".htm")):
                stats["files_scanned"] += 1
                stats["html_files"] += 1
                _translate_html_file(full_path, tracked_translator, rel_path)
            elif low_name.endswith(".json"):
                stats["files_scanned"] += 1
                stats["json_files"] += 1
                _translate_rpgmaker_json(full_path, tracked_translator, rel_path)
            elif low_name.endswith(".ks"):
                has_tyrano = True
                stats["files_scanned"] += 1
                stats["ks_files"] += 1
                _translate_tyrano_ks_file(full_path, tracked_translator, rel_path)

    stats["unique_file_types"] = sum(
        1 for count in (stats["html_files"], stats["json_files"], stats["ks_files"]) if count
    )
    if progress_cb is not None:
        try:
            progress_cb(stats)
        except Exception:
            pass
    if has_tyrano:
        return "TyranoScript / HTML"
    if stats["html_files"]:
        return "HTML / RPG Maker MV-MZ"
    if stats["json_files"]:
        return "JSON tabanlı görsel roman"
    return "HTML"


def _translate_tyrano_ks_file(file_path, translator_fn, source_file=""):
    with open(file_path, "r", encoding="utf-8", errors="ignore") as f:
        lines = f.readlines()

    to_translate = []
    actions = []

    for idx, line in enumerate(lines):
        stripped = line.strip()
        if not stripped or stripped.startswith((";", "*", "//")):
            continue

        m_choice = TYRANO_CHOICE_RE.search(line)
        if m_choice:
            choice_txt = m_choice.group(2).strip()
            if len(choice_txt) > 1:
                to_translate.append(choice_txt)
                actions.append(("choice", idx, m_choice.start(2), m_choice.end(2)))
            continue

        if stripped.startswith("@") or (stripped.startswith("[") and stripped.endswith("]")):
            continue

        clean_dialogue = re.sub(r'\[[^\]]+\]', '', stripped).strip()
        if len(clean_dialogue) > 1:
            to_translate.append(stripped)
            actions.append(("line", idx, line[:len(line) - len(line.lstrip())]))

    if to_translate:
        try:
            translated = translator_fn(to_translate, source_file=source_file)
        except TypeError as exc:
            if "unexpected keyword" not in str(exc):
                raise
            translated = translator_fn(to_translate)
        for act, tr in zip(actions, translated):
            if act[0] == "choice":
                _, idx, s, e = act
                safe_tr = tr.replace('"', "'")
                lines[idx] = lines[idx][:s] + safe_tr + lines[idx][e:]
            else:
                _, idx, indent = act
                lines[idx] = f"{indent}{tr}\n"

        with open(file_path, "w", encoding="utf-8") as f:
            f.writelines(lines)


def _translate_html_file(file_path, translator_fn, source_file=""):
    with open(file_path, "r", encoding="utf-8", errors="ignore") as f:
        soup = BeautifulSoup(f.read(), "html.parser")

    text_nodes = []
    raw_texts = []

    for element in soup.find_all(string=True):
        if element.parent and element.parent.name in ["script", "style", "meta", "link", "title", "code", "pre", "textarea", "noscript", "svg"]:
            continue
        txt = str(element).strip()
        if len(txt) > 1:
            text_nodes.append(element)
            raw_texts.append(txt)

    if raw_texts:
        try:
            translated = translator_fn(raw_texts, source_file=source_file)
        except TypeError as exc:
            if "unexpected keyword" not in str(exc):
                raise
            translated = translator_fn(raw_texts)
        for node, tr in zip(text_nodes, translated):
            node.replace_with(tr)
        with open(file_path, "w", encoding="utf-8") as f:
            f.write(str(soup))


def _translate_rpgmaker_json(file_path, translator_fn, source_file=""):
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception:
        return

    strings_to_translate = []
    setters = []

    is_flat_locale_dict = (
        isinstance(data, dict)
        and len(data) > 0
        and all(isinstance(v, str) for v in data.values())
    )

    def walk(obj):
        if isinstance(obj, dict):
            code = obj.get("code")
            if code == 401 and "parameters" in obj and obj["parameters"]:
                if isinstance(obj["parameters"][0], str) and obj["parameters"][0].strip():
                    strings_to_translate.append(obj["parameters"][0])
                    setters.append(lambda val, o=obj: o["parameters"].__setitem__(0, val))
            elif code == 102 and "parameters" in obj and obj["parameters"]:
                choices = obj["parameters"][0]
                if isinstance(choices, list):
                    for idx, ch in enumerate(choices):
                        if isinstance(ch, str) and ch.strip():
                            strings_to_translate.append(ch)
                            setters.append(lambda val, c=choices, i=idx: c.__setitem__(i, val))
            for k, v in obj.items():
                if isinstance(v, str) and v.strip():
                    if is_flat_locale_dict or k.lower() in RPG_TEXT_KEYS:
                        if not v.endswith((".png", ".jpg", ".ogg", ".mp3", ".json", ".js", ".css")):
                            strings_to_translate.append(v)
                            setters.append(lambda val, d=obj, key=k: d.__setitem__(key, val))
                else:
                    walk(v)
        elif isinstance(obj, list):
            for item in obj:
                walk(item)

    walk(data)

    if strings_to_translate:
        try:
            translated = translator_fn(strings_to_translate, source_file=source_file)
        except TypeError as exc:
            if "unexpected keyword" not in str(exc):
                raise
            translated = translator_fn(strings_to_translate)
        for setter, tr in zip(setters, translated):
            setter(tr)
        with open(file_path, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
