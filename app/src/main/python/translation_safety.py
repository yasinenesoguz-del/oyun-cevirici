"""Fail-closed integrity checks for game translation workspaces."""
import hashlib
import os
import re

TOKEN_RE = re.compile(r"__XTAG(\d+)__")


def snapshot_tree(root):
    root = os.path.realpath(root)
    snapshot = {}
    for current, dirs, files in os.walk(root, followlinks=False):
        for dirname in list(dirs):
            if os.path.islink(os.path.join(current, dirname)):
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
    path = path.replace("\\", "/").lstrip("./")
    root = (engine_root or "").replace("\\", "/").strip("/")
    if engine == "Ren'Py":
        if not root or not _inside(path, root):
            return False
        parts = path[len(root):].lstrip("/").split("/")
        return (
            len(parts) >= 2
            and parts[0] in ("tl", "x-tl")
            and parts[1] in ("turkish", "x-turkish")
            and path.lower().endswith(".rpy")
        )
    if engine in ("HTML / RPG Maker MV-MZ", "TyranoScript / HTML", "JSON tabanlı görsel roman", "HTML", "Unity / metin / CSV"):
        return bool(root and _inside(path, root)
                    and os.path.splitext(path)[1].lower() in (".html", ".htm", ".json", ".ks", ".txt", ".csv", ".properties", ".po"))
    if engine == "Kirikiri2 (.xp3)":
        # Kirikiri translation output is a newly generated patch archive;
        # source XP3 archives and all original game files remain immutable.
        return os.path.basename(path).lower() == "patch.xp3" and path.lower().endswith(".xp3")
    if engine == "RPG Maker XP / VX / VX Ace":
        return path.lower().endswith((".rvdata2", ".rvdata", ".rxdata"))
    return False


def audit_tree_changes(root, baseline, engine, engine_root="", verified_compiled=None):
    current = snapshot_tree(root)
    deleted = sorted(set(baseline) - set(current))
    if deleted:
        raise ValueError("Çeviri sırasında orijinal oyun dosyası silindi: " + deleted[0])
    changed = sorted(
        path for path in set(baseline) & set(current)
        if baseline[path]["sha256"] != current[path]["sha256"]
    )
    added = sorted(set(current) - set(baseline))
    approved = set()
    if engine == "Ren'Py" and engine_root and verified_compiled:
        from renpy_locales import LOCALES
        for rel, hashes in verified_compiled.items():
            path = engine_root.rstrip("/") + "/" + rel
            parts = [part.lower().removeprefix("x-") for part in rel.split("/")]
            if (len(parts) < 3 or parts[0] != "tl" or parts[1].replace("-", "_") not in LOCALES
                    or not rel.endswith(".rpyc") or path not in baseline or path not in current
                    or hashes != (baseline[path]["sha256"], current[path]["sha256"])):
                raise ValueError("Derlenmiş çeviri dosyası doğrulanamadı: " + path)
            approved.add(path)
    unexpected = [p for p in changed + added
                  if p not in approved and not _allowed_change(p, engine, engine_root)]
    if unexpected:
        raise ValueError(
            "Oyun kodu veya çevrilmemesi gereken kaynak dosya değişti; güvenlik nedeniyle paketleme durduruldu: "
            + unexpected[0]
        )
    return {"changed": changed, "added": added,
            "unchanged": len(set(baseline) & set(current)) - len(changed)}


def restore_protected_tokens(translated, original, tokens):
    if not isinstance(translated, str):
        return original
    found = [int(value) for value in TOKEN_RE.findall(translated)]
    if sorted(found) != list(range(len(tokens))):
        return original
    restored = translated
    for index, token in enumerate(tokens):
        restored = re.sub(r"__XTAG" + str(index) + r"__",
                          lambda _match: token, restored)
    return restored.strip()
