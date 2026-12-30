import os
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
OTHER_LANG_CODES = {
    "ru", "es", "fr", "de", "it", "pt", "ja", "ko", "zh", "zh-cn", "zh-tw",
    "pl", "ar", "id", "vi", "russian", "spanish", "french", "german", "japanese"
}


def _is_ignored_locale_file(rel_path):
    parts = [p.lower() for p in rel_path.replace("\\", "/").split("/")]
    fname_no_ext = os.path.splitext(parts[-1])[0]
    if any(folder in parts for folder in ("locales", "locale", "lang", "langs", "i18n", "languages")):
        if fname_no_ext in OTHER_LANG_CODES:
            return True
    if fname_no_ext in OTHER_LANG_CODES:
        return True
    return False


def process_html_game(www_dir, translator_fn):
    for root, _, files in os.walk(www_dir):
        for file in files:
            full_path = os.path.join(root, file)
            rel_path = os.path.relpath(full_path, www_dir)
            low_name = file.lower()

            if low_name in NON_TEXT_FILE_NAMES or _is_ignored_locale_file(rel_path):
                continue

            if low_name.endswith((".html", ".htm")):
                _translate_html_file(full_path, translator_fn)
            elif low_name.endswith(".json"):
                _translate_rpgmaker_json(full_path, translator_fn)


def _translate_html_file(file_path, translator_fn):
    with open(file_path, "r", encoding="utf-8", errors="ignore") as f:
        soup = BeautifulSoup(f.read(), "html.parser")

    text_nodes = []
    raw_texts = []

    for element in soup.find_all(string=True):
        if element.parent and element.parent.name in ["script", "style", "meta", "link", "title"]:
            continue
        txt = str(element).strip()
        if len(txt) > 1:
            text_nodes.append(element)
            raw_texts.append(txt)

    if raw_texts:
        translated = translator_fn(raw_texts)
        for node, tr in zip(text_nodes, translated):
            node.replace_with(tr)
        with open(file_path, "w", encoding="utf-8") as f:
            f.write(str(soup))


def _translate_rpgmaker_json(file_path, translator_fn):
    try:
        with open(file_path, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception:
        return

    strings_to_translate = []
    setters = []

    # Düz dil sözlüğü mü kontrol et (ör. {"start": "New Game", "exit": "Quit"})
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
        translated = translator_fn(strings_to_translate)
        for setter, tr in zip(setters, translated):
            setter(tr)
        with open(file_path, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
