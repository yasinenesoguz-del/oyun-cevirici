"""Safe Kirikiri/KAG XP3 reader and patch writer.

Supports standard, unencrypted XP3 archives with raw or zlib-compressed indexes
and file segments. It deliberately refuses unknown index variants and encrypted
script entries rather than guessing or modifying the source archive.
"""
import os
import re
import struct
import tempfile
import zlib

XP3_MAGIC = b"XP3\r\n \n\x1a\x8bg\x01"
MAX_INDEX_SIZE = 128 * 1024 * 1024
MAX_SCRIPT_SIZE = 64 * 1024 * 1024
MAX_TOTAL_SCRIPT_SIZE = 256 * 1024 * 1024
MAX_SEGMENTS = 100000


class XP3FormatError(ValueError):
    """The archive is damaged or uses an unsupported XP3 variant."""


def _read_exact(stream, size, label):
    if size < 0:
        raise XP3FormatError("Geçersiz XP3 uzunluğu: " + label)
    data = stream.read(size)
    if len(data) != size:
        raise XP3FormatError("XP3 arşivi eksik veya bozuk: " + label)
    return data

def _bounded_zlib_decompress(payload, expected_size, label):
    """Decompress no more than the size declared by the XP3 index."""
    decoder = zlib.decompressobj()
    try:
        result = decoder.decompress(payload, expected_size + 1)
    except zlib.error as exc:
        raise XP3FormatError(label + " zlib verisi bozuk.") from exc
    if (
        len(result) != expected_size
        or len(result) > expected_size
        or decoder.unconsumed_tail
        or decoder.unused_data
        or not decoder.eof
    ):
        raise XP3FormatError(label + " açılmış boyutu doğrulanamadı.")
    return result


def _read_index(stream, file_size):
    """Read every XP3 index block, including the standard continuation chain."""
    stream.seek(11)
    next_index_offset = struct.unpack("<Q", _read_exact(stream, 8, "index offset"))[0]
    if next_index_offset < 19 or next_index_offset >= file_size:
        raise XP3FormatError("XP3 index konumu arşiv sınırlarının dışında.")

    tables = []
    visited = set()
    total_index_size = 0

    while True:
        if next_index_offset in visited:
            raise XP3FormatError("XP3 index devam zincirinde döngü bulundu.")
        visited.add(next_index_offset)
        if len(visited) > 1024:
            raise XP3FormatError("XP3 index devam zinciri çok uzun.")

        stream.seek(next_index_offset)
        flag = _read_exact(stream, 1, "index flag")[0]
        method = flag & 0x03
        continue_index = bool(flag & 0x80)
        if flag & 0x7C:
            raise XP3FormatError("Bilinmeyen XP3 index bayrakları bulundu.")
        if method not in (0, 1):
            raise XP3FormatError("Bilinmeyen XP3 index sıkıştırma yöntemi.")

        if method == 1:
            packed_size, original_size = struct.unpack("<QQ", _read_exact(stream, 16, "compressed index sizes"))
            if packed_size <= 0 or packed_size > MAX_INDEX_SIZE:
                raise XP3FormatError("XP3 sıkıştırılmış index boyutu güvenlik sınırını aşıyor.")
            if original_size <= 0 or original_size > MAX_INDEX_SIZE:
                raise XP3FormatError("XP3 açılmış index boyutu güvenlik sınırını aşıyor.")
            if stream.tell() + packed_size > file_size:
                raise XP3FormatError("XP3 index verisi arşiv sınırlarının dışında.")
            payload = _read_exact(stream, packed_size, "compressed index payload")
            table = _bounded_zlib_decompress(payload, original_size, "XP3 index")
        else:
            original_size = struct.unpack("<Q", _read_exact(stream, 8, "raw index size"))[0]
            if original_size <= 0 or original_size > MAX_INDEX_SIZE:
                raise XP3FormatError("XP3 ham index boyutu güvenlik sınırını aşıyor.")
            if stream.tell() + original_size > file_size:
                raise XP3FormatError("XP3 ham index verisi arşiv sınırlarının dışında.")
            table = _read_exact(stream, original_size, "raw index payload")

        if len(table) != original_size:
            raise XP3FormatError("XP3 index uzunluğu doğrulanamadı.")
        total_index_size += len(table)
        if total_index_size > MAX_INDEX_SIZE:
            raise XP3FormatError("XP3 toplam index boyutu güvenlik sınırını aşıyor.")
        tables.append(table)

        if not continue_index:
            break
        next_index_offset = struct.unpack("<Q", _read_exact(stream, 8, "next index offset"))[0]
        if next_index_offset < 19 or next_index_offset >= file_size:
            raise XP3FormatError("XP3 devam index konumu arşiv sınırlarının dışında.")

    return b"".join(tables)

