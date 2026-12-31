import os
import re
import json
import csv
import io
import ast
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
        "real_translations": 0,
        "html_files": 0,
        "json_files": 0,
        "ks_files": 0,
        "text_files": 0,
    }

    def tracked_translator(lines):
        stats["text_candidates"] += len(lines)
        translated = translator_fn(lines)
        if not isinstance(translated, (list, tuple)) or len(translated) != len(lines):
            raise ValueError(
                f"Çeviri motoru {len(lines)} satır için eşleşen sonuç döndürmedi."
            )
        if any(not isinstance(result, str) or not result.strip() for result in translated):
            raise ValueError("Çeviri motoru boş veya geçersiz metin döndürdü.")
        stats["real_translations"] += sum(
            1 for original, result in zip(lines, translated)
            if result.strip().casefold() != str(original).strip().casefold()
        )
        return list(translated)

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
                _translate_html_file(full_path, tracked_translator)
            elif low_name.endswith(".json"):
                stats["files_scanned"] += 1
                stats["json_files"] += 1
                _translate_rpgmaker_json(full_path, tracked_translator)
            elif low_name.endswith(".ks"):
                has_tyrano = True
                stats["files_scanned"] += 1
                stats["ks_files"] += 1
                _translate_tyrano_ks_file(full_path, tracked_translator)
            elif low_name.endswith((".txt", ".csv", ".properties", ".po")):
                stats["files_scanned"] += 1
                stats["text_files"] += 1
                _translate_plain_text_file(full_path, tracked_translator)

    stats["unique_file_types"] = sum(
        1 for count in (stats["html_files"], stats["json_files"], stats["ks_files"], stats["text_files"]) if count
    )
    if progress_cb is not None:
        try:
            progress_cb(stats)
        except Exception:
            pass
    if stats["text_candidates"] == 0:
        raise ValueError(
            "Desteklenen metin dosyaları bulundu ancak çevrilebilir oyun metni çıkarılamadı; işlem başarı sayılmadı."
        )
    if stats["real_translations"] == 0:
        raise ValueError(
            "Gerçek Türkçe çeviri üretilmedi. Kaynak metinler çevrilmedi; sahte veya boş başarı durduruldu."
        )
    if has_tyrano:
        return "TyranoScript / HTML"
    if stats["html_files"]:
        return "HTML / RPG Maker MV-MZ"
    if stats["json_files"]:
        return "JSON tabanlı görsel roman"
    if stats["text_files"]:
        return "Unity / metin / CSV"
    return "HTML"


def _translate_plain_text_file(file_path, translator_fn):
    """Translate locale-like plain text while preserving comments and key/value syntax."""
    low_name = os.path.basename(file_path).lower()
    if low_name.endswith(".po"):
        _translate_po_file(file_path, translator_fn)
        return
    try:
        with open(file_path, "r", encoding="utf-8", errors="ignore") as handle:
            source = handle.read()
    except OSError:
        return

    if low_name.endswith(".csv"):
        try:
            sample = source[:4096]
            dialect = csv.Sniffer().sniff(sample) if ("," in sample or ";" in sample) else csv.excel
            rows = list(csv.reader(io.StringIO(source), dialect))
        except csv.Error:
            return
        strings = []
        positions = []
        for row_index, row in enumerate(rows):
            for column_index, value in enumerate(row):
                if row_index == 0 or column_index == 0:
                    continue
                stripped = value.strip()
                if len(stripped) > 1 and not re.fullmatch(r"[\d\s\W_]+", stripped):
                    strings.append(stripped)
                    positions.append((row_index, column_index))
        if strings:
            translated = translator_fn(strings)
            for (row_index, column_index), value in zip(positions, translated):
                if isinstance(value, str) and value.strip():
                    rows[row_index][column_index] = value
            with open(file_path, "w", encoding="utf-8", newline="") as handle:
                csv.writer(handle, dialect).writerows(rows)
        return

    lines = source.splitlines(keepends=True)
    strings = []
    line_indexes = []
    prefixes = []
    for index, line in enumerate(lines):
        body = line.rstrip("\r\n")
        ending = line[len(body):]
        stripped = body.strip()
        if not stripped or stripped.startswith(("#", ";", "//")):
            continue
        prefix = ""
        candidate = stripped
        if low_name.endswith(".properties") and "=" in candidate:
            prefix, candidate = candidate.split("=", 1)
            prefix += "="
            candidate = candidate.strip()
        if low_name.endswith(".txt") and not re.search(r"[A-Za-z]{3}", candidate):
            continue
        if low_name.endswith(".txt") and (
            re.search(r"(?:^|[/\\\\])[^/\\\\]*\.(?:png|jpg|json|xml|css|js|py|apk|so)\b", candidate, re.IGNORECASE)
            or re.search(r"\b[A-Za-z_][A-Za-z0-9]*_[A-Za-z0-9_]+\b", candidate)
            or "/" in candidate
            or "\\" in candidate
            or "://" in candidate
            or re.fullmatch(r"[A-Za-z0-9_.-]+", candidate)
        ):
            continue
        if len(candidate) > 1:
            strings.append(candidate)
            line_indexes.append(index)
            prefixes.append((prefix, ending))

    if strings:
        translated = translator_fn(strings)
        for index, value, (prefix, ending) in zip(line_indexes, translated, prefixes):
            if isinstance(value, str) and value.strip():
                leading = lines[index][:len(lines[index]) - len(lines[index].lstrip())]
                lines[index] = leading + prefix + value.strip() + ending
        with open(file_path, "w", encoding="utf-8", newline="") as handle:
            handle.writelines(lines)


