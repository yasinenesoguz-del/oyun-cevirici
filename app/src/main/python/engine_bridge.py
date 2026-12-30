import os
import re
import glob
import json
import shutil
import zipfile
import sqlite3
import hashlib
import traceback
from concurrent.futures import ThreadPoolExecutor, as_completed
from deep_translator import GoogleTranslator

from renpy_handler import process_renpy_game
from html_handler import process_html_game
from apk_signer import repack_and_sign_apk

COMMON_GAME_TERMS = {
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


class TranslationMemoryDB:
    def __init__(self, db_path):
        os.makedirs(os.path.dirname(db_path), exist_ok=True)
        self.conn = sqlite3.connect(db_path, check_same_thread=False)
        self.conn.execute(
            "CREATE TABLE IF NOT EXISTS translations (src_hash TEXT PRIMARY KEY, src TEXT, dst TEXT)"
        )
        self.conn.commit()

    def _hash(self, text):
        return hashlib.sha256(text.encode("utf-8")).hexdigest()

    def get_many(self, texts):
        found = {}
        for t in texts:
            h = self._hash(t)
            cur = self.conn.execute("SELECT dst FROM translations WHERE src_hash = ?", (h,))
            row = cur.fetchone()
            if row:
                found[t] = row[0]
        return found

    def save_many(self, pairs):
        if not pairs:
            return
        rows = [(self._hash(s), s, d) for s, d in pairs.items() if s and d]
        self.conn.executemany(
            "INSERT OR REPLACE INTO translations (src_hash, src, dst) VALUES (?, ?, ?)",
            rows
        )
        self.conn.commit()

    def close(self):
        try:
            self.conn.close()
        except Exception:
            pass
def diagnose_exception(exc):
    raw = str(exc)
    err_type = type(exc).__name__

    if isinstance(exc, zipfile.BadZipFile) or "not a zip file" in raw.lower():
        return (
            f"[HATA TÜRÜ: Bozuk Arşiv ({err_type})]\n"
            "• SEBEP: Seçtiğiniz APK veya model ZIP dosyası yarım inmiş, bozulmuş ya da gerçek bir arşiv formatında değil.\n"
            "• ÇÖZÜM: Dosyayı yeniden indirin ve ZIP/APK boyutunun 0 MB olmadığından emin olun."
        )
    if ".onnx" in raw or "sözlük" in raw.lower():
        return (
            "[HATA TÜRÜ: Eksik Çevrimdışı Model Dosyası]\n"
            "• SEBEP: İçe aktarılan ZIP paketinin ana dizininde '.onnx' model dosyası veya '.json' sözlük dosyası bulunamadı.\n"
            "• ÇÖZÜM: Model dosyalarını bir alt klasörün içine koymadan doğrudan ZIP'in kök dizinine sıkıştırıp tekrar yükleyin."
        )
    if "Henüz harici bir model" in raw:
        return (
            "[HATA TÜRÜ: Model Seçilmedi]\n"
            "• SEBEP: 'Çevrimdışı Yerel AI' seçeneğini işaretlediniz ancak cihaz hafızasında henüz yüklü bir model yok.\n"
            "• ÇÖZÜM: Önce 'Modeller' sekmesinden model ZIP dosyasını yükleyin veya 'Çevrimiçi Motor' seçin."
        )
    if "Desteklenmeyen APK yapısı" in raw:
        return (
            "[HATA TÜRÜ: Uyumsuz Oyun Motoru]\n"
            "• SEBEP: Bu APK içinde Ren'Py ('assets/x-game') veya HTML/RPG Maker ('assets/www') klasörleri bulunamadı.\n"
            "• ÇÖZÜM: Yalnızca Ren'Py veya HTML/Cordova/RPG Maker tabanlı APK dosyalarını seçin."
        )
    if "Connection" in err_type or "Timeout" in err_type or "Max retries" in raw or "NameResolutionError" in raw:
        return (
            f"[HATA TÜRÜ: İnternet Bağlantı Sorunu ({err_type})]\n"
            "• SEBEP: Çevrimiçi çeviri sunucusuna ulaşılamadı veya bağlantınız işlem sırasında koptu.\n"
            "• ÇÖZÜM: İnternet bağlantınızı kontrol edip tekrar deneyin."
        )
    if isinstance(exc, MemoryError) or "OutOfMemory" in raw:
        return (
            "[HATA TÜRÜ: Yetersiz RAM Belleği]\n"
            "• SEBEP: Ayrıştırılan oyun dosyası telefonun kullanılabilir RAM sınırını aştı.\n"
            "• ÇÖZÜM: Arka plandaki uygulamaları kapatıp tekrar deneyin."
        )
    if isinstance(exc, PermissionError) or "Permission denied" in raw:
        return (
            "[HATA TÜRÜ: Depolama İzin Hatası]\n"
            "• SEBEP: Uygulamanın geçici çalışma klasörüne veya hedef APK dizinine yazma izni engellendi.\n"
            "• ÇÖZÜM: Sistem sekmesinden 'Tüm Dosyalara Erişim' iznini onaylayın."
        )

    return (
        f"[HATA TÜRÜ: Beklenmeyen Sistem Hatası ({err_type})]\n"
        f"• SEBEP: İşlem sırasında teknik bir istisna oluştu -> {raw}\n"
        "• ÇÖZÜM: Aşağıdaki teknik dökümü kopyalayarak inceleyin veya farklı bir APK ile tekrar deneyin.\n"
        f"• DETAY: {traceback.format_exc(limit=2).strip()}"
    )


class TagAndNameProtector:
    def __init__(self, extra_names=None):
        self.tag_pattern = re.compile(r'(\[[^\[\]]+\]|\{[^{}]+\}|<[^>]+>|\\n|\\r|\\t|%[sdif])')
        self.extra_names = set(extra_names or [])

    def _mask_proper_nouns(self, text, tokens):
        # 1) Kullanıcı veya karakter listesindeki özel isimleri koru
        for name in sorted(self.extra_names, key=len, reverse=True):
            if len(name) >= 2:
                pat = re.compile(rf'\b{re.escape(name)}\b')
                def _rep_known(m):
                    tokens.append(m.group(0))
                    return f" __XTAG{len(tokens)-1}__ "
                text = pat.sub(_rep_known, text)

        # 2) Cümle ortasında büyük harfle başlayan özel isimleri koru (ör. Elena, Marcus)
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

    def unmask(self, text, tokens):
        for i, tok in enumerate(tokens):
            text = re.sub(rf'\s*__XTAG{i}__\s*', tok, text)
        return text.strip()
class OfflineModelManager:
    class OfflineModelManager:
    def __init__(self, models_dir):
        self.models_dir = models_dir
        os.makedirs(self.models_dir, exist_ok=True)
        self.vocab = {}
        self.id_to_token = {}
        self.sp_source = None
        self.sp_target = None
        self.encoder_path = None
        self.decoder_path = None
        self.eos_id = 0
        self.pad_id = 58100
        self.decoder_start_id = 58100

    def import_model_zip(self, zip_path):
        try:
            base_name = os.path.splitext(os.path.basename(zip_path))[0]
            if base_name == "imported_model":
                base_name = "opus_mt_en_tr"
            target_dir = os.path.join(self.models_dir, base_name)
            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.makedirs(target_dir, exist_ok=True)

            with zipfile.ZipFile(zip_path, 'r') as zf:
                zf.extractall(target_dir)

            onnx_files = glob.glob(os.path.join(target_dir, "**", "*.onnx"), recursive=True)
            json_files = glob.glob(os.path.join(target_dir, "**", "*.json"), recursive=True)
            spm_files = glob.glob(os.path.join(target_dir, "**", "*.spm"), recursive=True)
            if not onnx_files and not json_files:
                raise FileNotFoundError("Seçilen pakette '.onnx' model veya '.json' sözlük dosyası bulunamadı!")
            if onnx_files and not spm_files and not json_files:
                raise FileNotFoundError("ONNX modelinin yanında 'source.spm / target.spm' veya 'vocab.json' bulunamadı!")
            return target_dir
        except Exception as e:
            raise RuntimeError(diagnose_exception(e))

    def load_active_model(self):
        onnx_files = glob.glob(os.path.join(self.models_dir, "**", "*.onnx"), recursive=True)
        json_files = glob.glob(os.path.join(self.models_dir, "**", "*.json"), recursive=True)
        spm_files = glob.glob(os.path.join(self.models_dir, "**", "*.spm"), recursive=True)

        if not onnx_files and not json_files:
            raise FileNotFoundError("Henüz harici bir model içe aktarılmadı.")

        for of in onnx_files:
            low = os.path.basename(of).lower()
            if "encoder" in low:
                self.encoder_path = of
            elif "decoder" in low and "with_past" not in low:
                self.decoder_path = of

        for sp in spm_files:
            low = os.path.basename(sp).lower()
            if "source" in low:
                self.sp_source = sp
            elif "target" in low:
                self.sp_target = sp
        if not self.sp_source and spm_files:
            self.sp_source = spm_files[0]
        if not self.sp_target and self.sp_source:
            self.sp_target = self.sp_source

        for jf in json_files:
            low = os.path.basename(jf).lower()
            try:
                with open(jf, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if "config" in low and isinstance(data, dict):
                    self.eos_id = int(data.get("eos_token_id", self.eos_id))
                    self.pad_id = int(data.get("pad_token_id", self.pad_id))
                    self.decoder_start_id = int(data.get("decoder_start_token_id", self.pad_id))
                elif "vocab" in low and isinstance(data, dict):
                    self.vocab.update({str(k): int(v) for k, v in data.items() if isinstance(v, int)})
                    self.id_to_token = {int(v): str(k) for k, v in data.items() if isinstance(v, int)}
                elif isinstance(data, dict):
                    self.vocab.update({k.lower(): str(v) for k, v in data.items() if isinstance(v, str)})
            except Exception:
                pass

    def _encode_text(self, text):
        if self.sp_source:
            import sentencepiece as spm
            sp = spm.SentencePieceProcessor(model_file=self.sp_source)
            pieces = sp.encode(text, out_type=str)
            if self.vocab:
                ids = [self.vocab.get(p, self.vocab.get("<unk>", 1)) for p in pieces]
            else:
                ids = sp.encode(text, out_type=int)
            return ids + [self.eos_id]
        words = text.split()
        return [self.vocab.get(w, 1) for w in words] + [self.eos_id]

    def _decode_ids(self, ids):
        clean_ids = [i for i in ids if i not in (self.eos_id, self.pad_id, self.decoder_start_id)]
        if self.sp_target:
            import sentencepiece as spm
            sp = spm.SentencePieceProcessor(model_file=self.sp_target)
            if self.id_to_token:
                pieces = [self.id_to_token.get(i, "") for i in clean_ids]
                return sp.decode(pieces).strip()
            return sp.decode(clean_ids).strip()
        if self.id_to_token:
            txt = "".join(self.id_to_token.get(i, "") for i in clean_ids)
            return txt.replace("▁", " ").strip()
        return ""

    def _run_onnx_translate(self, lines):
        import numpy as np
        from java import jclass

        OrtEnvironment = jclass("ai.onnxruntime.OrtEnvironment")
        OnnxTensor = jclass("ai.onnxruntime.OnnxTensor")
        LongBuffer = jclass("java.nio.LongBuffer")

        env = OrtEnvironment.getEnvironment()
        enc_session = env.createSession(self.encoder_path)
        dec_session = env.createSession(self.decoder_path)

        results = []
        try:
            for line in lines:
                if not line.strip():
                    results.append(line)
                    continue
                input_ids = self._encode_text(line)
                seq_len = len(input_ids)
                shape = [1, seq_len]

                inp_tensor = OnnxTensor.createTensor(env, LongBuffer.wrap(input_ids), shape)
                mask_tensor = OnnxTensor.createTensor(env, LongBuffer.wrap([1] * seq_len), shape)

                enc_inputs = jclass("java.util.HashMap")()
                enc_inputs.put("input_ids", inp_tensor)
                enc_inputs.put("attention_mask", mask_tensor)

                enc_out = enc_session.run(enc_inputs)
                hidden_state = enc_out.get(0)

                generated = [self.decoder_start_id]
                for _ in range(96):
                    dec_ids_tensor = OnnxTensor.createTensor(
                        env, LongBuffer.wrap(generated), [1, len(generated)]
                    )
                    dec_inputs = jclass("java.util.HashMap")()
                    dec_inputs.put("input_ids", dec_ids_tensor)
                    dec_inputs.put("encoder_hidden_states", hidden_state)
                    dec_inputs.put("encoder_attention_mask", mask_tensor)

                    dec_out = dec_session.run(dec_inputs)
                    logits = dec_out.get(0).getValue()
                    last_step_logits = np.array(logits[0][-1], dtype=np.float32)
                    next_id = int(np.argmax(last_step_logits))

                    dec_out.close()
                    dec_ids_tensor.close()

                    if next_id == self.eos_id:
                        break
                    generated.append(next_id)

                enc_out.close()
                inp_tensor.close()
                mask_tensor.close()

                decoded = self._decode_ids(generated)
                results.append(decoded if decoded else line)
        finally:
            enc_session.close()
            dec_session.close()

        return results

    def translate_lines(self, lines):
        self.load_active_model()
        if self.encoder_path and self.decoder_path:
            return self._run_onnx_translate(lines)

        translated = []
        for line in lines:
            key = line.strip().lower()
            if key in self.vocab and isinstance(self.vocab[key], str):
                translated.append(self.vocab[key])
            else:
                translated.append(line)
        return translated

        self.models_dir = models_dir
        os.makedirs(self.models_dir, exist_ok=True)
        self.vocab = {}

    def import_model_zip(self, zip_path):
        try:
            base_name = os.path.splitext(os.path.basename(zip_path))[0]
            if base_name == "imported_model":
                base_name = "active_model"
            target_dir = os.path.join(self.models_dir, base_name)
            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.makedirs(target_dir, exist_ok=True)

            with zipfile.ZipFile(zip_path, 'r') as zf:
                zf.extractall(target_dir)

            onnx_files = glob.glob(os.path.join(target_dir, "**", "*.onnx"), recursive=True)
            json_files = glob.glob(os.path.join(target_dir, "**", "*.json"), recursive=True)
            if not onnx_files and not json_files:
                raise FileNotFoundError("Seçilen pakette '.onnx' model veya '.json' sözlük dosyası bulunamadı!")
            return target_dir
        except Exception as e:
            raise RuntimeError(diagnose_exception(e))

    def load_active_model(self):
        onnx_files = glob.glob(os.path.join(self.models_dir, "**", "*.onnx"), recursive=True)
        json_files = glob.glob(os.path.join(self.models_dir, "**", "*.json"), recursive=True)
        if not onnx_files and not json_files:
            raise FileNotFoundError("Henüz harici bir model içe aktarılmadı.")

        for jf in json_files:
            try:
                with open(jf, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if isinstance(data, dict):
                    self.vocab.update({k.lower(): str(v) for k, v in data.items() if isinstance(v, str)})
            except Exception:
                pass

    def translate_lines(self, lines):
        self.load_active_model()
        translated = []
        for line in lines:
            key = line.strip().lower()
            if key in self.vocab:
                translated.append(self.vocab[key])
            else:
                translated.append(line)
        return translated


def _translate_online_batch(batch_items):
    """25 satırlık paketi tek HTTP isteğiyle çevirir; ayrıştırılamazsa tekli yedek moda düşer."""
    translator = GoogleTranslator(source='auto', target='tr')
    sep = "\n|||S|||\n"
    joined = sep.join(item[1] for item in batch_items)
    results = {}

    try:
        if len(joined) <= 4500:
            res = translator.translate(joined)
            parts = [p.strip() for p in re.split(r'\|\|\|\s*S\s*\|\|\|', res)]
            if len(parts) == len(batch_items):
                for (orig, _), tr_text in zip(batch_items, parts):
                    results[orig] = tr_text if tr_text else orig
                return results
    except Exception:
        pass

    for orig, masked in batch_items:
        try:
            r = translator.translate(masked)
            results[orig] = r if r else masked
        except Exception:
            results[orig] = masked
    return results


def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    if not lines:
        return []

    db_path = os.path.join(os.path.dirname(models_dir), "translation_memory.db")
    tm_db = TranslationMemoryDB(db_path)

    # Ren'Py karakter tanımlarındaki özel isimleri otomatik topla
    detected_names = set()
    for ln in lines:
        for m in re.findall(r'Character\s*\(\s*["\']([A-Z][a-zA-Z0-9_-]{1,20})["\']', ln):
            detected_names.add(m)

    protector = TagAndNameProtector(extra_names=detected_names)
    unique_lines = list(dict.fromkeys(lines))
    cached_map = tm_db.get_many(unique_lines)

    to_translate = []
    new_pairs = {}

    for u_line in unique_lines:
        if u_line in cached_map:
            continue
        stripped = u_line.strip()
        if not stripped:
            cached_map[u_line] = u_line
            continue
        low = stripped.lower()
        if low in COMMON_GAME_TERMS:
            tr_term = COMMON_GAME_TERMS[low]
            cached_map[u_line] = tr_term
            new_pairs[u_line] = tr_term
            continue
        to_translate.append(u_line)

    if to_translate:
        masked_items = []
        tokens_map = {}
        for orig in to_translate:
            m_text, toks = protector.mask(orig)
            masked_items.append((orig, m_text))
            tokens_map[orig] = toks

        if mode == "offline":
            manager = OfflineModelManager(models_dir)
            raw_list = manager.translate_lines([m for _, m in masked_items])
            for (orig, _), raw_tr in zip(masked_items, raw_list):
                final_tr = protector.unmask(raw_tr, tokens_map[orig])
                cached_map[orig] = final_tr
                new_pairs[orig] = final_tr
        else:
            batches = [masked_items[i:i + 25] for i in range(0, len(masked_items), 25)]
            with ThreadPoolExecutor(max_workers=5) as pool:
                futures = [pool.submit(_translate_online_batch, b) for b in batches]
                for fut in as_completed(futures):
                    batch_res = fut.result()
                    for orig, raw_tr in batch_res.items():
                        final_tr = protector.unmask(raw_tr, tokens_map[orig])
                        cached_map[orig] = final_tr
                        new_pairs[orig] = final_tr

        tm_db.save_many(new_pairs)

    tm_db.close()
    return [cached_map.get(ln, ln) for ln in lines]


def start_apk_translation(apk_path, output_apk_path, mode="online", work_dir="/data/local/tmp/ceviri_work", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    try:
        if os.path.exists(work_dir):
            shutil.rmtree(work_dir)
        os.makedirs(work_dir, exist_ok=True)

        with zipfile.ZipFile(apk_path, 'r') as zf:
            zf.extractall(work_dir)

        renpy_dir = os.path.join(work_dir, "assets", "x-game")
        www_dir = os.path.join(work_dir, "assets", "www")

        def translator_fn(lines):
            return translate_text_list(lines, mode=mode, models_dir=models_dir, log_cb=log_cb)

        if os.path.exists(renpy_dir):
            engine = "Ren'Py"
            process_renpy_game(renpy_dir, translator_fn)
        elif os.path.exists(www_dir):
            engine = "HTML / RPG Maker"
            process_html_game(www_dir, translator_fn)
        else:
            raise ValueError("Desteklenmeyen APK yapısı! Yalnızca Ren'Py ve HTML tabanlı oyunlar desteklenir.")

        repack_and_sign_apk(work_dir, output_apk_path)
        shutil.rmtree(work_dir, ignore_errors=True)
        return f"{engine} oyunu başarıyla Türkçeleştirildi."
    except Exception as e:
        shutil.rmtree(work_dir, ignore_errors=True)
        raise RuntimeError(diagnose_exception(e))
