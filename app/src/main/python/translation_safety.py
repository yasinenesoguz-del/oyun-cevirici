"""Fail-closed integrity checks for game translation workspaces.

Only explicitly approved player-facing translation outputs may change. All other
files extracted from the original APK must remain byte-for-byte identical.
"""
import hashlib
import os
import re

TOKEN_RE = re.compile(r"__XTAG(\\d+)__")


def snapshot_tree(root):
    """Return SHA-256/size metadata for every regular file below root."""
    root = os.path.realpath(root)
    snapshot = {}
    for current, dirs, files in os.walk(root, followlinks=False):
        for dirname in list(dirs):
            full = os.path.join(current, dirname)
            if os.path.islink(full):
                raise ValueError("Çeviri çalışma alanında sembolik klasör bulundu.")
        for filename in files:
            full = os.path.join(current, filename)
            if os.path.islink(full) or not os.path.isfile(full):
                raise ValueError("Çeviri çalışma alanında normal dosya olmayan girdi bulundu.")
            rel = os.path.relpath(full, root).replace(os.sep, "/")
            digest = hashlib.sha256()
            size = 0
            with open(full, "rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
                    size += len(chunk)
            snapshot[rel] = {"sha256": digest.hexdigest(), "size": size}
    return snapshot


def _inside(path, root):
    return path == root or path.startswith(root.rstrip("/") + "/")


def _allowed_change(path, engine, engine_root):
    path = path.replace("\\\\", "/").lstrip("./")
    root = (engine_root or "").replace("\\\\", "/").strip("/")
    if engine == "Ren'Py":
        if not root or not _inside(path, root):
            return False
        rel = path[len(root):].lstrip("/")
        parts = rel.split("/")
        return (
            len(parts) >= 2
            and parts[0] in ("tl", "x-tl")
            and parts[1] in ("turkish", "x-turkish")
            and path.lower().endswith(".rpy")
        )
    if engine in ("HTML / RPG Maker MV-MZ", "TyranoScript / HTML", "JSON tabanlı görsel roman", "HTML"):
        if not root or not _inside(path, root):
            return False
        return os.path.splitext(path)[1].lower() in (".html", ".htm", ".json", ".ks")
    if engine == "Kirikiri2 (.xp3)":
        return (
            os.path.basename(path).lower().startswith("auto_tr_")
            and path.lower().endswith(".ks")
            and "/patch/" in "/" + path.lower() + "/"
        )
    if engine == "RPG Maker XP / VX / VX Ace":
        return path.lower().endswith((".rvdata2", ".rvdata", ".rxdata"))
    return False


def audit_tree_changes(root, baseline, engine, engine_root=""):
    """Reject deletion or mutation of any non-allowlisted original file."""
    current = snapshot_tree(root)
    deleted = sorted(set(baseline) - set(current))
    if deleted:
        raise ValueError("Çeviri sırasında orijinal oyun dosyası silindi: " + deleted[0])
    changed = sorted(
        path for path in set(baseline) & set(current)
        if baseline[path]["sha256"] != current[path]["sha256"]
    )
    added = sorted(set(current) - set(baseline))
    unexpected = [p for p in changed + added if not _allowed_change(p, engine, engine_root)]
    if unexpected:
        raise ValueError(
            "Oyun kodu veya çevrilmemesi gereken kaynak dosya değişti; güvenlik nedeniyle paketleme durduruldu: "
            + unexpected[0]
        )
    return {"changed": changed, "added": added, "unchanged": len(set(baseline) & set(current)) - len(changed)}


def restore_protected_tokens(translated, original, tokens):
    """Restore placeholders only when every protected token survives exactly once."""
    if not isinstance(translated, str):
        return original
    found = [int(value) for value in TOKEN_RE.findall(translated)]
    expected = list(range(len(tokens)))
    if sorted(found) != expected:
        return original
    restored = translated
    for index, token in enumerate(tokens):
        restored = re.sub(r"\\s*__XTAG" + str(index) + r"__\\s*", lambda _m: token, restored)
    return restored.strip()
