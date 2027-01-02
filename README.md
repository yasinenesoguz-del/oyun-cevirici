# Oyun Çevirici

Android üzerinde APK oyunlarını Türkçeye çevirmeyi amaçlayan açık kaynaklı bir araçtır.

## Desteklenen motorlar

- Ren'Py (`.rpy`, `.rpyc`, `.rpa`)
- HTML / RPG Maker MV-MZ
- TyranoScript (`.ks`)
- JSON tabanlı görsel romanlar
- Unity ve benzeri metin / CSV / PO / Properties içerikler
- Kirikiri2 (`.xp3`)
- RPG Maker XP / VX / VX Ace (`.rvdata`, `.rvdata2`, `.rxdata`)

## Çeviri motorları

- Google Translate ve MyMemory üzerinden çevrimiçi çeviri
- ONNX tabanlı İngilizce → Türkçe çevrimdışı model
- Çeviri belleği ve onaylanan terim sözlüğü
- Onaylanan karakter adları ve sabit terimler çeviri sırasında korunur; terimle çelişen eski önbellek girdileri yeniden çevrilir.
- ONNX oturumları tek APK işlemi boyunca tekrar kullanılır; onaylı ortak çeviriler yedeklemeden geri yüklenebilir ve diğer motorlarda da kullanılır.

## Ren’Py oyununu telefonda çevirme

1. Orijinal APK’yı seçin. Kaynak olarak İngilizceyi, hedef olarak Türkçeyi seçin.
2. Çevrimdışı modu ve gömülü Töz modelini seçin. Ren’Py ayarını **Otomatik** bırakın.
3. Sonuçta değişen senaryo satırı sayısını ve GameT’nin doğruladığı çeviri sayısını kontrol edin. Oyunun dil ekranında Türkçe veya Turkce görünebilir. İngilizce seçeneğini koruyan oyunlarda o seçeneği deneyin.

Otomatik mod, oyunun kendi İngilizce dil paketini zorunlu tuttuğu durumlar için uyumlu, açıkta duran iki bölümlü RPC2 dosyalarının her iki bölümünü de günceller. Kaynak .rpy dosyası olan senaryolarda ve desteklenmeyen biçimlerde bu işlem yapılmaz. **Bağımsız Türkçe** modunda özgün dil dosyaları korunur. Yalnızca menü değişmişse İngilizce dil paketiyle çalışan bu akış paketlemeyi durdurur.

Oyunla gelen yazı tiplerinde Türkçe harfler eksikse veya kapsamları okunamıyorsa çıktı sadeleştirilir. Örneğin “Boş yuva” oyuna “Bos yuva” olarak yazılır. Çeviri belleğinde Türkçe harfler saklanır.

APK açılırken, yeniden paketlenirken ve imzalanırken geçici kopyalar oluşur. Büyük oyunlar için cihazda yeterli boş alan bırakın. Farklı imzayla üretilen oyun mevcut kurulumun üzerine yüklenemeyebilir. Kayıtları yedekleyin.

## Geliştirme

```bash
./gradlew assembleDebug
PYTHONPATH=app/src/main/python python3 -m unittest discover -s app/src/test/python -p "test_*.py"
```

Android Studio geliştirme için JDK 17 ve Android SDK 34 gerektirir.

## GameT-1

İngilizceden Türkçeye deneysel çeviri modelleri [Alpha](gamet1/README.md), [Beta](gamet1/beta/README.md) ve [Fast](gamet1/fast/README.md) klasörlerinde bulunur. Android uygulaması, çevrimdışı Ren’Py çevirisinde Fast modelinin mobil ONNX sürümünü Töz ile birlikte çalıştırır. Onaylı bellek ve terimler önceliklidir. GameT yalnızca bilinen bir ifade için kontrol edilmiş Türkçe karşılığı yeniden üretebildiğinde kullanılır. Yeni diyaloglar ve doğrulanamayan sonuçlar yerel Töz modeline gider. Telefon eğitim yapmaz.
