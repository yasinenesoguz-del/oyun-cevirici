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

## Geliştirme

```bash
./gradlew assembleDebug
python3 -m unittest discover -s app/src/test/python -p "test_*.py"
```

Android Studio geliştirme için JDK 17 ve Android SDK 34 gerektirir.