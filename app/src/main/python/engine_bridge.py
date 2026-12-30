import os
import re
import shutil
import zipfile
from deep_translator import GoogleTranslator

try:
    import ctranslate2
    import sentencepiece as spm
    OFFLINE_AI_AVAILABLE = True
except ImportError:
    OFFLINE_AI_AVAILABLE = False

from renpy_handler import process_renpy_game
from html_handler import process_html_game
from apk_signer import repack_and_sign_apk

class TagProtector:
    def __init__(self):
        self.pattern = re.compile(r'(\[[^\]]+\]|\{[^\}]+\}|<[^>]+>|\\n|\\r|\\t|%[sdif])')

    def mask(self, text):
        tags = []
        def replacer(match):
            tags.append(match.group(0))
            return f" __XTAG{len(tags)-1}__ "
        return self.pattern.sub(replacer, text), tags

    def unmask(self, text, tags):
        for i, tag in enumerate(tags):
            text = re.sub(rf'\s*__XTAG{i}__\s*', tag, text)
        return text.strip()

class OfflineModelManager:
    def __init__(self, models_dir):
        self.models_dir = models_dir
        os.makedirs(self.models_dir, exist_ok=True)
        self.translator = None
        self.sp_source = None
        self.sp_target = None

    def import_model_zip(self, zip_path):
        target_dir = os.path.join(self.models_dir, "active_model")
        if os.path.exists(target_dir):
            shutil.rmtree(target_dir)
        os.makedirs(target_dir, exist_ok=True)

        with zipfile.ZipFile(zip_path, 'r') as zf:
            zf.extractall(target_dir)

        files = os.listdir(target_dir)
        if "model.bin" not in files:
            raise FileNotFoundError("Seçilen pakette 'model.bin' bulunamadı! Geçerli bir CTranslate2 modeli seçin.")
        return target_dir

    def load_active_model(self):
        if not OFFLINE_AI_AVAILABLE:
            raise RuntimeError("Çevrimdışı yapay zeka kütüphanesi (ctranslate2) yüklü değil.")
        target_dir = os.path.join(self.models_dir, "active_model")
        if not os.path.exists(os.path.join(target_dir, "model.bin")):
            raise FileNotFoundError("Henüz harici bir model içe aktarılmadı. 'Model İçe Aktar' butonunu kullanın.")

        self.translator = ctranslate2.Translator(target_dir, device="cpu", compute_type="int8")
        sp_files = [f for f in os.listdir(target_dir) if f.endswith(".model")]
        if not sp_files:
            raise FileNotFoundError("Tokenizer (.model) dosyası bulunamadı.")
        sp_path = os.path.join(target_dir, sp_files[0])
        self.sp_source = spm.SentencePieceProcessor(model_file=sp_path)
        self.sp_target = self.sp_source

    def translate_lines(self, lines):
        if not self.translator:
            self.load_active_model()
        tokenized = [self.sp_source.encode(line, out_type=str) for line in lines]
        results = self.translator.translate_batch(tokenized, beam_size=2)
        decoded = []
        for res in results:
            tokens = res.hypotheses[0]
            if tokens and tokens[0] in ("tur_Latn", "__tr__"):
                tokens = tokens[1:]
            decoded.append(self.sp_target.decode(tokens))
        return decoded

def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", progress_cb=None):
    protector = TagProtector()
    masked_lines = []
    tags_list = []

    for line in lines:
        m, t = protector.mask(line)
        masked_lines.append(m)
        tags_list.append(t)

    translated_raw = []
    batch_size = 16

    if mode == "offline":
        manager = OfflineModelManager(models_dir)
        for i in range(0, len(masked_lines), batch_size):
            batch = masked_lines[i:i+batch_size]
            translated_raw.extend(manager.translate_lines(batch))
            if progress_cb:
                progress_cb(min(100, int((i + len(batch)) / len(masked_lines) * 100)))
    else:
        online_tr = GoogleTranslator(source='auto', target='tr')
        for i, m_line in enumerate(masked_lines):
            if not m_line.strip():
                translated_raw.append(m_line)
                continue
            try:
                res = online_tr.translate(m_line)
                translated_raw.append(res if res else m_line)
            except Exception:
                translated_raw.append(m_line)
            if progress_cb and i % 5 == 0:
                progress_cb(min(100, int((i + 1) / len(masked_lines) * 100)))

    final_lines = [protector.unmask(tr, tags) for tr, tags in zip(translated_raw, tags_list)]
    return final_lines

def start_apk_translation(apk_path, output_apk_path, mode="online", work_dir="/data/local/tmp/ceviri_work", models_dir="/sdcard/OyunCevirici/models", progress_cb=None):
    if os.path.exists(work_dir):
        shutil.rmtree(work_dir)
    os.makedirs(work_dir, exist_ok=True)

    with zipfile.ZipFile(apk_path, 'r') as zf:
        zf.extractall(work_dir)

    renpy_dir = os.path.join(work_dir, "assets", "x-game")
    www_dir = os.path.join(work_dir, "assets", "www")

    def translator_fn(lines):
        return translate_text_list(lines, mode=mode, models_dir=models_dir, progress_cb=progress_cb)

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
    return f"{engine} oyunu başarıyla Türkçeleştirildi: {output_apk_path}"