def _parse_file_chunks(table):
    entries = []
    pos = 0
    table_len = len(table)

    while pos + 12 <= table_len:
        tag = table[pos:pos + 4]
        chunk_len = struct.unpack_from("<Q", table, pos + 4)[0]
        data_start = pos + 12
        data_end = data_start + chunk_len
        if data_end > table_len or data_end < data_start:
            raise XP3FormatError("XP3 index chunk sınırları geçersiz.")

        if tag == b"File":
            info = None
            segments = None
            sub_pos = data_start
            while sub_pos + 12 <= data_end:
                sub_tag = table[sub_pos:sub_pos + 4]
                sub_len = struct.unpack_from("<Q", table, sub_pos + 4)[0]
                sub_start = sub_pos + 12
                sub_end = sub_start + sub_len
                if sub_end > data_end or sub_end < sub_start:
                    raise XP3FormatError("XP3 dosya metaverisi bozuk.")

                if sub_tag == b"info":
                    if sub_len < 22:
                        raise XP3FormatError("XP3 info alanı eksik.")
                    flags, original_size, packed_size, name_len = struct.unpack_from("<IQQH", table, sub_start)
                    name_bytes = table[sub_start + 22:sub_end]
                    if len(name_bytes) != name_len * 2:
                        raise XP3FormatError("XP3 dosya adı uzunluğu geçersiz.")
                    try:
                        name = name_bytes.decode("utf-16-le")
                    except UnicodeDecodeError as exc:
                        raise XP3FormatError("XP3 dosya adı UTF-16LE olarak okunamadı.") from exc
                    info = {
                        "flags": flags,
                        "original_size": original_size,
                        "packed_size": packed_size,
                        "name": name,
                    }
                elif sub_tag == b"segm":
                    if sub_len < 4:
                        raise XP3FormatError("XP3 segment alanı eksik.")
                    count = struct.unpack_from("<I", table, sub_start)[0]
                    if count > MAX_SEGMENTS or 4 + count * 28 != sub_len:
                        raise XP3FormatError("XP3 segment sayısı veya uzunluğu geçersiz.")
                    segments = []
                    cursor = sub_start + 4
                    for _ in range(count):
                        flags, offset, original, packed = struct.unpack_from("<IQQQ", table, cursor)
                        segments.append({
                            "flags": flags,
                            "offset": offset,
                            "original_size": original,
                            "packed_size": packed,
                        })
                        cursor += 28
                sub_pos = sub_end

            if info and segments is not None:
                entries.append({"info": info, "segments": segments})
        pos = data_end

    if pos != table_len:
        raise XP3FormatError("XP3 index sonunda okunamayan veri var.")
    return entries


def _safe_member_name(name):
    if not isinstance(name, str) or not name or "\x00" in name:
        return False
    normalized = name.replace("\\", "/")
    if normalized.startswith("/") or re.match(r"^[A-Za-z]:", normalized):
        return False
    parts = normalized.split("/")
    return all(part not in ("", ".", "..") for part in parts)


def _read_entry(stream, file_size, entry):
    info = entry["info"]
    flags = info["flags"]
    if flags & 0x80000000:
        raise XP3FormatError("Şifreli XP3 girdisi bulundu; bu oyun için yetkili anahtar/decoder gerekiyor.")
    if flags & 0x00000001:
        raise XP3FormatError("XP3 girdisi çıkarma korumalı; dosya değiştirilmedi.")
    expected = info["original_size"]
    if expected > MAX_SCRIPT_SIZE:
        raise XP3FormatError("Kirikiri script dosyası güvenlik boyut sınırını aşıyor.")

    parts = []
    total = 0
    for segment in entry["segments"]:
        offset = segment["offset"]
        packed_size = segment["packed_size"]
        original_size = segment["original_size"]
        if offset < 0 or packed_size < 0 or original_size < 0 or offset + packed_size > file_size:
            raise XP3FormatError("XP3 segmenti arşiv sınırlarının dışında.")
        if total + original_size > MAX_SCRIPT_SIZE:
            raise XP3FormatError("Kirikiri script dosyası güvenlik boyut sınırını aşıyor.")
        stream.seek(offset)
        payload = _read_exact(stream, packed_size, "file segment")
        method = segment["flags"] & 0x03
        if method == 0:
            decoded = payload
        elif method == 1:
            decoded = _bounded_zlib_decompress(payload, original_size, "XP3 script segmenti")
        else:
            raise XP3FormatError("XP3 script segmentinde desteklenmeyen sıkıştırma yöntemi.")
        if len(decoded) != original_size:
            raise XP3FormatError("XP3 script segmentinin açılmış boyutu eşleşmiyor.")
        parts.append(decoded)
        total += len(decoded)

    data = b"".join(parts)
    if len(data) != expected:
        raise XP3FormatError("XP3 dosyasının toplam uzunluğu doğrulanamadı.")
    return data


