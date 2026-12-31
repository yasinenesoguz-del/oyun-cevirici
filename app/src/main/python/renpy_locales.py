"""Read translation nodes as data. Never import or execute pickle globals."""
import os
import pickletools
import re
import struct
import zlib

LOCALES = ("en_us", "english", "en", "en_gb")
LIMIT = 32 * 1024 * 1024


class Node:
    def __init__(self, kind):
        self.kind = kind
        self.fields = {}


def nodes(data):
    stack, marks, memo, objects = [], [], {}, []
    for count, (op, value, _) in enumerate(pickletools.genops(data)):
        if count > 2000000 or len(objects) > 100000:
            raise ValueError("RPYC işlem sınırı")
        name = op.name
        if name in ("PROTO", "FRAME"):
            continue
        if name == "STOP":
            return objects
        if name in ("BINUNICODE", "SHORT_BINUNICODE", "BINUNICODE8", "UNICODE",
                    "BININT", "BININT1", "BININT2", "LONG1", "LONG4", "BINFLOAT",
                    "BINBYTES", "SHORT_BINBYTES", "NONE", "GLOBAL"):
            stack.append(value)
        elif name in ("NEWTRUE", "NEWFALSE"):
            stack.append(name == "NEWTRUE")
        elif name == "STACK_GLOBAL":
            symbol = stack.pop()
            stack.append(stack.pop() + " " + symbol)
        elif name in ("BINPUT", "LONG_BINPUT", "MEMOIZE"):
            memo[len(memo) if value is None else value] = stack[-1]
        elif name in ("BINGET", "LONG_BINGET"):
            stack.append(memo[value])
        elif name == "MARK":
            marks.append(len(stack))
        elif name in ("EMPTY_DICT", "EMPTY_LIST", "EMPTY_TUPLE"):
            stack.append({"EMPTY_DICT": {}, "EMPTY_LIST": [], "EMPTY_TUPLE": ()}[name])
        elif name in ("TUPLE1", "TUPLE2", "TUPLE3"):
            n = int(name[-1])
            stack[-n:] = [tuple(stack[-n:])]
        elif name in ("TUPLE", "SETITEMS", "APPENDS"):
            pos = marks.pop()
            items = stack[pos:]
            del stack[pos:]
            if name == "TUPLE":
                stack.append(tuple(items))
            elif name == "APPENDS":
                stack[-1].extend(items)
            else:
                stack[-1].update(zip(items[::2], items[1::2]))
        elif name == "APPEND":
            item = stack.pop()
            stack[-1].append(item)
        elif name == "SETITEM":
            item, key = stack.pop(), stack.pop()
            stack[-1][key] = item
        elif name in ("NEWOBJ", "REDUCE"):
            stack.pop()  # discard constructor arguments, never call a callable
            kind = stack.pop()
            if kind in ("collections defaultdict", "collections OrderedDict"):
                stack.append({})
            else:
                obj = Node(kind)
                objects.append(obj)
                stack.append(obj)
        elif name == "BUILD":
            state = stack.pop()
            for fields in state if isinstance(state, tuple) else (state,):
                if isinstance(fields, dict):
                    stack[-1].fields.update(fields)
        else:
            raise ValueError("Desteklenmeyen RPYC alanı: " + name)
    raise ValueError("Eksik RPYC")


def read_nodes(path):
    with open(path, "rb") as stream:
        raw = stream.read(LIMIT + 1)
    if len(raw) > LIMIT:
        raise ValueError("RPYC boyut sınırı")
    if raw.startswith(b"RENPY RPC2"):
        for offset in range(10, min(len(raw) - 11, 130), 12):
            slot, start, length = struct.unpack_from("<III", raw, offset)
            if slot == 1:
                raw = raw[start:start + length]
                break
            if not slot:
                break
    decoder = zlib.decompressobj()
    data = decoder.decompress(raw, LIMIT)
    if not decoder.eof:
        raise ValueError("Eksik veya büyük RPYC")
    return nodes(data)


