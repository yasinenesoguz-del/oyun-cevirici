# GameT-1 Fast

Python 3.12 ve PyTorch 2.16 CPU ile test edildi. Bu klasörde çalıştırın.

    python -m pip install torch
    python game.py "Take the sword." "Hello [name]!"
    python game.py < english.txt > sonuc.tsv
    python -m unittest discover

Çıktıda her satırın başında bellek, model veya incele durumu bulunur. İnceleme gerektiren girdiler korunur. Model hatalı anlam üretebilir. Oyun dosyalarına otomatik yazmaz.

model.pt 3600 adımlık çıkarım ağırlıklarını ve sözlüğü taşır. Kodlayıcı her grupta bir kez çalışır. Sadece son konumun sözcük puanları hesaplanır. 72 ayrılmış komutta 70, 100 kısa diyalogda 5, 31 yeni oyun satırında 0 tam eşleşme ölçüldü. Bellek bu testlere dahil edilmedi.

İsteğe bağlı yerel renpy.tsv dosyasında her satır İngilizce metin, Türkçe metin ve kaynak alanlarından oluşur. Alanları sekmeyle ayırın. Başlık eklemeyin. Bu dosya Git tarafından yok sayılır. Eğitimde kullanılan özel oyun metinleri dağıtılmaz.

python fast_train.py mevcut Beta verisi ve varsa yerel çiftlerle sıfırdan beta.pt oluşturur. model.pt değişmez. Özel veriler olmadan aynı ağırlıklar yeniden üretilemez.

## Android için GameT Fast

Mobil model, yukarıdaki temel ağırlıklardan 700 ek adımla eğitildi. Eğitimde 1.872 örnek kullanıldı. Bunların 95’i yeni arayüz ve oyun ifadeleridir. ONNX ile birebir eşleşme ölçümleri aşağıdadır.

| Küme | Eşleşme |
| --- | ---: |
| Eğitim | 1815 / 1872 |
| Eğitimdeki ek ifadeler | 95 / 95 |
| Ayrılmış eşya komutları | 72 / 72 |
| Ayrılmış diyaloglar | 6 / 131 |

Diyalog testinde tek referans kullanılır. Serbest diyaloglarda genelleme sınırlıdır. Android yalnızca eğitimde doğrulanan 1.812 uygun girdi ve çıktı çiftinin SHA-256 değerlerini kontrol için kullanır. Test çiftleri bu listeye girmez. Her eşleşmede ONNX çıkarımı çalışır. Çıktı beklenen değeri vermezse ya da GameT yüklenemezse Töz devreye girer.

### Kendi verinizle uyarlama

Bu klasörde, gerekiyorsa yerel renpy.tsv dosyasını hazırlayın. Eğitim ve dışa aktarma sırasında aynı dosyayı kullanın. Aşağıdaki komutlar yeni ağırlıkları geçici bir dizine yazar. Son komut uygulamadaki iki ONNX dosyasını ve vocab.json dosyasını günceller.

    python -m pip install torch==2.16.0 onnx==1.17.0 onnxruntime==1.22.1
    python adapt.py /tmp/gamet-mobile.pt
    python export_mobile.py /tmp/gamet-mobile.pt ../../app/src/main/python/gamet_mobile

Dışa aktarıcı, örnek cümlelerde ONNX ve PyTorch sonuçlarını karşılaştırır. Mobil sözlük, eğitim metinlerindeki tekil sözcükleri içerir. Hassas verilerle eğitilmiş ağırlıkları ve sözlüğü paylaşmayın.
