# GameT-1 Beta

[Colab'da aç](https://colab.research.google.com/github/yasinenesoguz-del/oyun-cevirici/blob/gamet-1-beta/gamet1/beta/GameT-1-Beta.ipynb). İlk iki hücre çeviri için yeterli. Üçüncü hücre testleri, dördüncü hücre isteğe bağlı eğitimi çalıştırır.

## Deney

PyTorch 2.16.0 CPU ile sıfırdan 1.200 adım, her adımda 48 örnek. 515.647 parametre, 1.439 sözlük girdisi. 24 kalıp ve 24 nesneden 504 eğitim, 72 test komutu üretildi. Ek olarak 1.000 doğal cümle eğitimde, 100 doğal cümle testte kullanıldı. Türkçe referansla büyük harf ve noktalama dahil tam eşleşme ölçüldü.

| Ayrılmış grup | FP16 dosyası CPU'da FP32 olarak yüklendiğinde |
| --- | --- |
| Bilinen kalıpların yeni birleşimleri | 72/72 |
| Kısa doğal diyaloglar | 10/100 |

Örneğin “Help us.” doğru çevrildi. “Run!” için “Ayrılmayın!” üretildi. Tam eşleşme anlamı koruyan alternatifleri de reddeder. Ölçüm ham model çıktısını kullanır. Demo ise bilinmeyen sözcüklerle veya bazı oyun etiketleriyle karşılaşırsa kaynak metni korur. Sözlük küçük, diyalogların çoğu çok kısa ve bağlamsız. Android performansı ölçülmedi. Bu sürüm APK çevirisinde kullanılmıyor.

## Kaynaklar

[ManyThings](https://www.manythings.org/anki/tur-eng.zip) üzerinden [Tatoeba](https://tatoeba.org/) 13 Şubat 2026 derlemesi, [CC BY 2.0 France](https://creativecommons.org/licenses/by/2.0/fr/). dialogue.tsv içinde seçilen özgün satırların yazarları ve kimlikleri korunur. prepare.py kısa cümleleri anahtar sözcüklerle filtreler ve aynı İngilizce metin için ilk eşleşmeyi tutar. Bu seçim örnekleri kısa ifadelere doğru kaydırır. Arşiv aynıysa python prepare.py tur.zip ile yeniden üretilebilir.

## Yerel kullanım

Python 3.12 ve PyTorch ile bu klasörde çalıştır.

```sh
python test_beta.py
python demo.py
```

Sıfırdan eğitim için python beta.py çalıştır. beta.pt tam kayıttır. Devam etmek için python -c "import beta; beta.fit(resume=True, steps=100)" kullan. python export.py çıkarım ağırlıklarını preview.pt içine yazar. Dosyalar değiştiğinde python make_notebook.py ile defterin doğrulama değerlerini güncelle. Defter belirtilen GitHub dalından indirme yapar.