def _decode_script(data):
    if data.startswith(b"\xef\xbb\xbf"):
        return data.decode("utf-8-sig"), "utf-8-sig"
    if data.startswith(b"\xff\xfe"):
        return data.decode("utf-16-le"), "utf-16-le"
    if data.startswith(b"\xfe\xff"):
        return data.decode("utf-16-be"), "utf-16-be"
    for encoding in ("utf-8", "cp932"):
        try:
            return data.decode(encoding), encoding
        except UnicodeDecodeError:
            continue
    raise XP3FormatError("Kirikiri .ks metninin kodlaması tanınamadı.")


def _encode_script(text, encoding):
    try:
        return text.encode(encoding)
    except UnicodeEncodeError:
        # Kirikiri accepts UTF-8 scripts with a BOM; use it when Turkish
        # characters cannot be represented in the original legacy codepage.
        return text.encode("utf-8-sig")


def _translate_kag_script_text(raw_text, translator_fn):
    """Translate visible KAG text while retaining tags, whitespace and EOLs."""
    output_lines = []
    pending = []
    actions = []

    for line_index, line in enumerate(raw_text.splitlines(keepends=True)):
        body = line.rstrip("\r\n")
        ending = line[len(body):]
        stripped = body.strip()
        if not stripped or stripped.startswith((";", "*", "//", "@")):
            output_lines.append([body, ending])
            continue

        # Keep inline KAG tags (e.g. [r], [p], [ruby ...]) byte-for-byte.
        pieces = re.split(r"(\[[^\]\r\n]*\])", body)
        line_actions = []
        for piece_index, piece in enumerate(pieces):
            if piece.startswith("[") and piece.endswith("]"):
                line_actions.append(("literal", piece))
                continue
            leading = piece[:len(piece) - len(piece.lstrip())]
            trailing = piece[len(piece.rstrip()):]
            core = piece.strip()
            if len(core) > 1 and any(ch.isalpha() for ch in core):
                pending.append(core)
                line_actions.append(("text", len(pending) - 1, leading, trailing))
            else:
                line_actions.append(("literal", piece))
        output_lines.append([line_actions, ending])

    if not pending:
        return raw_text

    translated = translator_fn(pending)
    if not isinstance(translated, (list, tuple)) or len(translated) != len(pending):
        raise XP3FormatError("Çeviri motoru Kirikiri metin grubunu eksik döndürdü.")

    rebuilt = []
    for actions_for_line, ending in output_lines:
        if isinstance(actions_for_line, str):
            rebuilt.append(actions_for_line + ending)
            continue
        parts = []
        for action in actions_for_line:
            if action[0] == "literal":
                parts.append(action[1])
            else:
                _, index, leading, trailing = action
                value = translated[index]
                if not isinstance(value, str) or not value.strip():
                    value = pending[index]
                parts.append(leading + value.strip() + trailing)
        rebuilt.append("".join(parts) + ending)
    return "".join(rebuilt)


def _make_chunk(tag, payload):
    return tag + struct.pack("<Q", len(payload)) + payload


def _build_xp3(entries, compress_index=True, split_index=False):
    """Build a standard patch.xp3 containing only translated .ks members."""
    data_area = bytearray()
    index_entries = []

    for name in sorted(entries):
        content = entries[name]
        if not _safe_member_name(name) or not name.lower().endswith(".ks"):
            raise XP3FormatError("Yama arşivine güvenli olmayan veya script olmayan dosya girmeye çalıştı.")
        compressed = zlib.compress(content, 9)
        if len(compressed) < len(content):
            payload = compressed
            method = 1
        else:
            payload = content
            method = 0
        offset = 19 + len(data_area)
        data_area.extend(payload)

        name_bytes = name.replace("\\", "/").encode("utf-16-le")
        name_len = len(name_bytes) // 2
        info = struct.pack("<IQQH", 0, len(content), len(payload), name_len) + name_bytes
        segment = struct.pack("<I", 1) + struct.pack("<IQQQ", method, offset, len(content), len(payload))
        checksum = struct.pack("<I", zlib.crc32(content) & 0xFFFFFFFF)
        file_payload = (
            _make_chunk(b"info", info)
            + _make_chunk(b"segm", segment)
            + _make_chunk(b"adlr", checksum)
        )
        index_entries.append(_make_chunk(b"File", file_payload))

    if split_index and len(index_entries) > 1:
        midpoint = len(index_entries) // 2
        tables = [b"".join(index_entries[:midpoint]), b"".join(index_entries[midpoint:])]
    else:
        tables = [b"".join(index_entries)]

    index_offset = 19 + len(data_area)
    blocks = []
    for table in tables:
        if compress_index:
            packed = zlib.compress(table, 9)
            block = b"\x01" + struct.pack("<QQ", len(packed), len(table)) + packed
        else:
            block = b"\x00" + struct.pack("<Q", len(table)) + table
        blocks.append(block)

    if len(blocks) > 1:
        blocks[0] = bytes([blocks[0][0] | 0x80]) + blocks[0][1:]
        next_offset = index_offset + len(blocks[0]) + 8
        return (
            XP3_MAGIC + struct.pack("<Q", index_offset) + bytes(data_area)
            + blocks[0] + struct.pack("<Q", next_offset) + b"".join(blocks[1:])
        )
    return XP3_MAGIC + struct.pack("<Q", index_offset) + bytes(data_area) + blocks[0]


