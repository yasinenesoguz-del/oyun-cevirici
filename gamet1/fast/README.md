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
