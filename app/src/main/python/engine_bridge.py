import os
import re
import glob
import json
import shutil
import zipfile
import traceback
from deep_translator import GoogleTranslator

from renpy_handler import process_renpy_game
from html_handler import process_html_game
from apk_signer import repack_and_sign_apk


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
            f"[HATA TÜRÜ: Eksik Çevrimdışı Model Dosyası]\n"
            "• SEBEP: İçe aktarılan ZIP paketinin ana dizininde '.onnx' model dosyası veya '.json' sözlük dosyası bulunamadı.\n"
            "• ÇÖZÜM: Model dosyalarını bir alt klasörün içine koymadan doğrudan ZIP'in kök dizinine sıkıştırıp tekrar yükleyin."
        )
    if "Henüz harici bir model" in raw:
        return (
            f"[HATA TÜRÜ: Model Seçilmedi]\n"
            "• SEBEP: 'Çevrimdışı Yerel AI' seçeneğini işaretlediniz ancak cihaz hafızasında henüz yüklü bir model yok.\n"
            "• ÇÖZÜM: Önce '2. Harici Yapay Zeka Modeli İçe Aktar' butonundan model ZIP dosyasını yükleyin veya 'Çevrimiçi Motor' seçeneğini kullanın."
        )
    if "Desteklenmeyen APK yapısı" in raw:
        return (
            f"[HATA TÜRÜ: Uyumsuz Oyun Motoru]\n"
            "• SEBEP: Bu APK içinde Ren'Py ('assets/x-game') veya HTML/RPG Maker ('assets/www') klasörleri bulunamadı. Oyun Unity (libil2cpp.so) veya Unreal Engine ile yapılmış olabilir.\n"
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
            f"[HATA TÜRÜ: Yetersiz RAM Belleği]\n"
            "• SEBEP: Ayrıştırılan oyun dosyası telefonun kullanılabilir RAM sınırını aştı.\n"
            "• ÇÖZÜM: Arka plandaki uygulamaları kapatıp tekrar deneyin."
        )
    if isinstance(exc, PermissionError) or "Permission denied" in raw:
        return (
            f"[HATA TÜRÜ: Depolama İzin Hatası]\n"
            "• SEBEP: Uygulamanın geçici çalışma klasörüne veya hedef APK dizinine yazma izni engellendi.\n"
            "• ÇÖZÜM: Telefon Ayarları > Uygulamalar > Red Game Translate > İzinler bölümünden depolama iznini onaylayın."
        )

    return (
        f"[HATA TÜRÜ: Beklenmeyen Sistem Hatası ({err_type})]\n"
        f"• SEBEP: İşlem sırasında teknik bir istisna oluştu -> {raw}\n"
        "• ÇÖZÜM: Aşağıdaki teknik dökümü kopyalayarak inceleyin veya farklı bir APK ile tekrar deneyin.\n"
        f"• DETAY: {traceback.format_exc(limit=2).strip()}"
    )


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
        self.vocab = {}

    def import_model_zip(self, zip_path):
        try:
            target_dir = os.path.join(self.models_dir, "active_model")
            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.makedirs(target_dir, exist_ok=True)

            with zipfile.ZipFile(zip_path, 'r') as zf:
                zf.extractall(target_dir)

            onnx_files = glob.glob(os.path.join(target_dir, "*.onnx"))
            json_files = glob.glob(os.path.join(target_dir, "*.json"))
            if not onnx_files and not json_files:
                raise FileNotFoundError("Seçilen pakette '.onnx' model veya '.json' sözlük dosyası bulunamadı!")
            return target_dir
        except Exception as e:
            raise RuntimeError(diagnose_exception(e))

    def load_active_model(self):
        target_dir = os.path.join(self.models_dir, "active_model")
        onnx_files = glob.glob(os.path.join(target_dir, "*.onnx"))
        json_files = glob.glob(os.path.join(target_dir, "*.json"))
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


def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    protector = TagProtector()
    masked_lines = []
    tags_list = []

    for line in lines:
        m, t = protector.mask(line)
        masked_lines.append(m)
        tags_list.append(t)

    translated_raw = []
    failed_chunks = 0

    if mode == "offline":
        manager = OfflineModelManager(models_dir)
        translated_raw = manager.translate_lines(masked_lines)
    else:
        online_tr = GoogleTranslator(source='auto', target='tr')
        for i, m_line in enumerate(masked_lines):
            if not m_line.strip():
                translated_raw.append(m_line)
                continue
            try:
                res = online_tr.translate(m_line)
                translated_raw.append(res if res else m_line)
            except Exception as e:
                failed_chunks += 1
                translated_raw.append(m_line)
                if failed_chunks <= 3 and log_cb:
                    log_cb(f"[UYARI] Satır {i+1} çevrilemedi (Sebep: {type(e).__name__} - orijinal metin korundu).")

    return [protector.unmask(tr, tags) for tr, tags in zip(translated_raw, tags_list)]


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
