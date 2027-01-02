import os
import renpy_locales
import renpy_compiled
import renpy_fonts
import re
import zlib
import struct
import pickle
import codecs
import io
import pickletools
from pathlib import PurePosixPath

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
    """Dahili Ren'Py ve üretilmiş sistem yollarını çeviri havuzundan çıkarır."""
    normalized = rel_path.replace("\\", "/").strip("/")
    parts = [_strip_x_prefix(p.lower()) for p in normalized.split("/") if p]
    if not parts or parts[-1] in ("00_auto_turkish.rpy", "00_auto_turkish.rpyc"):
        return True
    if any(part in ("common", "renpy") or part.startswith("_") for part in parts):
        return True
    if "tl" in parts:
        tl_idx = parts.index("tl")
        if tl_idx + 1 < len(parts):
            lang_folder = parts[tl_idx + 1].replace("-", "_")
            if lang_folder in IGNORED_TL_LANGS:
                return True
            if lang_folder not in (*renpy_locales.LOCALES, "turkish", "none"):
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


def _is_clean_dialogue(text):
    """Doğal dil diyaloglarını tutar; kod, değişken ve motor metinlerini eler."""
    if not isinstance(text, str):
        return False
    s = text.strip()
    if len(s) < 2 or len(s) > 420:
        return False
    if any(ord(ch) < 32 and ch not in "\t\r\n" for ch in s):
        return False
    low = s.lower()
    if low.endswith(SKIP_EXTS) or low.startswith(SKIP_PREFIXES):
        return False
    if "/" in s or "\\" in s or "=" in s or "::" in s or "://" in s:
        return False
    if CODE_PATTERNS.match(s) or re.fullmatch(r"[\d\s\W_]+", s):
        return False

    visible = re.sub(r"\{[^{}]*\}|\[[^\[\]]*\]", " ", s)
    visible = re.sub(r"<[^<>]{1,40}>", " ", visible).strip()
    if not re.search(r"[A-Za-z]", visible):
        return False
    if re.match(
        r"^(?:def|class|import|from|lambda|return|yield|global|nonlocal|"
        r"init|label|screen|transform|translate|define|default|python|"
        r"jump|call|menu|play|show|hide|image|style|key|use)\b",
        visible, flags=re.IGNORECASE,
    ):
        return False
    if re.search(r"\b(?:renpy|store|config|persistent|gui|audio|style)\.[A-Za-z_]", low):
        return False
    if re.search(r"\b(?:kwargs|args|self|None|True|False)\b", visible):
        return False

    words = re.findall(r"[A-Za-z_][A-Za-z0-9_']*", visible)
    if not words:
        return False
    if len(words) == 1:
        word = re.sub(r"[^A-Za-z]", "", words[0]).lower()
        return word in ALLOWED_SINGLE_WORDS

    identifiers = [
        w for w in words
        if "_" in w or (re.search(r"[a-z][A-Z]", w) and len(w) > 3)
        or w.startswith("__")
    ]
    if len(identifiers) >= max(1, (len(words) + 1) // 2):
        return False
    if re.fullmatch(r"[A-Za-z_][A-Za-z0-9_.]*\s*\([^)]*\)", visible):
        return False
    return True


def _is_translatable_game_text(text):
    return _is_clean_dialogue(text)


class _RestrictedUnpickler(pickle.Unpickler):
    """RPA indeksinin temel veri tiplerini okur; global sınıf/fonksiyon yüklemez."""
    def find_class(self, module, name):
        raise pickle.UnpicklingError("RPA indeksinde global nesne yüklenemez")


def _safe_archive_member(name):
    if isinstance(name, bytes):
        name = name.decode("latin1", errors="ignore")
    if not isinstance(name, str):
        return None
    normalized = name.replace("\\", "/")
    path = PurePosixPath(normalized)
    if path.is_absolute() or any(part in ("", ".", "..") for part in path.parts):
        return None
    if not (normalized.lower().endswith(".rpy") or normalized.lower().endswith(".rpyc")):
        return None
    if _should_skip_rpy_path(normalized):
        return None
    return str(path)


def _extract_rpa_archives(renpy_dir):
    """RPA indeksini güvenli unpickler ile okur ve yalnızca güvenli script yollarını açar."""
    extracted_dir = os.path.join(renpy_dir, "_rpa_extracted_temp")
    os.makedirs(extracted_dir, exist_ok=True)
    for root, dirs, files in os.walk(renpy_dir):
        dirs[:] = [d for d in dirs if d != "_rpa_extracted_temp" and not d.startswith("_")]
        for fname in files:
            if not _strip_x_prefix(fname.lower()).endswith(".rpa"):
                continue
            rpa_path = os.path.join(root, fname)
            try:
                with open(rpa_path, "rb") as f:
                    header = f.readline().decode("utf-8", errors="ignore").strip()
                    parts = header.split()
                    if len(parts) < 2 or not parts[0].startswith("RPA-"):
                        continue
                    index_offset = int(parts[1], 16)
                    key = int(parts[2], 16) if len(parts) >= 3 else 0
                    f.seek(0, os.SEEK_END)
                    archive_size = f.tell()
                    if index_offset < 0 or index_offset >= archive_size:
                        continue
                    f.seek(index_offset)
                    index_data = zlib.decompress(f.read())
                    index = _RestrictedUnpickler(io.BytesIO(index_data), encoding="latin1").load()
                    if not isinstance(index, dict):
                        continue
                    for archive_name, entries in index.items():
                        safe_name = _safe_archive_member(archive_name)
                        if not safe_name or not isinstance(entries, (list, tuple)):
                            continue
                        out_path = os.path.abspath(os.path.join(extracted_dir, *safe_name.split("/")))
                        if os.path.commonpath((os.path.abspath(extracted_dir), out_path)) != os.path.abspath(extracted_dir):
                            continue
                        os.makedirs(os.path.dirname(out_path), exist_ok=True)
                        with open(out_path, "wb") as out_f:
                            for entry in entries:
                                if not isinstance(entry, (list, tuple)) or len(entry) < 2:
                                    continue
                                try:
                                    offset, length = int(entry[0]) ^ key, int(entry[1]) ^ key
                                except (TypeError, ValueError):
                                    continue
                                if offset < 0 or length < 0 or offset + length > index_offset:
                                    continue
                                prefix = entry[2] if len(entry) > 2 else b""
                                if isinstance(prefix, str):
                                    prefix = prefix.encode("latin1", errors="ignore")
                                if not isinstance(prefix, bytes):
                                    continue
                                f.seek(offset)
                                payload = f.read(length)
                                if len(payload) != length:
                                    continue
                                out_f.write(prefix)
                                out_f.write(payload)
            except Exception:
                continue
    return extracted_dir


def _extract_strings_from_rpyc(rpyc_path, stats=None):
    """RPYC sıkıştırılmış pickle akışlarındaki metin opcode'larını güvenli okur."""
    found = []
    if stats is None:
        stats = {}
    # Callers may pass a shared/partial statistics dictionary.
    stats.setdefault("rpyc_opcodes", 0)
    stats.setdefault("rpyc_text_candidates", 0)
    stats.setdefault("rpyc_accepted", 0)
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
                if start + length <= len(raw) and length > 0:
                    try:
                        chunks.append(zlib.decompress(raw[start:start + length]))
                    except zlib.error:
                        continue
        if not chunks:
            for sig in (b"\x78\x9c", b"\x78\xda", b"\x78\x01", b"\x78\x5e"):
                idx = 0
                while idx < len(raw):
                    pos = raw.find(sig, idx)
                    if pos < 0:
                        break
                    try:
                        chunks.append(zlib.decompress(raw[pos:]))
                    except zlib.error:
                        pass
                    idx = pos + 2

        text_opcodes = {
            "UNICODE", "STRING", "BINSTRING", "SHORT_BINSTRING",
            "BINUNICODE", "SHORT_BINUNICODE", "BINUNICODE8",
        }
        seen = set()
        for decompressed in chunks:
            try:
                for opcode, argument, _position in pickletools.genops(decompressed):
                    stats["rpyc_opcodes"] += 1
                    if opcode.name not in text_opcodes:
                        continue
                    if isinstance(argument, bytes):
                        try:
                            candidate = argument.decode("utf-8")
                        except UnicodeDecodeError:
                            continue
                    elif isinstance(argument, str):
                        candidate = argument
                    else:
                        continue
                    candidate = candidate.strip()
                    if not candidate:
                        continue
                    stats["rpyc_text_candidates"] += 1
                    if _is_clean_dialogue(candidate) and candidate not in seen:
                        seen.add(candidate)
                        found.append(candidate)
                        stats["rpyc_accepted"] += 1
            except (ValueError, TypeError, UnicodeError, pickle.UnpicklingError):
                continue
    except (OSError, ValueError):
        pass
    return found


def _collect_strings_from_rpy(rpy_path, stats=None):
    found = []
    if stats is None:
        stats = {"rpy_candidates": 0, "rpy_accepted": 0}
    try:
        with open(rpy_path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                match = DIALOGUE_RE.match(line)
                if match:
                    text = match.group(2)
                    stats["rpy_candidates"] += 1
                    if _is_clean_dialogue(text):
                        found.append(text)
                        stats["rpy_accepted"] += 1
    except OSError:
        pass
    return found


def _escape_renpy_str(s):
    return (
        s.replace("\\", "\\\\")
         .replace('"', '\\"')
         .replace("\r", "")
         .replace("\n", "\\n")
    )


def process_renpy_game(renpy_dir, translator_fn, progress_cb=None, activation="auto"):
    """Ren'Py scriptlerini filtreler, çevirir ve yama dosyasını üretir."""
    use_x_prefix = os.path.basename(renpy_dir).startswith("x-")
    extracted_rpa_dir = _extract_rpa_archives(renpy_dir)
    all_strings = []
    stats = {
        "files_scanned": 0, "rpy_candidates": 0, "rpy_accepted": 0,
        "rpyc_opcodes": 0, "rpyc_text_candidates": 0, "rpyc_accepted": 0,
    }

    source_roots = [renpy_dir]
    if os.path.isdir(extracted_rpa_dir):
        source_roots.append(extracted_rpa_dir)
    if use_x_prefix:
        tl_dir = os.path.join(renpy_dir, "x-tl", "x-turkish")
        init_filename = "x-00_auto_turkish.rpy"
    else:
        tl_dir = os.path.join(renpy_dir, "tl", "turkish")
        init_filename = "00_auto_turkish.rpy"
    os.makedirs(tl_dir, exist_ok=True)
    names = set()
    stats["characters"] = names
    base = {}
    for source_root in source_roots:
        for folder, dirs, files in os.walk(source_root):
            dirs[:] = [d for d in dirs if not d.startswith("_") and _strip_x_prefix(d) not in ("tl","renpy","common","cache")]
            for name in sorted(files):
                path = os.path.join(folder, name)
                rel = os.path.relpath(path, source_root)
                if not name.endswith(".rpyc") or _should_skip_rpy_path(rel):
                    continue
                try:
                    base[path] = renpy_locales.base_texts(path, names)
                except (ValueError, KeyError, TypeError, IndexError, AttributeError, zlib.error, struct.error):
                    continue  # retain legacy opcode reader for other layouts
    plain = renpy_fonts.needs_plain_text(renpy_dir, stats)

    def translate_for_game(lines):
        # Apply the fallback after the translator has stored the original translation.
        outputs = translator_fn(lines)
        if not isinstance(outputs, (list, tuple)) or len(outputs) != len(lines):
            raise ValueError("Ren'Py çeviri motoru metin sayısıyla eşleşmeyen sonuç döndürdü.")
        if not plain:
            return outputs
        return [renpy_fonts.plain_text(dst) if dst and dst != src else dst
                for src, dst in zip(lines, outputs)]

    locale = renpy_locales.collect(source_roots)
    if locale:
        try:
            replacements = {}
            content = renpy_locales.render(locale, translate_for_game, _escape_renpy_str, stats,
                                           progress_cb, activation, replacements)
            language = "turkish"
            if replacements:
                lang = locale[0]
                verified = renpy_compiled.patch_locale(renpy_dir, lang, replacements)
                stats["verified_compiled"] = verified
                if verified:
                    # Use the game's own language action only if all changed lines
                    # are covered. Otherwise keep the standalone Turkish fallback.
                    required = {path.replace(os.sep, "/") for src, path in locale[3].items()
                                if src in replacements}
                    if required.issubset(verified):
                        language = lang
                        body = content[content.index("translate turkish "):]
                        content = f"init 999 python:\n    config.language = '{lang}'\n\n" + body
                        stats["activation"] = f"{lang} → Türkçe"
                    stats["activation"] += f" · {len(verified)} derlenmiş dil dosyası güncellendi"
            destination = os.path.join(tl_dir, init_filename)
            with open(destination, "w", encoding="utf-8") as out:
                out.write(content)
            with open(destination, encoding="utf-8") as saved:
                renpy_locales.validate(saved.read(), locale[1], language)
            return stats
        finally:
            if os.path.isdir(extracted_rpa_dir):
                import shutil
                shutil.rmtree(extracted_rpa_dir, ignore_errors=True)
    for source_root in source_roots:
        for root, dirs, files in os.walk(source_root):
            dirs[:] = [
                d for d in dirs
                if not d.startswith("_") and d.lower() not in ("common", "renpy")
            ]
            for filename in files:
                rel_path = os.path.relpath(os.path.join(root, filename), source_root)
                if _should_skip_rpy_path(rel_path):
                    continue
                clean_name = _strip_x_prefix(filename.lower())
                full_path = os.path.join(root, filename)
                if clean_name.endswith(".rpy"):
                    stats["files_scanned"] += 1
                    all_strings.extend(_collect_strings_from_rpy(full_path, stats))
                elif clean_name.endswith(".rpyc"):
                    stats["files_scanned"] += 1
                    if full_path in base:
                        rows = base[full_path]
                        stats["rpyc_text_candidates"] += len(rows)
                        for row in rows:
                            if row.strip():
                                stats["rpyc_accepted"] += 1
                                stats.setdefault("source_files", {}).setdefault(row, rel_path)
                                all_strings.append(row)
                    else:
                        all_strings.extend(_extract_strings_from_rpyc(full_path, stats))

    if os.path.exists(extracted_rpa_dir):
        import shutil
        shutil.rmtree(extracted_rpa_dir, ignore_errors=True)

    unique_strings = list(dict.fromkeys(all_strings))
    stats["unique_accepted"] = len(unique_strings)
    stats["total_candidates"] = stats["rpy_candidates"] + stats["rpyc_text_candidates"]
    if progress_cb is not None:
        try:
            progress_cb(stats)
        except Exception:
            pass

    translated = translate_for_game(unique_strings) if unique_strings else []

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
        for original, translated_text in zip(unique_strings, translated):
            if original and translated_text and "".join(original.split()).casefold() != "".join(translated_text.split()).casefold():
                f.write(
                    f'    old "{_escape_renpy_str(original)}"\n'
                    f'    new "{_escape_renpy_str(translated_text)}"\n\n'
                )
                written += 1
    stats["written_translations"] = written
    if written == 0:
        try:
            os.unlink(init_file)
        except OSError:
            pass
        raise ValueError(
            "Ren'Py için gerçek Türkçe çeviri üretilemedi. "
            "Kaynak metinler aynı kaldı; sahte başarı veya örnek Start çevirisi yazılmadı."
        )
    return stats

