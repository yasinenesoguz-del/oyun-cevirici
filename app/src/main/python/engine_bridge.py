import os
import re
import shutil
import zipfile
import traceback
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


def diagnose_exception(exc):
    """Teknik Python/Android hatalarını kullanıcının anlayacağı Sebep ve Çözüm formatına çevirir."""
    raw = str(exc)
    err_type = type(exc).__name__

    if isinstance(exc, zipfile.BadZipFile) or "not a zip file" in raw.lower():
        return (
            f"[HATA TÜRÜ: Bozuk Arşiv ({err_type})]\n"
            "• SEBEP: Seçtiğiniz APK veya model ZIP dosyası yarım inmiş, bozulmuş ya da gerçek bir arşiv formatında değil.\n"
            "• ÇÖZÜM: Dosyayı yeniden indirin ve ZIP/APK boyutunun 0 MB olmadığından emin olun."
        )
    if "model.bin" in raw:
        return (
            f"[HATA TÜRÜ: Eksik Yapay Zeka Modeli]\n"
            "• SEBEP: İçe aktarılan ZIP paketinin ana dizininde 'model.bin' bulunamadı. Model dosyaları bir alt klasörün içinde kalmış veya yanlış formatta (örneğin PyTorch .pt/.safetensors) olabilir.\n"
            "• ÇÖZÜM: CTranslate2 formatına dönüştürülmüş model dosyalarını doğrudan ZIP'in kök dizinine sıkıştırıp tekrar yükleyin."
        )
    if "tokenizer" in raw.lower() or ".model" in raw:
        return (
            f"[HATA TÜRÜ: Eksik Tokenizer Dosyası]\n"
            "• SEBEP: Yapay zeka modelinin kelimeleri parçalaması için gereken '.model' (SentencePiece) uzantılı sözlük dosyası pakette yok.\n"
            "• ÇÖZÜM: Model ZIP paketinin içine 'sentencepiece.bpe.model' veya 'source.spm' dosyasını da ekleyin."
        )
    if "Henüz harici bir model" in raw:
        return (
            f"[HATA TÜRÜ: Model Seçilmedi]\n"
            "• SEBEP: 'Çevrimdışı Yerel AI' seçeneğini işaretlediniz ancak cihaz hafızasında henüz yüklü bir yapay zeka modeli yok.\n"
            "• ÇÖZÜM: Önce '2. Harici Yapay Zeka Modeli İçe Aktar' butonundan model ZIP dosyasını yükleyin veya 'Çevrimiçi Motor' seçeneğini kullanın."
        )
    if "Desteklenmeyen APK yapısı" in raw:
        return (
            f"[HATA TÜRÜ: Uyumsuz Oyun Motoru]\n"
            "• SEBEP: Bu APK içinde Ren'Py ('assets/x-game') veya HTML/RPG Maker ('assets/www') klasörleri bulunamadı. Oyun Unity (libil2cpp.so), Unreal Engine veya yerel Java/Kotlin ile yazılmış olabilir.\n"
            "• ÇÖZÜM: Yalnızca Ren'Py veya HTML/Cordova/RPG Maker tabanlı APK dosyalarını seçin."
        )
    if "Connection" in err_type or "Timeout" in err_type or "Max retries" in raw or "NameResolutionError" in raw:
        return (
            f"[HATA TÜRÜ: İnternet Bağlantı Sorunu ({err_type})]\n"
            "• SEBEP: Çevrimiçi çeviri sunucusuna ulaşılamadı veya bağlantınız işlem sırasında koptu.\n"
            "• ÇÖZÜM: İnternet bağlantınızı kontrol edip tekrar deneyin ya da Çevrimdışı Yerel AI moduna geçin."
        )
    if isinstance(exc, MemoryError) or "std::bad_alloc" in raw or "OutOfMemory" in raw:
        return (
            f"[HATA TÜRÜ: Yetersiz RAM Belleği]\n"
            "• SEBEP: Yüklenen yapay zeka modeli veya ayrıştırılan oyun dosyası telefonun kullanılabilir RAM sınırını aştı.\n"
            "• ÇÖZÜM: Arka plandaki uygulamaları kapatın ve daha küçük boyutlu (örneğin 600M INT8) bir CTranslate2 modeli kullanın."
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
        "• ÇÖZÜM: Aşağıdaki teknik dökümü kopyalayarak inceleyin veya farklı bir APK/model ile tekrar deneyin.\n"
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
        self.translator = None
        self.sp_source = None
        self.sp_target = None

    def import_model_zip(self, zip_path):
        try:
            target_dir = os.path.join(self.models_dir, "active_model")
            if os.path.exists(target_dir):
                shutil.rmtree(target_dir)
            os.makedirs(target_dir, exist_ok=True)

            with zipfile.ZipFile(zip_path, 'r') as zf:
                zf.extractall(target_dir)

            files = os.listdir(target_dir)
            if "model.bin" not in files:
                raise FileNotFoundError("Seçilen pakette 'model.bin' bulunamadı!")
            sp_files = [f for f in files if f.endswith(".model")]
            if not sp_files:
                raise FileNotFoundError("Tokenizer (.model) dosyası bulunamadı!")
            return target_dir
        except Exception as e:
            raise RuntimeError(diagnose_exception(e))

    def load_active_model(self):
        if not OFFLINE_AI_AVAILABLE:
            raise RuntimeError("Çevrimdışı yapay zeka kütüphanesi (ctranslate2) derlemeye dahil edilmemiş.")
        target_dir = os.path.join(self.models_dir, "active_model")
        if not os.path.exists(os.path.join(target_dir, "model.bin")):
            raise FileNotFoundError("Henüz harici bir model içe aktarılmadı.")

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


def translate_text_list(lines, mode="online", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    protector = TagProtector()
    masked_lines = []
    tags_list = []

    for line in lines:
        m, t = protector.mask(line)
        masked_lines.append(m)
        tags_list.append(t)

    translated_raw = []
    batch_size = 16
    failed_chunks = 0

    if mode == "offline":
        manager = OfflineModelManager(models_dir)
        for i in range(0, len(masked_lines), batch_size):
            batch = masked_lines[i:i+batch_size]
            translated_raw.extend(manager.translate_lines(batch))
            if log_cb:
                log_cb(f"[AI] Çevrildi: {min(i + len(batch), len(masked_lines))}/{len(masked_lines)} satır")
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
                    log_cb(f"[UYARI] Satır {i+1} çevrilemedi (Sebep: {type(e).__name__} - sunucu yanıt vermedi, orijinal metin korundu).")
            if log_cb and (i + 1) % 25 == 0:
                log_cb(f"[ÇEVRİMİÇİ] İlerleme: {i + 1}/{len(masked_lines)} satır")

    if failed_chunks > 0 and log_cb:
        log_cb(f"[ÖZET] Toplam {failed_chunks} satır ağ kesintisi/hız sınırı sebebiyle orijinal dilinde bırakıldı.")

    return [protector.unmask(tr, tags) for tr, tags in zip(translated_raw, tags_list)]


def start_apk_translation(apk_path, output_apk_path, mode="online", work_dir="/data/local/tmp/ceviri_work", models_dir="/sdcard/OyunCevirici/models", log_cb=None):
    try:
        if log_cb:
            log_cb("[1/4] APK arşivi açılıyor ve oyun motoru taranıyor...")

        if os.path.exists(work_dir):
            shutil.rmtree(work_dir)
        os.makedirs(work_dir, exist_ok=True)

        with zipfile.ZipFile(apk_path, 'r') as zf:
            zf.extractall(work_dir)

        renpy_dir = os.path.join(work_dir, "assets", "x-game")
        www_dir = os.path.join(work_dir, "assets", "www")

        def translator_fn(lines):
            if log_cb:
                log_cb(f"[2/4] {len(lines)} adet diyalog/metin satırı bulundu, çeviri başlatılıyor...")
            return translate_text_list(lines, mode=mode, models_dir=models_dir, log_cb=log_cb)

        if os.path.exists(renpy_dir):
            engine = "Ren'Py"
            if log_cb:
                log_cb("[TESPİT] Oyun Motoru: Ren'Py bulundu.")
            process_renpy_game(renpy_dir, translator_fn)
        elif os.path.exists(www_dir):
            engine = "HTML / RPG Maker"
            if log_cb:
                log_cb("[TESPİT] Oyun Motoru: HTML / RPG Maker bulundu.")
            process_html_game(www_dir, translator_fn)
        else:
            raise ValueError("Desteklenmeyen APK yapısı! Yalnızca Ren'Py ve HTML tabanlı oyunlar desteklenir.")

        if log_cb:
            log_cb("[3/4] Çevrilen dosyalar APK yapısına geri paketleniyor...")
        repack_and_sign_apk(work_dir, output_apk_path)
        shutil.rmtree(work_dir, ignore_errors=True)
        return f"{engine} oyunu başarıyla Türkçeleştirildi."
    except Exception as e:
        shutil.rmtree(work_dir, ignore_errors=True)
        raise RuntimeError(diagnose_exception(e))
