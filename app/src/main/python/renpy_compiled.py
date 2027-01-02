"""Patch the active English translation in loose, protocol-2 Ren'Py RPC2 files."""
import hashlib
import os
import struct
import zlib
from pathlib import Path

from renpy_locales import LIMIT, LocatedText, nodes


def _fields(objects, lang):
    for obj in objects:
        if obj.fields.get("language") != lang:
            continue
        if obj.kind == "renpy.ast TranslateString":
            yield obj.fields.get("new")
        elif obj.kind == "renpy.ast TranslateSay":
            yield obj.fields.get("what")
        elif obj.kind == "renpy.ast Translate":
            for say in obj.fields.get("block", ()):
                if say.kind == "renpy.ast Say":
                    yield say.fields.get("what")


def _slot(payload, lang, replacements):
    decoder = zlib.decompressobj()
    raw = decoder.decompress(payload, LIMIT)
    if not decoder.eof or decoder.unused_data or not raw.startswith(b"\x80\x02"):
        return None
    values = list(_fields(nodes(raw, locate=True), lang))
    edits = {}
    for value in values:
        if value not in replacements:
            continue
        if not isinstance(value, LocatedText):
            return None
        edits[value.start] = value
    if not edits:
        return payload, 0
    output = bytearray()
    last = 0
    for offset, value in sorted(edits.items()):
        end = value.end
        output.extend(raw[last:offset])
        # Preserve the original memo binding for unrelated uses (e.g. old == new).
        # POP discards only this occurrence after BINPUT or LONG_BINPUT.
        if raw[end:end+1] in (b'q', b'r'):
            end += 2 if raw[end] == ord('q') else 5
            output.extend(raw[offset:end])
            output.extend(b'0')
        text = replacements[value].encode('utf-8')
        output.extend(b'X' + struct.pack('<I', len(text)) + text)
        last = end
        if len(output) > LIMIT:
            raise ValueError("RPYC çıktı boyutu sınırı")
    output.extend(raw[last:])
    expected = [replacements.get(v, v) for v in values]
    if len(output) > LIMIT or list(_fields(nodes(bytes(output)), lang)) != expected:
        raise ValueError("RPYC çeviri alanları doğrulanamadı")
    return zlib.compress(output), len(edits)


def rewrite(raw, lang, replacements):
    # Only the standard contiguous two-slot layout plus source digest.
    if len(raw) < 62 or raw[:10] != b'RENPY RPC2' or raw[34:46] != bytes(12):
        return None
    out = bytearray(raw[:46])
    cursor = 46
    counts = []
    for offset, expected in ((10, 1), (22, 2)):
        slot, start, size = struct.unpack_from('<III', raw, offset)
        if slot != expected or start != cursor or not size:
            return None
        cursor += size
        result = _slot(raw[start:cursor], lang, replacements)
        if result is None:
            return None
        data, count = result
        counts.append(count)
        struct.pack_into('<III', out, offset, slot, len(out), len(data))
        out.extend(data)
    if cursor + 16 != len(raw) or counts[0] != counts[1] or not counts[0]:
        return None
    out.extend(raw[cursor:])
    if len(out) > LIMIT:
        raise ValueError("RPYC dosya boyutu sınırı")
    return bytes(out)


def patch_locale(root, lang, replacements):
    verified = {}
    for path in Path(root).rglob('*.rpyc'):
        parts = path.relative_to(root).parts
        if len(parts) < 3 or [p.lower().removeprefix('x-') for p in parts[:2]] != ['tl', lang]:
            continue
        if path.with_suffix('.rpy').exists() or path.stat().st_size > LIMIT:
            continue
        original = path.read_bytes()
        data = rewrite(original, lang, replacements)
        if data is None:
            continue
        temp = path.with_suffix('.rpyc.tmp')
        with temp.open('xb') as f:
            f.write(data)
        os.replace(temp, path)
        verified[path.relative_to(root).as_posix()] = (
            hashlib.sha256(original).hexdigest(), hashlib.sha256(data).hexdigest())
    return verified
