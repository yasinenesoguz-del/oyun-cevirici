# GameT-1 Alpha

[Telefondan Colab'da aç](https://colab.research.google.com/github/yasinenesoguz-del/oyun-cevirici/blob/gamet-1-alpha/gamet1/GameT-1.ipynb)

İlk iki kod hücresini çalıştır. Fiil ve eşya seçimlerini değiştirip ikinci hücreyi tekrar çalıştırabilirsin. Üçüncü hücre isteğe bağlı eğitim içindir. Kayıt indirilmezse oturum kapanmadan önce Colab dosyalarından gamet1.pt dosyasını indir.

## Deney

Rastgele başlatılmış, 175.533 parametreli PyTorch Transformer. İki kodlayıcı ve iki çözücü katmanı, dört dikkat başlığı, 64 boyutlu sözcük gösterimi. Önceden eğitilmiş model kullanılmadı. alpha.pt yalnızca çıkarım ağırlıklarını FP16 biçiminde içerir. Defter bunları CPU için FP32 olarak yükler.

train.py içindeki 8 fiil ve 12 eşya ile üretilen 96 komut tek bir kalıbı izler. Her altıncı eşleşme ayrıldı. Tüm kelimeler eğitimde var. CPU üzerinde PyTorch 2.16.0 ile 200 tam veri adımından sonra 80/80 eğitim ve 16/16 ayrılmış komut birebir eşleşti. Kaydedilen ağırlıklar tekrar yüklendiğinde de 16/16 elde edildi. Örnek olarak “Repair the ring.” için “Yüzüğü onar.” üretildi.

Bu deney sadece bilinen kelimelerin yeni birleşimlerini ölçer. Sözlük dışı kelimeler, serbest diyaloglar ve yer tutucular desteklenmiyor. Android uygulaması değişmedi. Töz ile hız veya kalite karşılaştırması yapılmadı.

## Yerel deneme

Python 3.12 ve CPU destekli PyTorch ile gamet1 klasöründe çalıştır.

```sh
python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
python test_alpha.py
python train.py --steps 200
python train.py --resume --steps 50
```

gamet1.pt tam eğitim kaydıdır. Yalnızca kendi kayıtlarını kullan. train.py veya alpha.pt değiştiğinde python make_notebook.py ile defterin dosya doğrulama değerlerini yenile.