def _translate_po_file(file_path, translator_fn):
    """Translate singular gettext entries from msgid into empty/source-identical msgstr fields."""
    try:
        with open(file_path, "r", encoding="utf-8", errors="strict", newline="") as handle:
            lines = handle.readlines()
    except (OSError, UnicodeError) as exc:
        raise ValueError(f"PO dosyası okunamadı: {os.path.basename(file_path)}") from exc

    entries = []
    current = []
    for index, line in enumerate(lines):
        if line.strip():
            current.append(index)
        elif current:
            entries.append(current)
            current = []
    if current:
        entries.append(current)

    directive = re.compile(
        r'^\s*(msgid_plural|msgid|msgstr(?:\[\d+\])?)\s+("(?:[^"\\]|\\.)*")\s*$'
    )
    continuation = re.compile(r'^\s*("(?:[^"\\]|\\.)*")\s*$')
    translatable = []
    target_fields = []

    for indexes in entries:
        fields = {}
        active = None
        for index in indexes:
            body = lines[index].rstrip("\r\n")
            match = directive.match(body)
            if match:
                try:
                    value = ast.literal_eval(match.group(2))
                except (SyntaxError, ValueError):
                    active = None
                    continue
                field = match.group(1)
                fields[field] = {
                    "value": value,
                    "line": index,
                    "indent": body[:len(body) - len(body.lstrip())],
                    "continued": [],
                }
                active = field
                continue
            match = continuation.match(body)
            if match and active in fields:
                try:
                    fields[active]["value"] += ast.literal_eval(match.group(1))
                    fields[active]["continued"].append(index)
                except (SyntaxError, ValueError):
                    active = None
            else:
                active = None

        source = fields.get("msgid")
        target = fields.get("msgstr")
        if (
            source is None
            or target is None
            or not source["value"]
            or "msgid_plural" in fields
            or target["value"] not in ("", source["value"])
        ):
            continue
        translatable.append(source["value"])
        target_fields.append(target)

    if not translatable:
        return
    translated = translator_fn(translatable)
    if not isinstance(translated, (list, tuple)) or len(translated) != len(translatable):
        raise ValueError("Çeviri motoru PO metinleri için eşleşen sonuç döndürmedi.")

    changed = False
    remove_lines = set()
    for source, target, result in zip(translatable, target_fields, translated):
        if not isinstance(result, str) or not result.strip():
            raise ValueError("Çeviri motoru PO girdisi için boş veya geçersiz çıktı döndürdü.")
        if result.strip().casefold() == source.strip().casefold():
            continue
        old_line = lines[target["line"]]
        ending = old_line[len(old_line.rstrip("\r\n")):]
        lines[target["line"]] = (
            target["indent"] + "msgstr " + json.dumps(result.strip(), ensure_ascii=False) + ending
        )
        remove_lines.update(target["continued"])
        changed = True
    if changed:
        with open(file_path, "w", encoding="utf-8", newline="") as handle:
            handle.writelines(line for index, line in enumerate(lines) if index not in remove_lines)


def _translate_tyrano_ks_file(file_path, translator_fn):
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


def _translate_html_file(file_path, translator_fn):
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
