"""Read translation nodes as data. Never import or execute pickle globals."""
import io
import os
import pickletools
import re
import struct
import zlib

LOCALES = ("en_us", "english", "en", "en_gb", "en_uk", "en_ca", "en_au")
LIMIT = 32 * 1024 * 1024


class Node:
    def __init__(self, kind):
        self.kind = kind
        self.fields = {}
        self.args = ()
        self.state = ()


class LocatedText(str):
    """Location of a Unicode literal or memo read, only while patching RPC2."""
    def __new__(cls, text, start, end):
        obj = super().__new__(cls, text)
        obj.start, obj.end = start, end
        return obj


def nodes(data, locate=False):
    stack, marks, memo, objects = [], [], {}, []
    stream = io.BytesIO(data)
    for count, (op, value, offset) in enumerate(pickletools.genops(stream)):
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
            if locate and name == "BINUNICODE":
                value = LocatedText(value, offset, stream.tell())
            stack.append(value)
        elif name == "POP":
            stack.pop()
        elif name in ("NEWTRUE", "NEWFALSE"):
            stack.append(name == "NEWTRUE")
        elif name == "STACK_GLOBAL":
            symbol = stack.pop()
            stack.append(stack.pop() + " " + symbol)
        elif name in ("BINPUT", "LONG_BINPUT", "MEMOIZE"):
            memo[len(memo) if value is None else value] = stack[-1]
        elif name in ("BINGET", "LONG_BINGET"):
            item = memo[value]
            if locate and isinstance(item, LocatedText):
                item = LocatedText(item, offset, stream.tell())
            stack.append(item)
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
        elif name == "EMPTY_SET":
            stack.append([])
        elif name in ("ADDITEMS", "FROZENSET", "LIST", "DICT"):
            pos = marks.pop()
            items = stack[pos:]
            del stack[pos:]
            if name == "ADDITEMS":
                stack[-1].extend(items)
            elif name == "DICT":
                stack.append(dict(zip(items[::2], items[1::2])))
            else:
                stack.append(items)
        elif name == "APPEND":
            item = stack.pop()
            stack[-1].append(item)
        elif name == "SETITEM":
            item, key = stack.pop(), stack.pop()
            stack[-1][key] = item
        elif name in ("NEWOBJ", "REDUCE"):
            args = stack.pop()  # retain data only, never call a callable
            kind = stack.pop()
            if kind in ("renpy.revertable RevertableList", "renpy.python RevertableList"):
                stack.append([])
            elif kind in ("renpy.revertable RevertableDict", "renpy.python RevertableDict",
                          "collections defaultdict", "collections OrderedDict"):
                stack.append({})
            else:
                obj = Node(kind)
                obj.args = args
                objects.append(obj)
                stack.append(obj)
        elif name == "BUILD":
            state = stack.pop()
            if not isinstance(stack[-1], Node):
                continue
            stack[-1].state = state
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
            if len(parts) < 2 or parts[0] != "tl" or parts[1].replace("-", "_") not in LOCALES:
                continue
            for name in sorted(names):
                if not name.lower().endswith(".rpyc"):
                    continue
                groups.setdefault(parts[1], []).append((root, os.path.join(folder, name)))
    for lang in sorted(groups, key=lambda x: LOCALES.index(x.replace("-", "_"))):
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
                elif node.kind in ("renpy.ast Translate", "renpy.ast TranslateSay"):
                    key = fields.get("identifier")
                    if not isinstance(key, str) or not re.fullmatch(r"[a-zA-Z_]\w*", key):
                        raise ValueError("Geçersiz Ren'Py çeviri kimliği")
                    lines = []
                    for say in ([node] if node.kind == "renpy.ast TranslateSay" else fields.get("block", [])):
                        if not isinstance(say, Node) or say.kind not in ("renpy.ast Say", "renpy.ast TranslateSay"):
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
                            if key in blocks and lines != blocks[key]:
                                raise ValueError("Çakışan Ren’Py kimliği: " + key)
                            blocks[key] = lines
                        continue
                    raise ValueError("Desteklenmeyen Ren'Py diyalog yapısı: " + key)
        if blocks:
            return lang, blocks, labels, origins
    return None


