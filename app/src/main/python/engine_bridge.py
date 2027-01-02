import os
from inference_limits import recover_line
import re
import glob
import json
import time
import shutil
import zipfile
import sqlite3
import hashlib
import traceback
import stat
import unicodedata
from concurrent.futures import ThreadPoolExecutor, as_completed
from deep_translator import GoogleTranslator, MyMemoryTranslator

from renpy_handler import process_renpy_game
from html_handler import process_html_game
from classic_engines_handler import detect_and_process_classic_engines
from apk_signer import repack_and_sign_apk
from translation_safety import snapshot_tree, audit_tree_changes, restore_protected_tokens

COMMON_GAME_TERMS = {
    "start": "Başla",
    "master volume": "Genel Ses Düzeyi",
    "bgm volume": "Müzik Ses Düzeyi",
    "sound volume": "Efekt Ses Düzeyi",
    "mute all": "Tüm Sesleri Kapat",
    "test sound": "Sesi Dene",
    "reset to default": "Varsayılana Dön",
    "continue": "Devam Et",
    "new game": "Yeni Oyun",
    "load": "Yükle",
    "load game": "Oyun Yükle",
    "save": "Kaydet",
    "save game": "Oyunu Kaydet",
    "quick save": "Hızlı Kaydet",
    "quick load": "Hızlı Yükle",
    "auto": "Otomatik",
    "skip": "Atla",
    "history": "Geçmiş",
    "backlog": "Diyalog Geçmişi",
    "settings": "Ayarlar",
    "preferences": "Tercihler",
    "options": "Seçenekler",
    "controls": "Kontroller",
    "audio": "Ses",
    "music": "Müzik",
    "sound": "Ses Efektleri",
    "voice": "Seslendirme",
    "volume": "Ses Düzeyi",
    "display": "Görüntü",
    "fullscreen": "Tam Ekran",
    "windowed": "Pencereli",
    "language": "Dil",
    "gallery": "Galeri",
    "extras": "Ekstralar",
    "credits": "Emeği Geçenler",
    "help": "Yardım",
    "about": "Hakkında",
    "main menu": "Ana Menü",
    "return": "Geri Dön",
    "back": "Geri",
    "next": "İleri",
    "close": "Kapat",
    "cancel": "İptal",
    "confirm": "Onayla",
    "ok": "Tamam",
    "yes": "Evet",
    "no": "Hayır",
    "exit": "Çıkış",
    "quit": "Oyundan Çık",
    "quit game": "Oyundan Çık",
    "pause": "Duraklat",
    "resume": "Sürdür",
    "restart": "Yeniden Başlat",
    "retry": "Tekrar Dene",
    "inventory": "Envanter",
    "items": "Eşyalar",
    "equipment": "Ekipman",
    "skills": "Yetenekler",
    "status": "Durum",
    "stats": "İstatistikler",
    "map": "Harita",
    "quests": "Görevler",
    "journal": "Günlük",
    "shop": "Mağaza",
    "buy": "Satın Al",
    "sell": "Sat",
    "use": "Kullan",
    "equip": "Kuşan",
    "drop": "Bırak",
    "locked": "Kilitli",
    "unlocked": "Kilidi Açık",
    "loading...": "Yükleniyor...",
    "please wait...": "Lütfen bekleyin...",
    "game over": "Oyun Bitti",
    "victory": "Zafer",
    "defeat": "Yenilgi",
    "chapter": "Bölüm",
    "episode": "Kısım",
    "day": "Gün",
    "night": "Gece",
    "morning": "Sabah",
    "afternoon": "Öğleden Sonra",
    "evening": "Akşam",
}

COMMON_ENGLISH_STARTERS = {
    "I", "The", "A", "An", "This", "That", "These", "Those", "It", "He", "She",
    "They", "We", "You", "My", "Your", "His", "Her", "Their", "Our", "In", "On",
    "At", "To", "For", "With", "By", "From", "Of", "As", "If", "When", "Where",
    "Why", "How", "What", "Who", "Which", "Yes", "No", "Oh", "Ah", "Hey", "Well",
    "Now", "Then", "Here", "There", "Please", "Thank", "Thanks", "Sorry", "Wait",
    "Stop", "Look", "Come", "Go", "Let", "Do", "Did", "Does", "Have", "Has", "Had",
    "Can", "Could", "Will", "Would", "Should", "Must", "May", "Might", "Are", "Is",
    "Was", "Were", "Be", "Been", "Not", "Never", "Always", "Just", "Only", "Even",
    "Still", "Already", "Maybe", "Perhaps", "Really", "Very", "So", "Too", "More",
    "Most", "Some", "Any", "All", "Every", "Each", "Both", "Few", "Many", "Much",
    "One", "Two", "Three", "First", "Last", "Next", "New", "Old", "Good", "Bad",
    "Great", "Little", "Big", "Right", "Left", "Up", "Down", "Out", "Off", "Over",
    "Under", "Again", "Back", "Away", "Home", "Time", "Day", "Night", "Way", "Man",
    "Woman", "Girl", "Boy", "People", "Life", "World", "Game", "Chapter", "Episode",
    "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
    "January", "February", "March", "April", "June", "July", "August", "September",
    "October", "November", "December", "Mr", "Mrs", "Ms", "Dr", "Sir", "Madam", "Miss"
}


LIBRARY_UI_WORDS = {
    "continue", "start", "new game", "load", "save", "auto", "skip", "history",
    "settings", "preferences", "options", "controls", "audio", "music", "sound",
    "voice", "volume", "display", "fullscreen", "windowed", "language", "gallery",
    "extras", "credits", "help", "about", "main menu", "return", "back", "next",
    "close", "cancel", "confirm", "ok", "yes", "no", "exit", "quit", "pause",
    "resume", "restart", "retry", "inventory", "items", "equipment", "skills",
    "status", "stats", "map", "quests", "journal", "shop", "buy", "sell", "use",
    "equip", "drop", "locked", "unlocked", "chapter", "episode", "day", "night",
    "morning", "afternoon", "evening", "oh", "ah", "hey", "hello", "hi", "hmm",
    "thanks", "sorry", "wait", "stop", "look", "come", "go", "right", "left"
}

def meaningful_change(source, target):
    if not isinstance(target, str) or not target.strip():
        return False
    if len(target) > max(96, len(source)*4) or re.search(r"(__XTAG\d*|<unk>|\ufffd)", target):
        return False
    if re.search(r"(.{2,24}?)\1{5,}", target) and not re.search(r"(.{2,24}?)\1{5,}", source):
        return False
    pattern = r"\[[^\]]*\]|\{[^}]*\}|[\[\]{}]|%\([^)]+\)[a-zA-Z]|%\d+\$[sdif]|%[sdif]"
    if re.findall(pattern, source) != re.findall(pattern, target):
        return False
    def letters(value):
        return "".join(ch for ch in value.casefold() if ch.isalnum())
    return bool(letters(target)) and letters(source) != letters(target)


