"""Read Unicode cmap coverage without modifying or executing font assets."""
import os
import re
import struct

REQUIRED = "ÇçĞğİıÖöŞşÜü"


def _glyph(data, pos, code):
    def u16(p):
        return struct.unpack_from(">H", data, p)[0]

    kind = u16(pos)
    if kind == 12:
        count = struct.unpack_from(">I", data, pos + 12)[0]
        lo, hi = 0, count
        while lo < hi:
            mid = (lo + hi) // 2
            start, end, glyph = struct.unpack_from(">III", data, pos + 16 + 12 * mid)
            if code < start:
                hi = mid
            elif code > end:
                lo = mid + 1
            else:
                return glyph + code - start
    if kind == 4:
        size = u16(pos + 6)
        for i in range(0, size, 2):
            end = pos + 14 + i
            if u16(end) < code:
                continue
            start = u16(end + size + 2)
            if code < start:
                return 0
            delta = u16(end + 2 * size + 2)
            offset = end + 3 * size + 2
            jump = u16(offset)
            glyph = u16(offset + jump + 2 * (code - start)) if jump else code
            return (glyph + delta) & 65535 if glyph else 0
    return 0


def missing(path):
    try:
        with open(path, "rb") as stream:
            count = struct.unpack(">4xH6x", stream.read(12))[0]
            for _ in range(min(count, 512)):
                tag, start, size = struct.unpack(">4s4xII", stream.read(16))
                if tag == b"cmap" and size <= 4194304:
                    stream.seek(start)
                    data = stream.read(size)
                    n = struct.unpack_from(">H", data, 2)[0]
                    tables = []
                    for i in range(min(n, 128)):
                        platform, encoding, pos = struct.unpack_from(">HHI", data, 4 + 8*i)
                        if platform == 0 or (platform == 3 and encoding in (1, 10)):
                            tables.append(pos)
                    return "".join(c for c in REQUIRED if not any(
                        _glyph(data, table, ord(c)) for table in set(tables)))
    except (OSError, struct.error):
        pass
    return None


def needs_plain_text(root, stats):
    """Use one consistent alphabet across screens without changing the game's fonts."""
    reports = {}
    for folder, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in ("_rpa_extracted_temp", "cache", "x-cache")]
        for item in sorted(files):
            if item.lower().endswith((".otf", ".ttf", ".ttc", ".woff", ".woff2")):
                path = os.path.join(folder, item)
                reports[os.path.relpath(path, root)] = missing(path)
    stats["font_coverage"] = reports
    stats["plain_turkish"] = any(absent != "" for absent in reports.values())
    return stats["plain_turkish"]


_PLAIN = str.maketrans(REQUIRED + "ÂâÎîÛû", "CcGgIiOoSsUuAaIiUu")
# Keep interpolation, formatting tags, resource names in tags and printf keys intact.
_PROTECTED = re.compile(r"(%\([^)]+\)|\{[^}]*\}|<[^>]*>|\[(?:[^\[\]]|\[[^\]]*\])*\])")


def plain_text(text):
    parts = _PROTECTED.split(text)
    for i in range(0, len(parts), 2):
        parts[i] = parts[i].translate(_PLAIN)
    return "".join(parts)