def collect(roots):
    """Select one full English locale, preserving original UI keys and Say order."""
    groups = {}
    for root in roots:
        for folder, dirs, names in os.walk(root):
            dirs[:] = sorted(d for d in dirs if not d.startswith("_"))
            relative = os.path.relpath(folder, root).replace(os.sep, "/")
            parts = [p.lower().removeprefix("x-") for p in relative.split("/")]
            if len(parts) < 2 or parts[0] != "tl" or parts[1] not in LOCALES:
                continue
            for name in sorted(names):
                if not name.lower().endswith(".rpyc"):
                    continue
                groups.setdefault(parts[1], []).append((root, os.path.join(folder, name)))
    for lang in LOCALES:
        blocks, labels, origins = {}, {}, {}
        for root, path in groups.get(lang, []):
            relative = os.path.relpath(path, root).replace(os.sep, "/")
            try:
                objects = read_nodes(path)
            except (ValueError, KeyError, TypeError, IndexError, AttributeError, zlib.error) as exc:
                raise ValueError("RPYC dil dosyası okunamadı: " + relative) from exc
            for node in objects:
                fields = node.fields
                if fields.get("language") != lang:
                    continue
                if node.kind == "renpy.ast TranslateString":
                    old, new = fields.get("old"), fields.get("new")
                    if isinstance(old, str) and isinstance(new, str) and old and new:
                        labels.setdefault(old, new)
                        origins.setdefault(new, relative)
                elif node.kind == "renpy.ast Translate":
                    key = fields.get("identifier")
                    if not isinstance(key, str) or not re.fullmatch(r"[a-zA-Z_]\w*", key):
                        raise ValueError("Geçersiz Ren'Py çeviri kimliği")
                    lines = []
                    for say in fields.get("block", []):
                        if not isinstance(say, Node) or say.kind != "renpy.ast Say":
                            break
                        data = say.fields
                        who, what = data.get("who") or "", data.get("what")
                        if (not isinstance(what, str) or not isinstance(who, str)
                                or (who and not re.fullmatch(r"[a-zA-Z_]\w*", who))
                                or any(data.get(k) for k in ("attributes", "temporary_attributes",
                                                             "with_", "arguments"))):
                            break
                        lines.append((who, what, data.get("interact", True)))
                        origins.setdefault(what, relative)
                    else:
                        if lines:
                            blocks[key] = lines
                        continue
                    raise ValueError("Desteklenmeyen Ren'Py diyalog yapısı: " + key)
        if blocks:
            return lang, blocks, labels, origins
    return None


def render(locale, translate, escape, stats, progress):
    lang, blocks, labels, origins = locale
    sources = [s for s in origins if s.strip()]
    stats.update(files_scanned=len(set(origins.values())), unique_accepted=len(sources),
                 total_candidates=len(labels) + sum(map(len, blocks.values())),
                 source_files=origins)
    if progress:
        progress(stats)
    results = translate(sources)
    if len(results) != len(sources):
        raise ValueError("Eksik Ren'Py çıktısı")
    targets = {s: s for s in origins}
    targets.update(zip(sources, results))
    # Never introduce new Ren'Py interpolation or formatting directives.
    for src, dst in targets.items():
        pattern = r"\[[^\]]*\]|\{[^}]*\}|[\[\]{}]"
        if re.findall(pattern, src) != re.findall(pattern, dst):
            targets[src] = src

    def changed(src):
        dst = targets[src]
        def normalized(value):
            return "".join(c for c in value.casefold() if c.isalnum())
        return bool(normalized(dst)) and normalized(src) != normalized(dst)

    translated = sum(changed(src) for lines in blocks.values() for _, src, _ in lines)
    if not translated:
        raise ValueError("Hiçbir senaryo diyaloğu çevrilmedi. Menü değişiklikleri yeterli değil.")
    # Keep the original action and all other language choices intact.
    output = [
        "init 999 python:",
        "    config.language = 'turkish'",
        "    _game_translate_language = Language",
        "    def _game_translate_select(language, *args, **kwargs):",
        f"        return _game_translate_language('turkish' if language == '{lang}' else language, *args, **kwargs)",
        "    Language = _game_translate_select",
        "",
    ]
    for key, lines in blocks.items():
        output.append(f"translate turkish {key}:")
        for who, source, interact in lines:
            target = targets[source] if changed(source) else source
            prefix = who + " " if who else ""
            suffix = "" if interact else " nointeract"
            output.append(f'    {prefix}"{escape(target)}"{suffix}')
        output.append("")
    strings = []
    for old, new in labels.items():
        target = "Türkçe" if new == "English" else targets[new]
        if target and target != old and (changed(new) or new == "English"):
            strings.extend([f'    old "{escape(old)}"', f'    new "{escape(target)}"', ""])
    if strings:
        output.extend(["translate turkish strings:", *strings])
    stats.update(dialogue_total=sum(map(len, blocks.values())), dialogue_changed=translated,
                 written_translations=translated + len(strings) // 3)
    return "\n".join(output)