def _looks_like_kag_script(text):
    """Reject arbitrary or encrypted-looking text blobs without KAG structure."""
    return re.search(
        r"(?m)^\\s*(?:\\*[A-Za-z0-9_.-]+(?:\\s|$)|@[A-Za-z][A-Za-z0-9_.-]*(?:\\s|$)|\\[[A-Za-z][^\\]\\r\\n]*\\])",
        text,
    ) is not None


def _process_one_archive(xp3_path, translator_fn, patch_map):
    file_size = os.path.getsize(xp3_path)
    with open(xp3_path, "rb") as stream:
        if _read_exact(stream, len(XP3_MAGIC), "magic") != XP3_MAGIC:
            raise XP3FormatError("XP3 uzantılı dosyanın imzası Kirikiri biçimiyle eşleşmiyor.")
        table = _read_index(stream, file_size)
        entries = _parse_file_chunks(table)
        script_total = 0
        for entry in entries:
            name = entry["info"]["name"]
            if not name.lower().endswith(".ks"):
                continue
            if not _safe_member_name(name):
                raise XP3FormatError("XP3 içinde güvenli olmayan script yolu bulundu.")
            data = _read_entry(stream, file_size, entry)
            script_total += len(data)
            if script_total > MAX_TOTAL_SCRIPT_SIZE:
                raise XP3FormatError("XP3 script toplamı güvenlik boyut sınırını aşıyor.")
            text, encoding = _decode_script(data)
            if not _looks_like_kag_script(text):
                continue
            translated_text = _translate_kag_script_text(text, translator_fn)
            if translated_text != text:
                relative = name.replace("\\", "/")
                patch_map[relative] = _encode_script(translated_text, encoding)


def process_kirikiri_archives(xp3_paths, translator_fn):
    """Translate supported scripts and create one loadable patch.xp3 per folder."""
    patches = {}
    for xp3_path in sorted(xp3_paths):
        folder = os.path.dirname(os.path.abspath(xp3_path))
        patch_path = os.path.join(folder, "patch.xp3")
        if os.path.abspath(patch_path).lower() == os.path.abspath(xp3_path).lower():
            raise XP3FormatError("Kaynak arşiv patch.xp3 olarak adlandırılmış; üzerine yazma engellendi.")
        if os.path.lexists(patch_path):
            raise XP3FormatError(
                "Oyunda zaten patch.xp3 var. Mevcut yama korunması için otomatik üzerine yazma durduruldu."
            )
        patches.setdefault(folder, {})
        _process_one_archive(xp3_path, translator_fn, patches[folder])

    total = sum(len(items) for items in patches.values())
    if total == 0:
        raise XP3FormatError(
            "XP3 arşivleri bulundu ancak çevrilebilir, şifresiz KAG .ks metni bulunamadı."
        )

    created = []
    try:
        for folder, entries in patches.items():
            if not entries:
                continue
            patch_path = os.path.join(folder, "patch.xp3")
            payload = _build_xp3(entries)
            fd, temp_path = tempfile.mkstemp(prefix=".rgt_patch_", suffix=".xp3", dir=folder)
            try:
                with os.fdopen(fd, "wb") as output:
                    output.write(payload)
                    output.flush()
                    os.fsync(output.fileno())
                if os.path.lexists(patch_path):
                    raise XP3FormatError("patch.xp3 işlem sırasında oluşturuldu; mevcut dosya korunuyor.")
                os.replace(temp_path, patch_path)
                created.append(patch_path)
            finally:
                if os.path.exists(temp_path):
                    os.unlink(temp_path)
    except Exception:
        for path in created:
            try:
                os.unlink(path)
            except OSError:
                pass
        raise

    return "Kirikiri2 (.xp3)"