def render(locale, translate, escape, stats, progress, mode="auto", replacements=None):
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
    if mode not in ("auto", "separate", "redirect"):
        raise ValueError("Geçersiz Ren’Py dil seçimi.")
    redirect = mode == "redirect" or (mode == "auto" and "English" in labels.values())
    language_label = "Turkce" if stats.get("plain_turkish") else "Türkçe"
    if mode != "separate" and replacements is not None:
        replacements.update((src, dst) for src, dst in targets.items() if changed(src))
        replacements["English"] = language_label
    stats["activation"] = "English → Türkçe" if redirect else "Bağımsız Türkçe"
    output = ["init 999 python:", "    config.language = 'turkish'"]
    if redirect:
        output.extend([
            "    class GameTranslateLanguage(Language):",
            "        def __init__(self, language):",
            f"            super(GameTranslateLanguage, self).__init__('turkish' if language == '{lang}' else language)",
            "    Language = GameTranslateLanguage",
        ])
    output.append("")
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
        target = (language_label if redirect else "English") if new == "English" else targets[new]
        if target and target != old and (changed(new) or new == "English"):
            strings.extend([f'    old "{escape(old)}"', f'    new "{escape(target)}"', ""])
    if strings:
        output.extend(["translate turkish strings:", *strings])
    stats.update(dialogue_total=sum(map(len, blocks.values())), dialogue_changed=translated,
                 written_translations=translated + len(strings) // 3)
    stats["unchanged_ids"] = [key for key, lines in blocks.items()
                              if any(any(c.isalpha() for c in src) and not changed(src)
                                     for _, src, _ in lines)]
    result = "\n".join(output)
    validate(result, blocks)
    return result


def base_texts(path, names):
    """Only player-facing fields, never strings from arbitrary Python expressions."""
    found = []
    for node in read_nodes(path):
        fields = node.fields
        if node.kind in ("renpy.ast Say", "renpy.ast TranslateSay"):
            if isinstance(fields.get("what"), str):
                found.append(fields["what"])
        elif node.kind == "renpy.ast Menu":
            for item in fields.get("items") or ():
                if isinstance(item, tuple) and item and isinstance(item[0], str):
                    found.append(item[0])
        elif node.kind == "renpy.ast Define":
            code = fields.get("code")
            if not isinstance(code, Node) or not isinstance(code.state, tuple) or len(code.state) < 2:
                continue
            expr = code.state[1]
            if isinstance(expr, Node) and expr.args:
                expr = expr.args[0]
            if isinstance(expr, str):
                match = re.match(r"""\s*Character\(\s*(?:_\(\s*)?["']([A-Z][a-z]{1,24})["']""", expr)
                if match:
                    names.add(match.group(1))
    return found


def validate(script, blocks, language="turkish"):
    headers = re.findall(r"^translate turkish (\w+):$", script, re.M)
    actual = [key for key in headers if key not in ("strings", "python")]
    if actual != list(blocks) or len(set(actual)) != len(actual):
        raise ValueError("Ren’Py diyalog kimlikleri doğrulanamadı.")
    if not script.startswith(f"init 999 python:\n    config.language = '{language}'\n"):
        raise ValueError("Türkçe başlangıç dili eksik.")
    for key, body in re.findall(r"^translate turkish (\w+):\n((?:    .*\n)+)", script, re.M):
        if key not in blocks:
            continue
        lines = body.splitlines()
        if len(lines) != len(blocks[key]):
            raise ValueError("Ren’Py satır sayısı farklı: " + key)
        for line, (who, _, interact) in zip(lines, blocks[key]):
            prefix = "    " + (who + " " if who else "")
            suffix = "" if interact else " nointeract"
            if not re.fullmatch(re.escape(prefix) + r'"(?:[^"\\]|\\.)*"' + suffix, line):
                raise ValueError("Konuşmacı veya metin biçimi bozuk: " + key)