def is_library_player_text(value, allow_single_word=False):
    """Reject resource names, identifiers and code-like strings before translation."""
    if not isinstance(value, str):
        return False
    text = value.strip()
    if len(text) < 2 or len(text) > 1200:
        return False
    if any(ord(ch) < 32 and ch not in "\t\r\n" for ch in text):
        return False
    if text.casefold().strip(" .!?…") in LIBRARY_UI_WORDS or text.casefold() in COMMON_GAME_TERMS:
        return True
    if not allow_single_word:
        visible = re.sub(r"\[[^\[\]]+\]|\{[^{}]+\}|%\([^)]+\)[a-zA-Z]", " ", text)
        if visible != text and visible.strip():
            return is_library_player_text(visible.strip(), allow_single_word=True)
    if re.search(r"(?i)(?:^|[\s\"'])[\w.-]+\.(?:ttf|otf|woff2?|png|jpe?g|webp|svg|ogg|mp3|wav|mp4|json|xml|css|js|py|rpyc?|apk|dex|so)\b", text):
        return False
    if re.search(r"\b[A-Za-z_][A-Za-z0-9_]*\.[A-Za-z_][A-Za-z0-9_]*\b", text):
        return False
    if re.search(r"\b[A-Za-z_][A-Za-z0-9]*_[A-Za-z0-9_]+\b", text):
        return False
    if re.search(r"^(?:stop (?:music|sound)|not [a-z_]+$|group \w+:|_\(|\([\x22\x27]|\w+\d+,\w+|[\x22\x27].*[\x22\x27] in \w+)", text):
        return False
    if re.search(r"\b[a-z]+[A-Z][A-Za-z0-9]*\b", text):
        return False
    if any(token in text for token in ("::", "://", "\\", "{%", "%}", "=>", "==", "!=", "&&", "||", "${")):
        return False
    if re.match(r"^(?:If |For |From |Let['’]s )", text) and not text.endswith(":"):
        return True
    if re.search(r"(?i)^\s*(?:def|class|function|import|from|return|yield|lambda|var|let|const|if|else|for|while|switch|case|break|continue|init|label|screen|transform|translate|python|jump|call|menu|play|show|hide|image|style|key)\b", text):
        return False
    if re.fullmatch(r"[\d\s\W_]+", text):
        return False
    # Dynamic Ren'Py/HTML placeholders are protected separately; do not let them
    # make otherwise natural player dialogue look like source code.
    visible = re.sub(r"\{[^{}]*\}|\[[^\[\]]*\]|%\([^)]+\)[a-zA-Z]", " ", text).strip()
    words = re.findall(r"[A-Za-z_][A-Za-z0-9_']*", visible)
    if len(words) == 1:
        return bool(allow_single_word or (text[0].isupper() and text.endswith((".", "!", "?"))))
    identifiers = [w for w in words if "_" in w or re.search(r"[a-z][A-Z]", w)]
    if len(identifiers) >= max(1, (len(words) + 1) // 2):
        return False
    return bool(re.search(r"[A-Za-z]", text))


def _approved_glossary_source_matches(text, glossary_terms):
    for item in glossary_terms:
        if item.get("category") not in ("name", "fixed"):
            continue
        source = str(item.get("src_term", "")).strip()
        if not source:
            continue
        flags = 0 if item.get("case_sensitive") else re.IGNORECASE
        if re.search(rf"(?<!\w){re.escape(source)}(?!\w)", text, flags):
            return True
    return False


def _matches_approved_glossary(source, translated, glossary_terms):
    if not glossary_terms:
        return True
    for item in glossary_terms:
        if item.get("category") not in ("name", "fixed"):
            continue
        source_term = str(item.get("src_term", "")).strip()
        target_term = str(item.get("dst_term", "")).strip()
        if not source_term or not target_term:
            continue
        flags = 0 if item.get("case_sensitive") else re.IGNORECASE
        occurrences = len(re.findall(rf"(?<!\w){re.escape(source_term)}(?!\w)", source, flags))
        if occurrences:
            target_occurrences = len(
                re.findall(rf"(?<!\w){re.escape(target_term)}(?!\w)", translated, re.IGNORECASE)
            )
            if target_occurrences < occurrences:
                return False
    return True


class TranslationMemoryDB:
    def __init__(self, db_path):
        os.makedirs(os.path.dirname(db_path), exist_ok=True)
        self.conn = sqlite3.connect(db_path, check_same_thread=False)
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS translations (src_hash TEXT PRIMARY KEY, src TEXT, dst TEXT)"
        )
        columns = {row[1] for row in self.conn.execute("PRAGMA table_info(translations)").fetchall()}
        migrations = {
            "source_file": "ALTER TABLE translations ADD COLUMN source_file TEXT NOT NULL DEFAULT ''",
            "source_game": "ALTER TABLE translations ADD COLUMN source_game TEXT NOT NULL DEFAULT ''",
            "scope": "ALTER TABLE translations ADD COLUMN scope TEXT NOT NULL DEFAULT ''",
            "status": "ALTER TABLE translations ADD COLUMN status TEXT NOT NULL DEFAULT 'legacy'",
            "origin": "ALTER TABLE translations ADD COLUMN origin TEXT NOT NULL DEFAULT 'legacy'",
            "updated_at": "ALTER TABLE translations ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
        }
        for column, statement in migrations.items():
            if column not in columns:
                self.conn.execute(statement)
        self.conn.execute("CREATE INDEX IF NOT EXISTS idx_translations_updated ON translations(updated_at DESC)")
        self.conn.execute("""
            CREATE TABLE IF NOT EXISTS glossary_terms (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                src_term TEXT NOT NULL,
                dst_term TEXT NOT NULL,
                source_lang TEXT NOT NULL,
                target_lang TEXT NOT NULL,
                scope TEXT NOT NULL DEFAULT 'global',
                category TEXT NOT NULL DEFAULT 'contextual',
                case_sensitive INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'machine',
                context TEXT NOT NULL DEFAULT '',
                origin TEXT NOT NULL DEFAULT 'user',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
        """)
        self.conn.execute("CREATE INDEX IF NOT EXISTS idx_glossary_lookup ON glossary_terms(source_lang, target_lang, scope, status)")
        self.conn.execute("CREATE INDEX IF NOT EXISTS idx_glossary_source ON glossary_terms(src_term COLLATE NOCASE)")
        self.conn.execute("""
            CREATE TABLE IF NOT EXISTS technical_sources (
                fingerprint TEXT PRIMARY KEY,
                snippet TEXT NOT NULL,
                context TEXT NOT NULL DEFAULT '',
                source_file TEXT NOT NULL DEFAULT '',
                reason TEXT NOT NULL DEFAULT 'technical',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
        """)
        self.conn.execute("CREATE INDEX IF NOT EXISTS idx_technical_sources_updated ON technical_sources(updated_at DESC)")
        self.conn.commit()

    def _hash(self, text, scope=""):
        payload = f"{scope}\\0{text}"
        return hashlib.sha256(payload.encode("utf-8")).hexdigest()

    def get_many(self, texts, scope="", glossary_terms=None):
        """Fetch exact-scope hits plus explicitly approved language-pair global entries."""
        found = {}
        hash_to_text = {}
        exact_hashes = []
        global_hashes = []
        pair_match = re.search(r":source=([^:]+):target=([^:]+)", scope)
        global_scope = (
            f"library:global:source={pair_match.group(1)}:target={pair_match.group(2)}"
            if pair_match else ""
        )
        for text in texts:
            digest = self._hash(text, scope)
            hash_to_text[digest] = text
            exact_hashes.append(digest)
            if global_scope:
                global_digest = self._hash(text, global_scope)
                global_hashes.append(global_digest)
                hash_to_text[global_digest] = text

        # Keep each IN query below SQLite's conservative 999-variable limit.
        for hashes, approved_only in ((exact_hashes, False), (global_hashes, True)):
            for offset in range(0, len(hashes), 400):
                batch = hashes[offset:offset + 400]
                if not batch:
                    continue
                placeholders = ",".join("?" for _ in batch)
                sql = f"SELECT src_hash, dst FROM translations WHERE src_hash IN ({placeholders})"
                if approved_only:
                    sql += " AND status='approved'"
                rows = self.conn.execute(sql, batch).fetchall()
                for digest, translated in rows:
                    source = hash_to_text.get(digest)
                    if (
                        source is None or not isinstance(translated, str)
                        or not translated.strip()
                        or not meaningful_change(source, translated)
                    ):
                        continue
                    if source is not None and not _matches_approved_glossary(
                        source, translated, glossary_terms or ()
                    ):
                        continue
                    if source not in found or approved_only:
                        found[source] = translated
        return found

    def save_many(self, pairs, scope="", source_files=None, game=""):
        if not pairs:
            return
        source_files = source_files or {}
        now = int(time.time())
        rows = [
            (self._hash(s, scope), s, d, scope, "machine", "translation", now,
             source_files.get(s, "")[:500], game[:255])
            for s, d in pairs.items()
            if is_library_player_text(s, allow_single_word=s in source_files) and isinstance(d, str) and d.strip()
            and meaningful_change(s, d)
            and is_library_player_text(d, allow_single_word=True)
        ]
        self.conn.executemany(
            """INSERT OR REPLACE INTO translations
               (src_hash, src, dst, scope, status, origin, updated_at, source_file, source_game)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            rows
        )
        self.conn.commit()

    def save_approved_many(self, pairs, source_lang="en", target_lang="tr"):
        """Publish curated deterministic translations without overwriting user corrections."""
        if not pairs:
            return
        scope = f"library:global:source={source_lang}:target={target_lang}"
        now = int(time.time())
        rows = [
            (self._hash(src, scope), src, dst, scope, "approved", "auto-curated", now)
            for src, dst in pairs.items() if src and dst
        ]
        self.conn.executemany(
            """INSERT OR IGNORE INTO translations
               (src_hash, src, dst, scope, status, origin, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)""",
            rows
        )
        self.conn.commit()

    def save_technical_sources(self, records):
        """Persist non-translatable code/resource fragments separately from translation memory."""
        if not records:
            return
        now = int(time.time())
        rows = []
        for item in records:
            snippet = str(item.get("snippet", "")).strip()
            if not snippet:
                continue
            context = str(item.get("context", ""))[:1600]
            source_file = str(item.get("source_file", ""))[:500]
            reason = str(item.get("reason", "technical"))[:80]
            digest = hashlib.sha256(
                (snippet + "\\0" + context + "\\0" + source_file).encode("utf-8")
            ).hexdigest()
            rows.append((digest, snippet[:1200], context, source_file, reason, now))
        if rows:
            self.conn.executemany(
                """INSERT INTO technical_sources
                   (fingerprint, snippet, context, source_file, reason, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?)
                   ON CONFLICT(fingerprint) DO UPDATE SET
                     context=excluded.context,
                     source_file=CASE WHEN excluded.source_file!='' THEN excluded.source_file ELSE technical_sources.source_file END,
                     reason=excluded.reason,
                     updated_at=excluded.updated_at""",
                rows
            )
            self.conn.commit()

    def close(self):
        try:
            self.conn.close()
        except Exception:
            pass

def translation_library_list_json(db_path, query="", status_filter="all", limit=250):
    """Return a bounded, searchable view of the existing translation-memory database."""
    db = TranslationMemoryDB(db_path)
    try:
        limit = max(1, min(int(limit), 500))
        query = str(query or "").strip()
        status_filter = str(status_filter or "all")
        rows = db.conn.execute(
            """SELECT src_hash, src, dst, scope, status, origin, updated_at, source_file, source_game
               FROM translations
               ORDER BY updated_at DESC, src COLLATE NOCASE"""
        ).fetchall()
        # Show imported, cross-game records too, but avoid duplicating a scoped
        # entry when it represents the same source, language pair, and translation.
        player_rows = [
            row for row in rows
            if is_library_player_text(row[1] or "", allow_single_word=bool(row[7]))
            and is_library_player_text(row[2] or "", allow_single_word=True)
            and meaningful_change(row[1] or "", row[2])
        ]
        scoped_entries = set()
        for row in player_rows:
            scope = row[3] or ""
            pair_match = re.search(r":source=([^:]+):target=([^:]+)", scope)
            if pair_match and not scope.startswith("library:global:"):
                scoped_entries.add((
                    (row[1] or "").strip().casefold(),
                    pair_match.group(1).casefold(),
                    pair_match.group(2).casefold(),
                    (row[2] or "").strip().casefold(),
                ))
        visible_rows = []
        for row in player_rows:
            scope = row[3] or ""
            pair_match = re.search(r":source=([^:]+):target=([^:]+)", scope)
            if scope.startswith("library:global:") and pair_match and (
                (row[1] or "").strip().casefold(),
                pair_match.group(1).casefold(),
                pair_match.group(2).casefold(),
                (row[2] or "").strip().casefold(),
            ) in scoped_entries:
                continue
            visible_rows.append(row)

        total = len(visible_rows)
        approved = sum(1 for row in visible_rows if row[4] == "approved")
        machine = sum(1 for row in visible_rows if row[4] == "machine")
        legacy = sum(1 for row in visible_rows if row[4] == "legacy")
        if query:
            query_folded = query.casefold()
            visible_rows = [
                row for row in visible_rows
                if query_folded in (row[1] or "").casefold()
                or query_folded in (row[2] or "").casefold()
                or query_folded in row[7].casefold() or query_folded in row[8].casefold()
            ]
        if status_filter in ("approved", "machine", "legacy"):
            visible_rows = [row for row in visible_rows if row[4] == status_filter]
        payload = {
            "total": total,
            "approved": approved,
            "machine": machine,
            "legacy": legacy,
            "entries": [
                {"hash": row[0], "source": row[1] or "", "translation": row[2] or "",
                 "scope": row[3] or "", "status": row[4] or "legacy",
                 "source_file": row[7], "source_game": row[8],
                 "origin": row[5] or "legacy", "updated_at": int(row[6] or 0)}
                for row in visible_rows[:limit]
            ]
        }
        return json.dumps(payload, ensure_ascii=False)
    finally:
        db.close()


def translation_library_export_json(db_path):
    """Export approved reusable entries and glossary terms as a portable JSON backup."""
    db = TranslationMemoryDB(db_path)
    try:
        rows = db.conn.execute(
            """SELECT src, dst, scope, status, origin, updated_at
               FROM translations
               WHERE status='approved' AND scope LIKE 'library:global:%'
               ORDER BY updated_at DESC, src COLLATE NOCASE"""
        ).fetchall()
        rows = [row for row in rows
                if (row[0] or "").strip().casefold() != (row[1] or "").strip().casefold()]
        terms = db.conn.execute(
            """SELECT src_term, dst_term, source_lang, target_lang, scope, category,
                      case_sensitive, status, context, origin, updated_at
               FROM glossary_terms
               ORDER BY updated_at DESC, src_term COLLATE NOCASE"""
        ).fetchall()
        payload = {
            "format": "red-game-translate-library-v1",
            "exported_at": int(time.time()),
            "translations": [
                {"source": row[0], "translation": row[1], "scope": row[2],
                 "status": row[3], "origin": row[4], "updated_at": int(row[5] or 0)}
                for row in rows
            ],
            "glossary": [
                {"source": row[0], "translation": row[1], "source_lang": row[2],
                 "target_lang": row[3], "scope": row[4], "category": row[5],
                 "case_sensitive": bool(row[6]), "status": row[7],
                 "context": row[8], "origin": row[9], "updated_at": int(row[10] or 0)}
                for row in terms
            ],
        }
        return json.dumps(payload, ensure_ascii=False, indent=2)
    finally:
        db.close()


def translation_library_import_json(db_path, payload_text):
    """Import a v1 library backup without accepting unknown package shapes or empty translations."""
    if not isinstance(payload_text, str) or len(payload_text.encode("utf-8")) > 10 * 1024 * 1024:
        raise ValueError("Kütüphane yedeği 10 MB sınırını aşıyor veya metin biçiminde değil.")
    try:
        payload = json.loads(payload_text)
    except (TypeError, json.JSONDecodeError) as exc:
        raise ValueError("Kütüphane dosyası geçerli JSON değil.") from exc
    if not isinstance(payload, dict) or payload.get("format") != "red-game-translate-library-v1":
        raise ValueError("Desteklenmeyen kütüphane yedeği biçimi.")
    translations = payload.get("translations", [])
    glossary = payload.get("glossary", [])
    if not isinstance(translations, list) or not isinstance(glossary, list):
        raise ValueError("Kütüphane yedeğinin kayıt listeleri geçersiz.")
    language_code = re.compile(r"^[a-z]{2,3}(?:-[A-Z]{2})?$")

    db = TranslationMemoryDB(db_path)
    imported_translations = 0
    imported_glossary = 0
    try:
        now = int(time.time())
        for item in translations[:10000]:
            if not isinstance(item, dict):
                continue
            source = str(item.get("source", "")).strip()
            target = str(item.get("translation", "")).strip()
            if (
                not source or not target or len(source) > 1200 or len(target) > 1200
                or source.casefold() == target.casefold()
            ):
                continue
            match = re.search(r":source=([^:]+):target=([^:]+)", str(item.get("scope", "")))
            source_lang = match.group(1) if match else "en"
            target_lang = match.group(2) if match else "tr"
            if not language_code.fullmatch(source_lang) or not language_code.fullmatch(target_lang):
                continue
            global_scope = f"library:global:source={source_lang}:target={target_lang}"
            db.conn.execute(
                """INSERT INTO translations
                   (src_hash, src, dst, scope, status, origin, updated_at)
                   VALUES (?, ?, ?, ?, 'approved', 'imported', ?)
                   ON CONFLICT(src_hash) DO UPDATE SET
                     dst=excluded.dst, scope=excluded.scope, status='approved',
                     origin='imported', updated_at=excluded.updated_at""",
                (db._hash(source, global_scope), source, target, global_scope, now),
            )
            imported_translations += 1

        for item in glossary[:5000]:
            if not isinstance(item, dict):
                continue
            source = str(item.get("source", "")).strip()
            target = str(item.get("translation", "")).strip()
            source_lang = str(item.get("source_lang", "en")).strip() or "en"
            target_lang = str(item.get("target_lang", "tr")).strip() or "tr"
            scope = str(item.get("scope", "global"))
            category = str(item.get("category", "contextual"))
            if not source or not target or len(source) > 160 or len(target) > 240:
                continue
            if scope not in ("global", "game") or category not in ("name", "fixed", "contextual"):
                continue
            if not language_code.fullmatch(source_lang) or not language_code.fullmatch(target_lang):
                continue
            status = "approved" if item.get("status") == "approved" else "machine"
            context = str(item.get("context", ""))[:500]
            existing = db.conn.execute(
                """SELECT id FROM glossary_terms
                   WHERE src_term=? AND source_lang=? AND target_lang=? AND scope=? AND category=? AND context=? LIMIT 1""",
                (source, source_lang, target_lang, scope, category, context),
            )
            term_id = existing.fetchone()
            if term_id is None:
                db.conn.execute(
                    """INSERT INTO glossary_terms
                       (src_term, dst_term, source_lang, target_lang, scope, category,
                        case_sensitive, status, context, origin, updated_at)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'imported', ?)""",
                    (source, target, source_lang, target_lang, scope, category,
                     int(bool(item.get("case_sensitive", False))), status, context, now),
                )
            else:
                db.conn.execute(
                    """UPDATE glossary_terms SET dst_term=?, case_sensitive=?, status=?,
                       origin='imported', updated_at=? WHERE id=?""",
                    (target, int(bool(item.get("case_sensitive", False))), status, now, term_id[0]),
                )
            imported_glossary += 1
        db.conn.commit()
        return json.dumps({
            "imported_translations": imported_translations,
            "imported_glossary": imported_glossary,
        }, ensure_ascii=False)
    finally:
        db.close()


def translation_technical_sources_list_json(db_path, query="", limit=250):
    """Return a searchable preview of protected code/resource fragments, never translation entries."""
    db = TranslationMemoryDB(db_path)
    try:
        limit = max(1, min(int(limit), 500))
        query = str(query or "").strip()
        if query:
            like = f"%{query}%"
            rows = db.conn.execute(
                """SELECT snippet, context, source_file, reason, updated_at
                   FROM technical_sources
                   WHERE snippet LIKE ? OR context LIKE ? OR source_file LIKE ? OR reason LIKE ?
                   ORDER BY updated_at DESC LIMIT ?""",
                (like, like, like, like, limit)
            ).fetchall()
        else:
            rows = db.conn.execute(
                """SELECT snippet, context, source_file, reason, updated_at
                   FROM technical_sources ORDER BY updated_at DESC LIMIT ?""",
                (limit,)
            ).fetchall()
        total = db.conn.execute("SELECT COUNT(*) FROM technical_sources").fetchone()[0]
        return json.dumps({
            "total": total,
            "entries": [
                {"snippet": row[0], "context": row[1], "source_file": row[2],
                 "reason": row[3], "updated_at": int(row[4] or 0)}
                for row in rows
            ]
        }, ensure_ascii=False)
    finally:
        db.close()


def translation_library_update(db_path, src_hash, translated, approved=True):
    """Edit one exact entry; approved entries also become reusable across games for the same language pair."""
    translated = str(translated or "").strip()
    if not translated:
        raise ValueError("Çeviri boş bırakılamaz.")
    db = TranslationMemoryDB(db_path)
    try:
        row = db.conn.execute(
            "SELECT src, scope FROM translations WHERE src_hash=?", (str(src_hash),)
        ).fetchone()
        if row is None:
            return False
        source, scope = row
        if source.strip().casefold() == translated.casefold():
            raise ValueError("Kaynakla aynı metin gerçek çeviri değildir ve onaylanamaz.")
        pair_match = re.search(r":source=([^:]+):target=([^:]+)", scope or "")
        # Legacy rows have no recoverable language scope; editing them must not
        # falsely mark them reusable across games.
        status = "approved" if approved and pair_match else ("machine" if not approved else "legacy")
        now = int(time.time())
        db.conn.execute(
            "UPDATE translations SET dst=?, status=?, origin='user', updated_at=? WHERE src_hash=?",
            (translated, status, now, str(src_hash))
        )
        if pair_match:
            global_scope = f"library:global:source={pair_match.group(1)}:target={pair_match.group(2)}"
            global_hash = db._hash(source, global_scope)
            if approved:
                db.conn.execute(
                    """INSERT OR REPLACE INTO translations
                       (src_hash, src, dst, scope, status, origin, updated_at)
                       VALUES (?, ?, ?, ?, 'approved', 'user', ?)""",
                    (global_hash, source, translated, global_scope, now)
                )
            else:
                db.conn.execute("DELETE FROM translations WHERE src_hash=?", (global_hash,))
        db.conn.commit()
        return True
    finally:
        db.close()


def translation_library_delete(db_path, src_hash):
    db = TranslationMemoryDB(db_path)
    try:
        row = db.conn.execute(
            "SELECT src, scope, status FROM translations WHERE src_hash=?", (str(src_hash),)
        ).fetchone()
        if row is None:
            return False
        source, scope, status = row
        db.conn.execute("DELETE FROM translations WHERE src_hash=?", (str(src_hash),))
        pair_match = re.search(r":source=([^:]+):target=([^:]+)", scope or "")
        if pair_match and (status == "approved" or (scope or "").startswith("library:global:")):
            global_scope = f"library:global:source={pair_match.group(1)}:target={pair_match.group(2)}"
            db.conn.execute(
                "DELETE FROM translations WHERE src_hash=?",
                (db._hash(source, global_scope),)
            )
        db.conn.commit()
        return True
    finally:
        db.close()



def translation_glossary_list_json(db_path, query="", status_filter="all", scope_filter="all", limit=250):
    """Return a bounded searchable glossary view; records stay on SQLite, not in RAM."""
    db = TranslationMemoryDB(db_path)
    try:
        limit = max(1, min(int(limit), 500))
        query = str(query or "").strip()
        where, args = [], []
        if query:
            where.append("(src_term LIKE ? OR dst_term LIKE ? OR context LIKE ?)")
            args.extend([f"%{query}%", f"%{query}%", f"%{query}%"])
        if status_filter in ("approved", "machine"):
            where.append("status=?")
            args.append(status_filter)
        if scope_filter in ("global", "game"):
            where.append("scope=?")
            args.append(scope_filter)
        clause = (" WHERE " + " AND ".join(where)) if where else ""
        total = db.conn.execute("SELECT COUNT(*) FROM glossary_terms").fetchone()[0]
        approved = db.conn.execute("SELECT COUNT(*) FROM glossary_terms WHERE status='approved'").fetchone()[0]
        rows = db.conn.execute(
            "SELECT id, src_term, dst_term, source_lang, target_lang, scope, category, "
            "case_sensitive, status, context, updated_at FROM glossary_terms"
            + clause + " ORDER BY updated_at DESC, src_term COLLATE NOCASE LIMIT ?",
            args + [limit]
        ).fetchall()
        return json.dumps({
            "total": total, "approved": approved,
            "entries": [{
                "id": row[0], "source": row[1], "translation": row[2],
                "source_lang": row[3], "target_lang": row[4], "scope": row[5],
                "category": row[6], "case_sensitive": bool(row[7]),
                "status": row[8], "context": row[9], "updated_at": int(row[10] or 0)
            } for row in rows]
        }, ensure_ascii=False)
    finally:
        db.close()


def translation_glossary_upsert(db_path, src_term, dst_term, source_lang="en",
                                target_lang="tr", scope="global", category="contextual",
                                case_sensitive=False, approved=False, context=""):
    """Create/update a glossary term. Only approved name/fixed terms are enforced."""
    source = str(src_term or "").strip()
    target = str(dst_term or "").strip()
    if not source or not target:
        raise ValueError("Kaynak ve karşılık alanları boş bırakılamaz.")
    if len(source) > 160 or len(target) > 240:
        raise ValueError("Terim uzunluğu sınırı aşıldı.")
    if scope not in ("global", "game"):
        raise ValueError("Geçersiz sözlük kapsamı.")
    if category not in ("name", "fixed", "contextual"):
        raise ValueError("Geçersiz terim kategorisi.")
    if len(str(context or "")) > 500:
        raise ValueError("Bağlam notu 500 karakterden uzun olamaz.")
    db = TranslationMemoryDB(db_path)
    try:
        row = db.conn.execute(
            """SELECT id FROM glossary_terms WHERE src_term=? AND source_lang=?
               AND target_lang=? AND scope=? AND category=? AND context=? LIMIT 1""",
            (source, source_lang, target_lang, scope, category, str(context or ""))
        ).fetchone()
        now = int(time.time())
        status = "approved" if approved else "machine"
        if row:
            db.conn.execute(
                """UPDATE glossary_terms SET dst_term=?, case_sensitive=?, status=?,
                   origin='user', updated_at=? WHERE id=?""",
                (target, int(bool(case_sensitive)), status, now, row[0])
            )
            term_id = row[0]
        else:
            cur = db.conn.execute(
                """INSERT INTO glossary_terms
                   (src_term, dst_term, source_lang, target_lang, scope, category,
                    case_sensitive, status, context, origin, updated_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'user', ?)""",
                (source, target, source_lang, target_lang, scope, category,
                 int(bool(case_sensitive)), status, str(context or ""), now)
            )
            term_id = cur.lastrowid
        db.conn.commit()
        return int(term_id)
    finally:
        db.close()


def translation_glossary_learn_preserved_names(db_path, names, source_lang="en", target_lang="tr"):
    """Auto-approve only declared character names preserved verbatim from the game script."""
    safe_names = sorted({str(name).strip() for name in (names or [])})[:100]
    safe_names = [name for name in safe_names
                  if re.fullmatch(r"[A-Z][A-Za-z0-9_-]{1,30}", name)
                  and name not in COMMON_ENGLISH_STARTERS
                  and name.lower() not in COMMON_GAME_TERMS]
    if not safe_names:
        return 0
    db = TranslationMemoryDB(db_path)
    learned = 0
    try:
        now = int(time.time())
        for name in safe_names:
            existing = db.conn.execute(
                """SELECT dst_term FROM glossary_terms WHERE src_term=? AND source_lang=?
                   AND target_lang=? AND scope='global' AND category='name' LIMIT 1""",
                (name, source_lang, target_lang)
            ).fetchone()
            if existing and existing[0] != name:
                continue
            cur = db.conn.execute(
                """INSERT OR IGNORE INTO glossary_terms
                   (src_term, dst_term, source_lang, target_lang, scope, category,
                    case_sensitive, status, context, origin, updated_at)
                   VALUES (?, ?, ?, ?, 'global', 'name', 1, 'approved',
                           'Character name preserved from game script', 'auto-preserved-name', ?)""",
                (name, name, source_lang, target_lang, now)
            )
            learned += max(0, cur.rowcount)
        db.conn.commit()
        return learned
    finally:
        db.close()


def translation_glossary_delete(db_path, term_id):
    db = TranslationMemoryDB(db_path)
    try:
        cur = db.conn.execute("DELETE FROM glossary_terms WHERE id=?", (int(term_id),))
        db.conn.commit()
        return cur.rowcount > 0
    finally:
        db.close()


def translation_glossary_get_approved(db_path, source_lang="en", target_lang="tr",
                                       scope="global", limit=500):
    """Load only a bounded set of approved glossary rows matching the active language pair."""
    db = TranslationMemoryDB(db_path)
    try:
        rows = db.conn.execute(
            """SELECT src_term, dst_term, category, case_sensitive
               FROM glossary_terms
               WHERE source_lang=? AND target_lang=? AND status='approved'
                 AND scope IN ('global', ?)
               ORDER BY CASE WHEN scope=? THEN 0 ELSE 1 END, LENGTH(src_term) DESC
               LIMIT ?""",
            (source_lang, target_lang, scope, scope, max(1, min(int(limit), 500)))
        ).fetchall()
        return [{
            "src_term": row[0], "dst_term": row[1], "category": row[2],
            "case_sensitive": bool(row[3])
        } for row in rows]
    finally:
        db.close()


def diagnose_exception(exc):
    raw = str(exc)
    err_type = type(exc).__name__

    if any(marker in raw for marker in (
        "Gerçek Türkçe çeviri üretilmedi",
        "çevrilebilir oyun metni çıkarılamadı",
        "hiçbir metni kaynak metinden farklı çevirmedi",
        "kalıcı bir değişiklik oluşmadı",
    )):
        return (
            "[HATA TÜRÜ: Gerçek çeviri çıktısı yok]\n"
            f"• SEBEP: {raw}\n"
            "• SONUÇ: APK yeniden paketlenmedi veya imzalanmadı; değişmemiş dosya başarı olarak sunulmadı.\n"
            "• YAPILACAK: Çevrilebilir metin içeren bir oyun ve kullanılabilir bir çeviri motoru seçin. Model çıkarım testi yalnızca çıktı üretildiğini kontrol eder; Türkçe kalitesini doğrulamaz."
        )
    if isinstance(exc, zipfile.BadZipFile) or "not a zip file" in raw.lower():
        return (
            f"[HATA TÜRÜ: Bozuk Arşiv ({err_type})]\n"
            "• SEBEP: Seçtiğiniz APK veya model ZIP dosyası yarım inmiş, bozulmuş ya da gerçek bir arşiv formatında değil.\n"
            "• ÇÖZÜM: Dosyayı yeniden indirin ve ZIP/APK boyutunun 0 MB olmadığından emin olun."
        )
    if ".onnx" in raw or "sözlük" in raw.lower() or "vocab" in raw.lower():
        return (
            "[HATA TÜRÜ: Eksik Çevrimdışı Model Dosyası]\n"
            "• SEBEP: İçe aktarılan ZIP paketinde '.onnx' model dosyaları veya 'vocab.json' sözlük dosyası bulunamadı.\n"
            "• ÇÖZÜM: Desteklenen paket yapısında encoder, decoder ve vocab/tokenizer JSON dosyalarının aynı model klasöründe olduğundan emin olun."
        )
    if "Geçerli model bulunamadı" in raw or "ONNX modeli eksik" in raw or "Tokenizer" in raw:
        return (
            "[HATA TÜRÜ: Çevrimdışı Model Uyumsuzluğu]\n"
            "• SEBEP: Model dosyaları mevcut olsa da beklenen encoder/decoder/tokenizer yapısı eşleşmiyor olabilir.\n"
            "• ÇÖZÜM: Modeller sekmesinde seçili modeli gerçek çeviri testiyle doğrulayın; başarısızsa doğru dil çifti ve desteklenen ONNX dışa aktarımını kullanın."
        )
    if "Henüz harici bir model" in raw:
        return (
            "[HATA TÜRÜ: Model Seçilmedi]\n"
            "• SEBEP: 'Çevrimdışı Yerel AI' seçeneğini işaretlediniz ancak cihaz hafızasında henüz yüklü bir model yok.\n"
            "• ÇÖZÜM: Önce 'Modeller' sekmesinden model ZIP dosyasını yükleyin veya alttaki butondan 'Çevrimiçi Motor'a geçin."
        )
    if "XP3" in raw.upper() or "KIRIKIRI" in raw.upper():
        return (
            f"[HATA TÜRÜ: Kirikiri / XP3 Uyumluluğu ({err_type})]\n"
            f"• SEBEP: {raw}\n"
            "• ÇÖZÜM: Kaynak arşiv korunmuştur. Bu sürüm standart, şifresiz XP3 indexleri ile zlib/raw .ks segmentlerini işler; özel şifreleme veya bilinmeyen index biçimleri için ayrı uyumluluk gerekir."
        )
    if "Desteklenmeyen APK yapısı" in raw:
        return (
            "[HATA TÜRÜ: Uyumsuz Oyun Motoru]\n"
            "• SEBEP: Bu APK içinde desteklenen motor klasörleri bulunamadı.\n"
            "• ÇÖZÜM: Şu anki ayrıştırıcılar Ren'Py, HTML, RPG Maker MV/MZ, TyranoScript, JSON tabanlı VN, Kirikiri XP3 ve RPG Maker XP/VX/Ace biçimlerini hedefler. Diğer motorlar için ayrı bir dosya ayrıştırıcısı gerekir."
        )
    if "Google Translate ücretsiz uç noktasına" in raw:
        return (
            "[HATA TÜRÜ: Çevrimiçi Çeviri Sunucusuna Erişilemiyor]\n"
            "• SEBEP: Ücretsiz Google Translate uç noktası yanıt vermedi veya istek sınırına takıldı.\n"
            "• ÇÖZÜM: Bir süre bekleyip yeniden deneyin ya da çevrimdışı modelinizi gerçek çeviri testiyle doğrulayın. Kaydedilmiş çeviri hafızası korunur."
        )
    if "Connection" in err_type or "Timeout" in err_type or "Max retries" in raw or "NameResolutionError" in raw:
        return (
            f"[HATA TÜRÜ: İnternet Bağlantı Sorunu ({err_type})]\n"
            "• SEBEP: Çevrimiçi çeviri sunucusuna ulaşılamadı veya bağlantınız işlem sırasında koptu.\n"
            "• ÇÖZÜM: Daha önce SQLite'a kaydedilmiş çeviriler korunur; son tamamlanmamış grup yeniden çevrilebilir. Bağlantı düzeldikten sonra tekrar deneyin."
        )
    if isinstance(exc, MemoryError) or "OutOfMemory" in raw or "No space" in raw or "ENOSPC" in raw:
        return (
            "[HATA TÜRÜ: Yetersiz RAM veya Depolama Belleği]\n"
            "• SEBEP: Büyük boyutlu oyun dosyası çıkartılırken telefon belleği veya geçici alan doldu.\n"
            "• ÇÖZÜM: Geçici çalışma alanında yeterli boş alan açın. Uygulama yeniden denendiğinde geçici dosyaları tekrar oluşturacaktır."
        )
    if isinstance(exc, PermissionError) or "Permission denied" in raw:
        return (
            "[HATA TÜRÜ: Depolama İzin Hatası]\n"
            "• SEBEP: Uygulamanın geçici çalışma klasörüne veya hedef APK dizinine yazma izni engellendi.\n"
            "• ÇÖZÜM: Üstteki 'Depolama: İzin Ver' butonundan 'Tüm Dosyalara Erişim' iznini onaylayın."
        )

    return (
        f"[HATA TÜRÜ: Beklenmeyen Sistem Hatası ({err_type})]\n"
        f"• SEBEP: İşlem sırasında teknik bir istisna oluştu -> {raw}\n"
        "• ÇÖZÜM: Alttaki 'Otomatik Onar ve Tekrar Dene' butonuna basın veya teknik dökümü inceleyin.\n"
        f"• DETAY: {traceback.format_exc(limit=2).strip()}"
    )


class TagAndNameProtector:
    def __init__(self, extra_names=None, glossary_terms=None):
        self.tag_pattern = re.compile(r'(\[[^\[\]]+\]|\{[^{}]+\}|<[^>]+>|\n|\\r|\\t|%\([^)]+\)[a-zA-Z]|%%|%\d+\$[sdif]|%[sdif])')
        self.extra_names = set(extra_names or [])
        self.glossary_terms = [
            item for item in (glossary_terms or [])
            if item.get("src_term") and item.get("dst_term")
            and item.get("category") in ("name", "fixed")
        ]

    def _mask_proper_nouns(self, text, tokens):
        # Only approved names/fixed terms are enforced; contextual words remain model-decided.
        for item in sorted(self.glossary_terms, key=lambda value: len(value["src_term"]), reverse=True):
            source = item["src_term"].strip()
            target = item["dst_term"].strip()
            if len(source) < 2 or not target:
                continue
            flags = 0 if item.get("case_sensitive") else re.IGNORECASE
            pat = re.compile(rf'(?<!\w){re.escape(source)}(?!\w)', flags)
            def _rep_glossary(_match, replacement=target):
                tokens.append(replacement)
                return f" __XTAG{len(tokens)-1}__ "
            text = pat.sub(_rep_glossary, text)

        for name in sorted(self.extra_names, key=len, reverse=True):
            if name not in text:
                continue
            if len(name) >= 2:
                pat = re.compile(rf'(?<!\w){re.escape(name)}(?!\w)')
                def _rep_known(m):
                    tokens.append(m.group(0))
                    return f" __XTAG{len(tokens)-1}__ "
                text = pat.sub(_rep_known, text)

        if getattr(self, "structured", False):
            return text
        word_pat = re.compile(r'(?<=[a-z,;:\s"\'])\b([A-Z][a-z]{2,})\b')
        def _rep_cap(m):
            w = m.group(1)
            if w in COMMON_ENGLISH_STARTERS or w.lower() in COMMON_GAME_TERMS:
                return w
            tokens.append(w)
            return f" __XTAG{len(tokens)-1}__ "

        return word_pat.sub(_rep_cap, text)

    def mask(self, text):
        tokens = []

        def replacer(match):
            tokens.append(match.group(0))
            return f" __XTAG{len(tokens)-1}__ "

        masked = self.tag_pattern.sub(replacer, text)
        masked = self._mask_proper_nouns(masked, tokens)
        return masked, tokens

    def unmask(self, text, tokens, original=None):
        # A model/provider may drop or duplicate placeholders. Never write a
        # structurally damaged sentence back into a game script.
        fallback = original if original is not None else text
        restored = restore_protected_tokens(text, fallback, tokens)
        if original is not None:
            directives = r"\[[^\]]*\]|\{[^}]*\}|[\[\]{}]"
            if re.findall(directives, original) != re.findall(directives, restored):
                return original
        return restored

class OfflineModelManager:
    def __init__(self, models_dir):
        self.limit_splits = 0
        self.limit_skipped = 0
        self.models_dir = models_dir
        os.makedirs(self.models_dir, exist_ok=True)
        self.vocab = {}
        self.id_to_token = {}
        self.simple_dict = {}
        self.encoder_path = None
        self.decoder_path = None
        self.eos_id = 0
        self.pad_id = 58100
        self.decoder_start_id = 58100
        self.unk_id = 1
        self.max_piece_len = 16
        self._ort_env = None
        self._encoder_session = None
        self._decoder_session = None
        self._session_options = []
        self._toz_config = None
        self._toz_tokenizer = None
        self._toz_algorithm = None
        self._toz_target_tag_id = None

    def import_model_zip(self, zip_path):
        """Safely extract and structurally validate a model package before activating it."""
        max_package_size = 2 * 1024 * 1024 * 1024
        max_file_size = 1 * 1024 * 1024 * 1024
        max_entries = 2000
        max_ratio = 1000
        if os.path.getsize(zip_path) > max_package_size:
            raise ValueError("Model ZIP paketi 2 GB sınırını aşıyor.")
        base_name = os.path.splitext(os.path.basename(zip_path))[0]
        if base_name == "imported_model":
            base_name = "opus_mt_en_tr"
        target_dir = os.path.realpath(os.path.join(self.models_dir, base_name))
        base_dir = os.path.realpath(self.models_dir)
        if os.path.commonpath((base_dir, target_dir)) != base_dir:
            raise ValueError("Model klasör adı güvenli değil.")

        staging_dir = target_dir + ".importing"
        if os.path.exists(staging_dir):
            shutil.rmtree(staging_dir, ignore_errors=True)
        os.makedirs(staging_dir, exist_ok=True)

        try:
            with zipfile.ZipFile(zip_path, "r") as zf:
                members = zf.infolist()
                if len(members) > max_entries:
                    raise ValueError("Model ZIP paketi 2000 dosya sınırını aşıyor.")
                total_size = 0
                for info in members:
                    normalized = info.filename.replace("\\", "/")
                    parts = normalized.split("/")
                    if (
                        normalized.startswith("/")
                        or any(part in ("", ".", "..") for part in parts if part != "")
                        or (len(normalized) > 1 and normalized[1] == ":")
                    ):
                        raise ValueError(f"ZIP içinde güvenli olmayan yol var: {info.filename}")
                    mode = (info.external_attr >> 16) & 0xFFFF
                    if stat.S_ISLNK(mode):
                        raise ValueError(f"ZIP sembolik bağlantı içeriyor: {info.filename}")
                    if info.file_size > max_file_size:
                        raise ValueError(f"Model ZIP içindeki dosya izin verilen boyutu aşıyor: {info.filename}")
                    total_size += info.file_size
                    if total_size > max_package_size:
                        raise ValueError("Model ZIP açıldığında 2 GB sınırını aşıyor.")
                    if info.file_size and info.compress_size == 0:
                        raise ValueError(f"Model ZIP girdisinin sıkıştırma boyutu geçersiz: {info.filename}")
                    if info.file_size and info.compress_size and info.file_size / info.compress_size > max_ratio:
                        raise ValueError(f"Model ZIP girdisi şüpheli sıkıştırma oranına sahip: {info.filename}")

                    destination = os.path.realpath(os.path.join(staging_dir, *parts))
                    if os.path.commonpath((os.path.realpath(staging_dir), destination)) != os.path.realpath(staging_dir):
                        raise ValueError(f"ZIP dışına çıkan dosya engellendi: {info.filename}")
                    if info.is_dir():
                        os.makedirs(destination, exist_ok=True)
                        continue
                    os.makedirs(os.path.dirname(destination), exist_ok=True)
                    with zf.open(info, "r") as src, open(destination, "wb") as dst:
                        shutil.copyfileobj(src, dst)

            onnx_files = glob.glob(os.path.join(staging_dir, "**", "*.onnx"), recursive=True)
            json_files = glob.glob(os.path.join(staging_dir, "**", "*.json"), recursive=True)
            if onnx_files:
                has_encoder = any("encoder" in os.path.basename(p).lower() for p in onnx_files)
                has_decoder = any(
                    "decoder" in os.path.basename(p).lower()
                    and "with_past" not in os.path.basename(p).lower()
                    for p in onnx_files
                )
                has_vocab = any(
                    "vocab" in os.path.basename(p).lower()
                    or "tokenizer" in os.path.basename(p).lower()
                    for p in json_files
                )
                has_toz_config = False
                for config_path in json_files:
                    try:
                        with open(config_path, "r", encoding="utf-8") as config_file:
                            config_data = json.load(config_file)
                        if (
                            config_data.get("model") == "TozAI/Toz-Cevir-1"
                            and config_data.get("tokenizer_file") == "tokenizer.model"
                            and os.path.isfile(os.path.join(staging_dir, "tokenizer.model"))
                        ):
                            has_toz_config = True
                            break
                    except (OSError, ValueError, AttributeError):
                        continue
                if not (has_encoder and has_decoder and (has_vocab or has_toz_config)):
                    raise FileNotFoundError(
                        "ONNX paketi eksik: encoder, decoder ve desteklenen tokenizer/config birlikte bulunmalı."
                    )
            elif not any(
                os.path.basename(p).lower() not in ("config.json", "tokenizer.json")
                and "vocab" not in os.path.basename(p).lower()
                for p in json_files
            ):
                raise FileNotFoundError(
                    "Paket kullanılabilir bir ONNX modeli veya düz çeviri sözlüğü içermiyor."
                )

            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.replace(staging_dir, target_dir)
            return target_dir
        except Exception as exc:
            shutil.rmtree(staging_dir, ignore_errors=True)
            raise RuntimeError(diagnose_exception(exc)) from exc

    def load_active_model(self, model_name=None):
        """Load exactly one model directory; never mix vocabularies from different models."""
        self.close()
        self.vocab.clear()
        self.id_to_token.clear()
        self.simple_dict.clear()
        self.encoder_path = None
        self.decoder_path = None
        self._toz_config = None
        self._toz_tokenizer = None
        self._toz_algorithm = None
        self._toz_target_tag_id = None

        if model_name:
            base = os.path.realpath(self.models_dir)
            if model_name == os.path.basename(os.path.normpath(self.models_dir)):
                root = base
            else:
                root = os.path.realpath(os.path.join(base, model_name))
            if os.path.commonpath((base, root)) != base or not os.path.isdir(root):
                raise FileNotFoundError("Seçilen çevrimdışı model klasörü bulunamadı.")
            candidate_roots = [root]
        else:
            candidate_roots = sorted(
                [p.path for p in os.scandir(self.models_dir) if p.is_dir()],
                key=lambda p: os.path.getmtime(p),
                reverse=True,
            )
            candidate_roots.append(self.models_dir)

        selected_root = None
        selected_files = None
        for root in candidate_roots:
            onnx_files = glob.glob(os.path.join(root, "**", "*.onnx"), recursive=True)
            json_files = glob.glob(os.path.join(root, "**", "*.json"), recursive=True)
            has_encoder = any("encoder" in os.path.basename(p).lower() for p in onnx_files)
            has_decoder = any(
                "decoder" in os.path.basename(p).lower()
                and "with_past" not in os.path.basename(p).lower()
                for p in onnx_files
            )
            has_vocab = any(
                "vocab" in os.path.basename(p).lower()
                or "tokenizer" in os.path.basename(p).lower()
                for p in json_files
            )
            has_toz_config = False
            for config_path in json_files:
                try:
                    with open(config_path, "r", encoding="utf-8") as config_file:
                        config_data = json.load(config_file)
                    if (
                        config_data.get("model") == "TozAI/Toz-Cevir-1"
                        and config_data.get("tokenizer_file") == "tokenizer.model"
                        and os.path.isfile(os.path.join(root, "tokenizer.model"))
                    ):
                        has_toz_config = True
                        break
                except (OSError, ValueError, AttributeError):
                    continue
            has_dictionary = any(
                os.path.basename(p).lower() not in ("config.json", "tokenizer.json")
                and "vocab" not in os.path.basename(p).lower()
                for p in json_files
            )
            if (has_encoder and has_decoder and (has_vocab or has_toz_config)) or (not onnx_files and has_dictionary):
                selected_root = root
                selected_files = (onnx_files, json_files)
                break

        if selected_root is None or selected_files is None:
            raise FileNotFoundError(
                "Geçerli model bulunamadı. ONNX için encoder, decoder ve tokenizer/vocab dosyaları gerekir."
            )

        onnx_files, json_files = selected_files
        for of in onnx_files:
            low = os.path.basename(of).lower()
            if "encoder" in low:
                self.encoder_path = of
            elif "decoder" in low and "with_past" not in low:
                self.decoder_path = of

        for jf in json_files:
            low = os.path.basename(jf).lower()
            try:
                with open(jf, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if "config" in low and isinstance(data, dict):
                    self.eos_id = int(data.get("eos_token_id", self.eos_id))
                    self.pad_id = int(data.get("pad_token_id", self.pad_id))
                    self.decoder_start_id = int(data.get("decoder_start_token_id", self.pad_id))
                    if data.get("model") == "TozAI/Toz-Cevir-1":
                        self._toz_config = data
                        self._toz_target_tag_id = int(data.get("target_tag_id", -1))
                elif "vocab" in low and isinstance(data, dict):
                    for k, v in data.items():
                        if isinstance(v, int):
                            self.vocab[str(k)] = int(v)
                            self.id_to_token[int(v)] = str(k)
                elif "tokenizer" in low and isinstance(data, dict):
                    model_vocab = data.get("model", {}).get("vocab", {})
                    if isinstance(model_vocab, dict):
                        for k, v in model_vocab.items():
                            if isinstance(v, int):
                                self.vocab[str(k)] = int(v)
                                self.id_to_token[int(v)] = str(k)
                elif isinstance(data, dict) and not onnx_files:
                    self.simple_dict.update({
                        str(k).lower(): str(v)
                        for k, v in data.items()
                        if isinstance(v, str)
                    })
            except (OSError, ValueError, TypeError):
                continue

        if self.encoder_path and (not self.decoder_path or (not self.vocab and not self._toz_config)):
            raise RuntimeError(
                "ONNX modeli eksik: encoder, decoder ve desteklenen vocab/tokenizer birlikte bulunmalı."
            )
        if self._toz_config is not None:
            # Prefer the manifest-selected quantized graphs; retain FP32 as fallback.
            preferred_encoder = os.path.join(selected_root, self._toz_config.get("encoder_file", "encoder.onnx"))
            preferred_decoder = os.path.join(selected_root, self._toz_config.get("decoder_file", "decoder.onnx"))
            if os.path.isfile(preferred_encoder) and os.path.isfile(preferred_decoder):
                self.encoder_path = preferred_encoder
                self.decoder_path = preferred_decoder
            if self._toz_target_tag_id is None or self._toz_target_tag_id < 0:
                raise RuntimeError("Töz tokenizer hedef dil etiketi config.json içinde bulunamadı.")
            tokenizer_file = self._toz_config.get("tokenizer_file", "tokenizer.model")
            tokenizer_path = os.path.join(selected_root, tokenizer_file)
            if not os.path.isfile(tokenizer_path):
                raise FileNotFoundError("Töz SentencePiece tokenizer.model dosyası bulunamadı.")
            from java import jclass
            Paths = jclass("java.nio.file.Paths")
            SentencePieceModel = jclass("com.sentencepiece.Model")
            SentencePieceAlgorithm = jclass("com.sentencepiece.SentencePieceAlgorithm")
            Scoring = jclass("com.sentencepiece.Scoring")
            self._toz_tokenizer = SentencePieceModel.parseFrom(Paths.get(tokenizer_path))
            self._toz_algorithm = SentencePieceAlgorithm(True, Scoring.HIGHEST_SCORE)
        if self.vocab:
            self.unk_id = self.vocab.get("<unk>", 1)
            self.max_piece_len = min(20, max((len(k) for k in self.vocab.keys()), default=16))
        if not self.encoder_path and not self.simple_dict:
            raise RuntimeError("Seçilen klasörde kullanılabilir bir ONNX modeli veya sözlük bulunamadı.")
        return selected_root

    def _encode_text(self, text):
        if self._toz_tokenizer is not None:
            normalized = unicodedata.normalize("NFKC", str(text)).strip()
            normalized = re.sub(r"\s+", " ", normalized)
            prepared = "▁" + normalized.replace(" ", "▁") if normalized else ""
            from java import jclass
            return jclass("com.ceviri.oyun.OnnxGreedy").encode(
                self._toz_tokenizer, self._toz_algorithm, prepared, self._toz_target_tag_id, self.eos_id)
        normalized = "▁" + re.sub(r"\s+", "▁", text.strip())
        ids = []
        i = 0
        n = len(normalized)
        while i < n:
            matched_id = None
            end_limit = min(n, i + self.max_piece_len)
            for j in range(end_limit, i, -1):
                sub = normalized[i:j]
                if sub in self.vocab:
                    matched_id = self.vocab[sub]
                    i = j
                    break
            if matched_id is None:
                ids.append(self.unk_id)
                i += 1
            else:
                ids.append(matched_id)
        return ids + [self.eos_id]

    def _decode_ids(self, ids):
        if self._toz_tokenizer is not None:
            from java import jclass
            return str(jclass("com.ceviri.oyun.OnnxGreedy").decode(
                self._toz_tokenizer, ids, self.decoder_start_id, self.eos_id, self.pad_id))
        skip_ids = {self.eos_id, self.pad_id, self.decoder_start_id}
        pieces = [self.id_to_token.get(i, "") for i in ids if i not in skip_ids]
        raw = "".join(pieces)
        raw = raw.replace("</s>", "").replace("<pad>", "").replace("<unk>", "")
        return raw.replace("▁", " ").strip()

    def _run_onnx_translate(self, lines):
        from java import jclass

        OrtEnvironment = jclass("ai.onnxruntime.OrtEnvironment")

        if self._ort_env is None:
            self._ort_env = OrtEnvironment.getEnvironment()
        env = self._ort_env
        if self._encoder_session is None or self._decoder_session is None:
            OrtSessionOptions = jclass("ai.onnxruntime.OrtSession$SessionOptions")
            options_class = jclass("ai.onnxruntime.OrtSession$SessionOptions$OptLevel")

            def create_optimized_session(model_path):
                options = OrtSessionOptions()
                try:
                    # Full graph optimization is safe for the model's existing operators.
                    try:
                        options.setOptimizationLevel(options_class.ALL_OPT)
                    except Exception:
                        pass
                    try:
                        options.setMemoryPatternOptimization(True)
                    except Exception:
                        pass
                    try:
                        options.setInterOpNumThreads(1)
                    except Exception:
                        pass
                    session = env.createSession(model_path, options)
                    # Keep options alive for the entire lifetime of their sessions.
                    self._session_options.append(options)
                    return session
                except Exception:
                    try:
                        options.close()
                    except Exception:
                        pass
                    raise

            try:
                if self._encoder_session is None:
                    self._encoder_session = create_optimized_session(self.encoder_path)
                if self._decoder_session is None:
                    self._decoder_session = create_optimized_session(self.decoder_path)
            except Exception:
                self.close()
                raise
        enc_session = self._encoder_session
        dec_session = self._decoder_session

        greedy = jclass("com.ceviri.oyun.OnnxGreedy")
        def infer(text):
            ids = self._encode_text(text)
            max_input = int((self._toz_config or {}).get("max_source_tokens", 254))
            if len(ids) > max_input:
                return None
            generated = greedy.run(env, enc_session, dec_session, ids,
                                   self.decoder_start_id, self.eos_id, 256)
            if not len(generated):
                return None
            return self._decode_ids(generated) or None

        results = []
        for line in lines:
            if not line.strip():
                results.append(line)
                continue
            result, splits, skipped = recover_line(line, infer)
            self.limit_splits += int(bool(splits))
            self.limit_skipped += int(skipped)
            results.append(result)
        return results

    def close(self):
        for session_name in ("_decoder_session", "_encoder_session"):
            session = getattr(self, session_name, None)
            if session is not None:
                try:
                    session.close()
                except Exception:
                    pass
                setattr(self, session_name, None)
        for options in self._session_options:
            try:
                options.close()
            except Exception:
                pass
        self._session_options = []
        self._ort_env = None

    def __del__(self):
        try:
            self.close()
        except Exception:
            pass

    def translate_lines(self, lines):
        if not self.encoder_path and not self.simple_dict:
            self.load_active_model()
        if self.encoder_path:
            if not self.decoder_path or not (self.vocab or self._toz_tokenizer is not None):
                raise RuntimeError("ONNX decoder veya tokenizer hazır değil.")
            return self._run_onnx_translate(lines)

        translated = []
        for line in lines:
            key = line.strip().lower()
            if key in self.simple_dict:
                translated.append(self.simple_dict[key])
            else:
                translated.append(line)
        return translated


def _emit_progress(log_cb, pct, title, detail=""):
    if log_cb is None:
        return
    try:
        log_cb.onProgress(int(pct), str(title), str(detail))
    except Exception:
        pass


def _translate_online_batch_resilient(batch_items, source_lang='en', target_lang='tr', provider='google'):
    if provider == 'mymemory':
        results = {}
        for orig, masked in batch_items:
            done = False
            for attempt in range(3):
                try:
                    translator = MyMemoryTranslator(source=source_lang, target=target_lang)
                    translated = translator.translate(masked)
                    if translated and translated.strip():
                        results[orig] = translated.strip()
                        done = True
                        break
                except Exception:
                    time.sleep(1.0 + attempt)
            if not done:
                raise RuntimeError(
                    'MyMemory ücretsiz çeviri servisine ulaşılamadı. Bağlantıyı kontrol edip tekrar deneyin.'
                )
        return results

    translator = GoogleTranslator(source=source_lang, target=target_lang)
    sep = "\n|||S|||\n"
    joined = sep.join(item[1] for item in batch_items)
    results = {}

    for attempt in range(3):
        try:
            if len(joined) <= 4500:
                res = translator.translate(joined)
                parts = [p.strip() for p in re.split(r'\|\|\|\s*S\s*\|\|\|', res)]
                if len(parts) == len(batch_items):
                    for (orig, _), tr_text in zip(batch_items, parts):
                        results[orig] = tr_text if tr_text else orig
                    return results
            break
        except Exception:
            time.sleep(1.5 * (attempt + 1))

    for orig, masked in batch_items:
        done = False
        for attempt in range(2):
            try:
                r = translator.translate(masked)
                results[orig] = r if r else masked
                done = True
                break
            except Exception:
                time.sleep(1.0)
        if not done:
            raise RuntimeError(
                "Google Translate ücretsiz uç noktasına bu metin için ulaşılamadı; "
                "çeviri sessizce atlanmadı. İnternet bağlantısını kontrol edip yeniden deneyin."
            )
    return results


def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", log_cb=None, model_name=None, source_lang="en", target_lang="tr", provider="google", model_manager=None, source_files=None, metrics=None, game="", character_names=(), gamet=None):
    if not lines:
        return []
    input_lines = list(lines)
    db_path = os.path.join(os.path.dirname(models_dir), "translation_memory.db")
    source_files = source_files or {}
    records = []
    patterns = (
        ("resource_or_file_name", r"(?i)\b[\w.-]+\.(?:ttf|otf|woff2?|png|jpe?g|webp|svg|ogg|mp3|wav|mp4|json|xml|css|js|py|rpyc?|apk|dex|so)\b"),
        ("property_or_dotted_identifier", r"\b[A-Za-z_]\w*\.[A-Za-z_]\w*\b"),
        ("snake_case_identifier", r"\b[A-Za-z_]\w*_[A-Za-z0-9_]+\b"),
        ("dynamic_placeholder", r"\[[^\[\]]+\]|\{[^{}]+\}|%\([^)]+\)[a-zA-Z]"),
        ("code_statement", r"^(?:def |class |import |init |label |screen |transform |translate |python:|stop music |stop sound |group |not |_\().*"),
    )
    for line in input_lines:
        for reason, pattern in patterns:
            for snippet in re.findall(pattern, line):
                records.append(dict(snippet=snippet, context=line,
                                    source_file=source_files.get(line, ""), reason=reason))
    if records:
        archive_db = TranslationMemoryDB(db_path)
        try:
            archive_db.save_technical_sources(records)
        finally:
            archive_db.close()
    # Preserve positional alignment, but never translate or store technical strings.
    def accepted(line):
        return is_library_player_text(line, allow_single_word=line in source_files)

    lines = [line for line in input_lines if accepted(line)]
    if not lines:
        return input_lines

    tm_db = TranslationMemoryDB(db_path)
    manager = model_manager
    owns_manager = model_manager is None
    started_at = time.monotonic()

    try:
        _emit_progress(
            log_cb,
            29,
            "Karakter isimleri ve kod etiketleri taranıyor...",
            f"Ne Yapılıyor: {len(lines)} satır içindeki özel karakter adları ve oyun içi değişkenler korunuyor."
        )

        detected_names = set()
        for ln in lines:
            for match in re.findall(r'Character\s*\(\s*["\']([A-Z][a-zA-Z0-9_-]{1,20})["\']', ln):
                detected_names.add(match)

        # Script-declared character names are safe to remember when kept verbatim.
        translation_glossary_learn_preserved_names(
            db_path, detected_names, source_lang, target_lang
        )

        glossary_terms = translation_glossary_get_approved(
            db_path, source_lang, target_lang, scope="global", limit=500
        )
        # Game-local character declarations must never overwrite another game's glossary.
        approved = {item["src_term"].casefold() for item in glossary_terms}
        for name in sorted(character_names):
            if (name.casefold() not in approved and name not in COMMON_ENGLISH_STARTERS
                    and name.casefold() not in COMMON_GAME_TERMS):
                glossary_terms.append(dict(src_term=name, dst_term=name, category="name", case_sensitive=True))
        # Only known technical identifiers are reusable, never arbitrary prose.
        identifiers = {
            row[0] for row in tm_db.conn.execute(
                "SELECT DISTINCT snippet FROM technical_sources "
                "WHERE reason IN ('property_or_dotted_identifier','snake_case_identifier','resource_or_file_name') "
                "ORDER BY updated_at DESC LIMIT 500"
            ) if re.fullmatch(r"[A-Za-z0-9_-]+[._][A-Za-z0-9_.-]+", row[0])
        }
        protector = TagAndNameProtector(
            extra_names=detected_names | identifiers,
            glossary_terms=glossary_terms
        )
        protector.structured = bool(source_files)
        unique_lines = list(dict.fromkeys(lines))
        engine_scope = model_name if mode == "offline" and model_name else provider
        hybrid = (mode == "offline" and gamet is not None
                  and source_lang == "en" and target_lang == "tr")
        if hybrid:
            engine_scope = f"{engine_scope}+gamet-v1"
        cache_scope = f"{mode}:{engine_scope}:source={source_lang}:target={target_lang}"
        enforceable_glossary = [
            item for item in glossary_terms if item.get("category") in ("name", "fixed")
        ]
        cached_map = tm_db.get_many(
            unique_lines, scope=cache_scope, glossary_terms=enforceable_glossary
        )

        to_translate = []
        hits = len(cached_map)
        new_pairs = {}
        curated_pairs = {}

        for u_line in unique_lines:
            if u_line in character_names and u_line.casefold() not in approved:
                cached_map[u_line] = u_line
            if u_line in cached_map:
                continue
            stripped = u_line.strip()
            if not stripped:
                cached_map[u_line] = u_line
                continue
            low = stripped.lower()
            if (
                source_lang == "en" and target_lang == "tr"
                and low in COMMON_GAME_TERMS
                and not _approved_glossary_source_matches(u_line, enforceable_glossary)
            ):
                tr_term = COMMON_GAME_TERMS[low]
                cached_map[u_line] = tr_term
                curated_pairs[u_line] = tr_term
                continue
            to_translate.append(u_line)

        # Built-in menu labels are curated deterministic translations.
        tm_db.save_approved_many(curated_pairs, source_lang, target_lang)

        total_new = len(to_translate)
        cached_count = len(unique_lines) - total_new
        _emit_progress(
            log_cb,
            31,
            f"Metin havuzu hazırlandı ({total_new} yeni cümle)",
            f"Ne Yapılıyor: {cached_count} kalıp/önceki çeviri hafızadan alındı; {total_new} benzersiz cümle gerçekten çevrilecek."
        )

        if to_translate:
            masked_items = []
            tokens_map = {}
            for orig in to_translate:
                masked, tokens = protector.mask(orig)
                masked_items.append((orig, masked))
                tokens_map[orig] = tokens

            if mode == "offline":
                _emit_progress(
                    log_cb,
                    32,
                    "Çevrimdışı yapay zekâ modeli yükleniyor...",
                    "Ne Yapılıyor: ONNX encoder/decoder oturumları hazırlanıyor; modelin gerçek çıkarım süresi ölçülüyor."
                )
                if manager is None:
                    manager = OfflineModelManager(models_dir)
                if not manager.encoder_path and not manager.simple_dict:
                    manager.load_active_model(model_name)
                # Inference is sequential. Report individual completions, batch only disk writes.
                chunk_size = 1 if manager.encoder_path else 8
                started_at = time.monotonic()
                last_report = None
                completed = 0

                for offset in range(0, len(masked_items), chunk_size):
                    chunk = masked_items[offset:offset + chunk_size]
                    prediction = None
                    if hybrid and len(chunk) == 1 and chunk[0][0] == chunk[0][1]:
                        prediction = gamet.try_translate(chunk[0][0])
                    raw_list = ([prediction] if prediction else
                                manager.translate_lines([masked for _, masked in chunk]))
                    if len(raw_list) != len(chunk):
                        raise RuntimeError(
                            f"Çevrimdışı model {len(chunk)} girdi için {len(raw_list)} çıktı üretti."
                        )

                    for (orig, masked), raw_tr in zip(chunk, raw_list):
                        final_tr = (orig if raw_tr == masked else
                                    protector.unmask(raw_tr, tokens_map[orig], original=orig))
                        cached_map[orig] = final_tr if meaningful_change(orig, final_tr) else orig
                        new_pairs[orig] = final_tr

                    completed += len(chunk)
                    if completed % 8 == 0 or completed == total_new:
                        tm_db.save_many(new_pairs, scope=cache_scope, source_files=source_files, game=game)
                        new_pairs.clear()

                    now = time.monotonic()
                    if last_report is not None and now - last_report < 0.35 and completed < total_new:
                        continue
                    last_report = now
                    elapsed = max(0.001, now - started_at)
                    rate = completed / elapsed
                    pct = 32 + int((completed / max(1, total_new)) * 50)
                    sample_tr = cached_map[chunk[-1][0]][:55]
                    _emit_progress(
                        log_cb,
                        pct,
                        f"Yerel AI: {completed} / {total_new} cümle",
                        (
                            f"Çeviri %{100 * completed / total_new:.2f} • "
                            f"Ortalama hız: {rate:.2f} cümle/sn.\n"
                            f"Son Çeviri: \"{sample_tr}\""
                        )
                    )
            else:
                batches = [masked_items[i:i + 25] for i in range(0, len(masked_items), 25)]
                completed = 0
                with ThreadPoolExecutor(max_workers=(3 if provider == "mymemory" else 5)) as pool:
                    futures = {
                        pool.submit(_translate_online_batch_resilient, batch, source_lang, target_lang, provider): batch
                        for batch in batches
                    }
                    for future in as_completed(futures):
                        batch = futures[future]
                        batch_result = future.result()
                        for orig, raw_tr in batch_result.items():
                            final_tr = protector.unmask(raw_tr, tokens_map[orig], original=orig)
                            cached_map[orig] = final_tr if meaningful_change(orig, final_tr) else orig
                            new_pairs[orig] = final_tr

                        completed += len(batch)
                        tm_db.save_many(new_pairs, scope=cache_scope, source_files=source_files, game=game)
                        new_pairs.clear()

                        elapsed = max(0.001, time.monotonic() - started_at)
                        rate = completed / elapsed
                        pct = 32 + int((completed / max(1, total_new)) * 50)
                        sample_tr = cached_map.get(batch[-1][0], "")[:55]
                        _emit_progress(
                            log_cb,
                            pct,
                            f"Çevrimiçi: {completed} / {total_new} cümle",
                            (
                                f"Ne Yapılıyor: {completed} girdi işlendi. "
                                f"Ortalama hız: {rate:.2f} cümle/sn.\n"
                                f"Son Çeviri: \"{sample_tr}\""
                            )
                        )

        if new_pairs:
            tm_db.save_many(new_pairs, scope=cache_scope, source_files=source_files, game=game)

        if metrics is not None:
            changed = sum(meaningful_change(x, cached_map.get(x)) for x in to_translate)
            for key, amount in (("hits", hits), ("fixed", len(curated_pairs)),
                                ("inferred", changed), ("unchanged", total_new - changed)):
                metrics[key] = metrics.get(key, 0) + amount
        translated_by_source = {line: cached_map.get(line, line) for line in lines}
        return [translated_by_source.get(line, line) if accepted(line) else line
                for line in input_lines]
    finally:
        if owns_manager and manager is not None:
            manager.close()
        tm_db.close()



def test_offline_model(models_dir, model_name=None):
    """Run a real English-to-Turkish smoke test; file presence alone is not success."""
    manager = OfflineModelManager(models_dir)
    loaded_root = manager.load_active_model(model_name)
    sample = "Hello, how are you?"
    try:
        result = manager.translate_lines([sample])
    finally:
        manager.close()
    if len(result) != 1 or not isinstance(result[0], str) or not result[0].strip():
        raise RuntimeError("Model test başarısız: model boş veya geçersiz çıktı üretti.")
    if not meaningful_change(sample, result[0]):
        raise RuntimeError(
            "Model dosyaları bulundu ancak örnek cümle çevrilmedi. "
            "Tokenizer, model mimarisi veya kaynak/hedef dil eşleşmiyor olabilir."
        )
    return (
        f"ÇIKARIM TESTİ GEÇTİ (çeviri kalitesi/dil doğrulaması değildir) | "
        f"Model: {os.path.basename(loaded_root)} | Girdi: {sample} | Çıktı: {result[0]}"
    )


def _find_engine_root(work_dir, candidates, extensions):
    """Check known game resource roots instead of recursively scanning the whole APK."""
    wanted = tuple(ext.lower() for ext in extensions)
    for relative in candidates:
        root = os.path.join(work_dir, relative)
        if not os.path.isdir(root):
            continue
        for current, dirs, files in os.walk(root):
            dirs[:] = [
                d for d in dirs
                if not d.startswith(".")
                and d.lower() not in {
                    "common", "renpy", "node_modules", "cache", "caches",
                    "audio", "bgm", "se", "voice", "voices", "movies",
                    "video", "videos", "fonts", "screenshots",
                }
            ]
            if any(name.lower().endswith(wanted) for name in files):
                return root
    return None


def _safe_extract_apk(apk_path, work_dir, log_cb=None):
    """Extract an APK only after validating every ZIP path and entry."""
    root = os.path.realpath(work_dir)
    os.makedirs(root, exist_ok=True)
    seen = set()
    total_size = 0
    max_total_size = 8 * 1024 * 1024 * 1024
    max_file_size = 2 * 1024 * 1024 * 1024

    with zipfile.ZipFile(apk_path, "r") as zf:
        members = zf.infolist()
        if not members:
            raise ValueError("APK arşivi boş.")
        for info in members:
            name = info.filename.replace("\\", "/")
            parts = [part for part in name.split("/") if part not in ("", ".")]
            if (not name or name.startswith("/") or re.match(r"^[A-Za-z]:", name)
                    or any(part == ".." for part in name.split("/"))):
                raise ValueError(f"Güvensiz APK dosya yolu reddedildi: {info.filename[:100]}")
            normalized = "/".join(parts)
            if normalized in seen:
                raise ValueError(f"APK içinde yinelenen dosya yolu bulundu: {normalized[:100]}")
            seen.add(normalized)
            mode = (info.external_attr >> 16) & 0xFFFF
            if stat.S_ISLNK(mode):
                raise ValueError(f"APK içinde sembolik bağlantı reddedildi: {normalized[:100]}")
            if info.flag_bits & 0x1:
                raise ValueError("Şifrelenmiş ZIP girdileri APK içinde desteklenmiyor.")
            if info.file_size > max_file_size:
                raise ValueError(f"APK içindeki dosya izin verilen boyutu aşıyor: {normalized[:100]}")
            total_size += info.file_size
            if total_size > max_total_size:
                raise ValueError("APK açıldığında 8 GB sınırını aşıyor; olası ZIP bombası veya aşırı büyük arşiv.")
            if info.file_size and info.compress_size == 0:
                raise ValueError(f"Geçersiz sıkıştırma boyutu: {normalized[:100]}")
            if info.compress_size and info.file_size / info.compress_size > 10000:
                raise ValueError(f"Şüpheli sıkıştırma oranı nedeniyle dosya reddedildi: {normalized[:100]}")

        total_files = max(1, len(members))
        for idx, info in enumerate(members, start=1):
            name = info.filename.replace("\\", "/")
            parts = [part for part in name.split("/") if part not in ("", ".")]
            destination = os.path.realpath(os.path.join(root, *parts))
            if os.path.commonpath((root, destination)) != root:
                raise ValueError(f"APK dışına çıkan dosya yolu reddedildi: {info.filename[:100]}")
            if info.is_dir() or name.endswith("/"):
                os.makedirs(destination, exist_ok=True)
            else:
                os.makedirs(os.path.dirname(destination), exist_ok=True)
                with zf.open(info, "r") as source, open(destination, "wb") as target:
                    shutil.copyfileobj(source, target, length=1024 * 1024)
                permissions = (info.external_attr >> 16) & 0o777
                if permissions:
                    os.chmod(destination, permissions)
            if idx % 100 == 0 or idx == total_files:
                pct = 2 + int((idx / total_files) * 23)
                _emit_progress(
                    log_cb,
                    pct,
                    f"APK çıkartılıyor: {idx} / {total_files} dosya",
                    f"Ne Yapılıyor: Doğrulanmış oyun kaynakları geçici klasöre açılıyor ({name[-44:]})."
                )

    if not os.path.isfile(os.path.join(root, "AndroidManifest.xml")):
        raise ValueError("Seçilen ZIP dosyası geçerli bir Android APK değil: AndroidManifest.xml bulunamadı.")
    return len(members), total_size


def start_apk_translation(apk_path, output_apk_path, mode="online", work_dir="/data/local/tmp/ceviri_work", models_dir="/sdcard/OyunCevirici/models", log_cb=None, model_name=None, source_lang="en", target_lang="tr", provider="google", activation="auto"):
    model_manager = None
    gamet = None
    try:
        if mode == "offline" and (source_lang != "en" or target_lang != "tr"):
            raise ValueError("Seçilen çevrimdışı ONNX modelinin doğrulanmış dil çifti İngilizce → Türkçe. Diğer dil çiftleri için çevrimiçi motor seçin veya o dil çiftine ait bir model yükleyin.")
        if mode == "offline":
            model_manager = OfflineModelManager(models_dir)
            model_manager.load_active_model(model_name)
            if model_manager.encoder_path:
                sample = "Hello, how are you?"
                probe = model_manager.translate_lines([sample])
                if len(probe) != 1 or not meaningful_change(sample, probe[0]):
                    raise ValueError("ONNX çıkarım testi başarısız. Model geçerli bir değişiklik üretmedi.")
                _emit_progress(log_cb, 1, "ONNX çıkarımı çalıştı", f"{sample} → {probe[0][:100]}")
        if os.path.exists(work_dir):
            shutil.rmtree(work_dir, ignore_errors=True)
        os.makedirs(work_dir, exist_ok=True)

        _emit_progress(
            log_cb,
            2,
            "APK paketi açılıyor...",
            f"Ne Yapılıyor: {os.path.basename(apk_path)} arşivinin içindekiler listesi okunuyor."
        )
        extracted_count, extracted_bytes = _safe_extract_apk(apk_path, work_dir, log_cb)
        # Immutable baseline: only approved player-facing translation outputs may differ.
        original_manifest = snapshot_tree(work_dir)
        _emit_progress(
            log_cb,
            25,
            f"APK açıldı: {extracted_count} dosya",
            f"Ne Yapılıyor: {extracted_bytes / (1024 * 1024):.1f} MB içerik güvenli biçimde çıkarıldı."
        )

        _emit_progress(
            log_cb,
            26,
            "Oyun motoru algılanıyor...",
            "Ne Yapılıyor: Klasör yapısı taranarak Ren'Py, HTML, RPG Maker veya Kirikiri motoru aranıyor."
        )

        renpy_dir = _find_engine_root(
            work_dir,
            ("assets/x-game", "assets/game", "game", "renpy/game"),
            (".rpy", ".rpyc", ".rpa"),
        )
        www_dir = _find_engine_root(
            work_dir,
            (
                "assets/www", "www", "assets/html", "html", "game/www",
                "assets/data", "game/data", "assets/game", "game",
                "assets/StreamingAssets", "assets/bin/Data/StreamingAssets",
            ),
            (".html", ".htm", ".ks", ".json", ".txt", ".csv", ".properties", ".po"),
        )
        # A Kirikiri APK often contains metadata JSON or loose assets beside
        # its XP3 archives. Detect the archive before the generic HTML scanner.
        xp3_present = any(
            filename.lower().endswith(".xp3") and filename.lower() != "patch.xp3"
            for current, dirs, files in os.walk(work_dir)
            for filename in files
        )

        translation_stats = {"submitted": 0, "changed": 0}

        origins, metrics, characters = {}, {}, set()
        summary_details = []
        verified_compiled = {}
        if model_manager is not None and model_manager.encoder_path:
            summary_details.append("ONNX örnek testi geçti")

        def translator_fn(lines):
            translated = translate_text_list(
                lines,
                mode=mode,
                models_dir=models_dir,
                log_cb=log_cb,
                model_name=model_name,
                source_lang=source_lang,
                target_lang=target_lang,
                provider=provider,
                model_manager=model_manager, source_files=origins, metrics=metrics,
                game=os.path.basename(apk_path), character_names=characters, gamet=gamet,
            )
            if not isinstance(translated, (list, tuple)) or len(translated) != len(lines):
                raise RuntimeError(
                    f"Çeviri motoru {len(lines)} cümle için geçerli sonuç listesi döndürmedi."
                )
            if any(not isinstance(value, str) or not value.strip() for value in translated):
                raise RuntimeError("Çeviri motoru boş veya metin olmayan çıktı döndürdü.")
            translation_stats["submitted"] += len(lines)
            translation_stats["changed"] += sum(
                1 for source, target in zip(lines, translated)
                if meaningful_change(source, target)
            )
            return list(translated)

        if renpy_dir:
            engine = "Ren'Py"
            _emit_progress(
                log_cb,
                28,
                "Motor bulundu: Ren'Py",
                "Ne Yapılıyor: assets/x-game altındaki .rpy ve derlenmiş .rpyc senaryo dosyaları açılıyor."
            )
            def report_renpy_filter_stats(stats):
                origins.update(stats.get("source_files", {}))
                characters.update(stats.get("characters", ()))
                total_candidates = stats.get("total_candidates", 0)
                accepted = stats.get("unique_accepted", 0)
                _emit_progress(
                    log_cb,
                    29,
                    f"Ren'Py metin havuzu filtrelendi ({accepted} satır)",
                    (
                        f"Ne Yapılıyor: {stats.get('files_scanned', 0)} script dosyası tarandı; "
                        f"{total_candidates} metin adayı içinden {accepted} benzersiz diyalog kabul edildi. "
                        f"Tekrarlar ve filtrelenen metinler ayrıştırıldı."
                    )
                )

            if model_manager is not None and model_manager._toz_config is not None:
                from gamet_mobile import GameT
                gamet = GameT()
            renpy_stats = process_renpy_game(
                renpy_dir, translator_fn, progress_cb=report_renpy_filter_stats, activation=activation
            )
            if gamet is not None:
                summary_details.append(f"GameT: {gamet.hits} doğrulanmış çeviri")
                if gamet.disabled:
                    summary_details.append("GameT çalıştırılamadı, Töz ile devam edildi")
            if renpy_stats:
                verified_compiled = renpy_stats.get("verified_compiled", {})
                fonts = renpy_stats.get("font_coverage", {})
                alphabet = "sade harfler" if renpy_stats.get("plain_turkish") else "Türkçe harfler"
                summary_details.append(f"Oyun yazı tipleri korundu ({len(fonts)} tarandı, {alphabet}).")
                if renpy_stats.get("activation"):
                    summary_details.append(renpy_stats["activation"])
                pending = renpy_stats.get("unchanged_ids", [])
                if pending:
                    summary_details.append(f"Değişmeyen metin içeren {len(pending)} blok. İlk kimlikler: " + ", ".join(pending[:8]))
            if renpy_stats and renpy_stats.get("dialogue_total"):
                summary_details.append(
                    f"Senaryo: {renpy_stats['dialogue_changed']}/{renpy_stats['dialogue_total']} satır değişti"
                )
                _emit_progress(log_cb, 82, "Ren'Py senaryo kapsamı",
                               f"{renpy_stats['dialogue_changed']} / {renpy_stats['dialogue_total']} diyalog değişti.")
        elif xp3_present:
            _emit_progress(
                log_cb,
                28,
                "Motor bulundu: Kirikiri / XP3",
                "Ne Yapılıyor: XP3 indexleri okunuyor; desteklenen KAG .ks senaryoları güvenli biçimde yamalanıyor."
            )
            engine = detect_and_process_classic_engines(work_dir, translator_fn)
            if not engine or not engine.startswith("Kirikiri2"):
                raise ValueError("Kirikiri XP3 arşivi bulundu ancak güvenli biçimde işlenemedi.")
        elif www_dir:
            _emit_progress(
                log_cb,
                28,
                "Motor bulundu: HTML / RPG Maker / Tyrano",
                "Ne Yapılıyor: assets/www altındaki diyalog JSON, HTML ve .ks sahne dosyaları okunuyor."
            )
            def report_html_filter_stats(stats):
                _emit_progress(
                    log_cb,
                    29,
                    f"HTML metin havuzu hazırlandı ({stats.get('text_candidates', 0)} aday)",
                    (
                        f"Ne Yapılıyor: {stats.get('files_scanned', 0)} dosya incelendi; "
                        f"HTML: {stats.get('html_files', 0)}, JSON: {stats.get('json_files', 0)}, "
                        f"Tyrano .ks: {stats.get('ks_files', 0)}."
                    )
                )

            engine = process_html_game(
                www_dir, translator_fn, progress_cb=report_html_filter_stats
            )
        else:
            classic_engine = detect_and_process_classic_engines(work_dir, translator_fn)
            if classic_engine:
                engine = classic_engine
            else:
                raise ValueError("Desteklenmeyen APK yapısı! Desteklenenler: Ren'Py, HTML/RPG Maker MV-MZ, TyranoScript, Kirikiri (.xp3), RPG Maker XP/VX/Ace.")

        if translation_stats["submitted"] == 0:
            raise ValueError(
                "Desteklenen metin dosyası bulundu ancak çevrilebilir oyun metni çıkarılamadı; APK başarıyla çevrilmiş sayılmadı."
            )
        if translation_stats["changed"] == 0:
            raise ValueError(
                "Çeviri motoru hiçbir metni kaynak metinden farklı çevirmedi; imzasız veya değişmemiş APK başarı olarak sunulmayacak."
            )

        if model_manager is not None and (model_manager.limit_splits or model_manager.limit_skipped):
            summary_details.append(f"Parçalara ayrılan: {model_manager.limit_splits} • Sınır nedeniyle korunan: {model_manager.limit_skipped}")
        if metrics:
            summary_details.append(
                f"Hafıza: {metrics['hits']} • Hazır: {metrics['fixed']} • "
                f"Motorla değişen: {metrics['inferred']} • Değişmeyen: {metrics['unchanged']}"
            )
            _emit_progress(log_cb, 82, "Çeviri özeti", summary_details[-1])
        engine_root = renpy_dir or www_dir or ""
        relative_engine_root = (
            os.path.relpath(engine_root, work_dir).replace(os.sep, "/")
            if engine_root else ""
        )
        integrity = audit_tree_changes(
            work_dir, original_manifest, engine, relative_engine_root, verified_compiled
        )
        if not integrity["changed"] and not integrity["added"]:
            raise ValueError(
                "Çeviri çıktısı hesaplandı ancak oyun dosyalarında kalıcı bir değişiklik oluşmadı; APK oluşturma durduruldu."
            )
        _emit_progress(
            log_cb,
            82,
            f"Çeviri dosyaları doğrulandı ({translation_stats['changed']} gerçek değişiklik)",
            (
                f"Ne Yapılıyor: {integrity['unchanged']} orijinal dosya değişmeden kaldı; "
                f"{len(integrity['changed'])} mevcut dosya ve {len(integrity['added'])} yeni çeviri dosyası "
                f"izin verilen kapsamda doğrulandı. {translation_stats['changed']} metin kaynak metinden farklı sonuç verdi."
            )
        )

        _emit_progress(
            log_cb,
            83,
            f"{engine} yeniden paketleniyor...",
            "Ne Yapılıyor: Türkçeleştirilen senaryo dosyaları yeni APK arşivi içine sıkıştırılıyor."
        )
        # work_dir BİLEREK silinmiyor: son APK'yı Java (LargeApkSigner.signDir) bu klasörden yazar.
        repack_and_sign_apk(work_dir, output_apk_path, apk_path)
        _emit_progress(
            log_cb,
            87,
            "Paketleme hazır, imzaya geçiliyor...",
            "Ne Yapılıyor: Dosya listesi hazırlandı; APK 4 bayt hizalanıp V2/V3 imzalanacak."
        )
        return (
            (" | ".join(summary_details) + " | " if summary_details else "")
            + f"{engine} için {translation_stats['changed']} farklı çeviri sonucu "
            f"{len(integrity['changed']) + len(integrity['added'])} oyun dosyasına yazıldı; APK imzalama/doğrulama bekliyor."
        )
    except Exception as e:
        shutil.rmtree(work_dir, ignore_errors=True)
        raise RuntimeError(diagnose_exception(e))
    finally:
        if gamet is not None:
            gamet.close()
        if model_manager is not None:
            model_manager.close()

