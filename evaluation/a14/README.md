# A14 değerlendirme verisi

Resmî XM3600 kaynağının sıralı 3.600 kimliğinden Python Random(42).sample ile 200 kimlik seçildi. selected_ids.json seçim kaydıdır. Fotoğraflar tmp/a14/images altında bulunur. images.jsonl kaynak bağlantısını, hak sahibini, lisansı, Türkçe açıklamaları ve yerel dosya özetini içerir. Kaynak arşiv özetleri sources.json içindedir. Açıklamalar Google tarafından CC BY 4.0 ile yayımlanmıştır. Fotoğraf lisansları her görselin kendi kaydındadır.

## Sorgular ve ilgililik

Beş kategoride sekizer pozitif sorgu bulunur. Her kategoride ilk ikisi geliştirme, kalan altısı test kapsamındadır. Beş negatif kontrol ile toplam 45 sorgu vardır. İlgililik dereceleri 0, 1 ve 2 olarak 9.000 çiftin tamamında kayıtlıdır. Pozitif sorguların en az bir derece 2 eşleşmesi vardır. Negatif sorguların görsel incelemesinde derece 1 veya 2 atanmadı.

Etiketleri Codex tek AI değerlendiricisi olarak numaralı küçük görsel sayfalarını inceleyerek verdi. Model skorları açılmadı. Beş belirgin sorgu için 1.000 çift, önceki derece tablosu gösterilmeden yeniden incelendi. Bu seçim rastgele örneklem değildir. annotation_method.json yöntem ve sınırlamaları kaydeder. Küçük nesneler ve belirsiz hareketler küçük görsel sayfalarında gözden kaçabilir. İnsan değerlendirmesi yapılmadı. Rapor bu veriyi AI tarafından etiketlenmiş keşif deneyi olarak tanımlamalıdır. İnsan benchmark'ı veya bağımsız değerlendiriciler arası uyum iddiası kullanılamaz.

judgments.tsv ilk dereceyi, yeniden incelemeyi ve notu saklar. qrels.tsv ölçüm aracının okuyacağı üç sütunlu sürümdür. Kaynak açıklamalarında görülen uyumsuzluklar nedeniyle açıklamalar otomatik ground truth olarak kullanılmadı. Bayt düzeyinde kopya bulunmadı. Yakın kopya tespiti sistematik olarak yapılmadı.

## Yeniden hazırlama

Kaynakları aşağıdaki resmî bağlantılardan tmp/a14 altına aynı dosya adlarıyla indirin.

- [Açıklamalar](https://google.github.io/crossmodal-3600/web-data/captions.zip)
- [Görsel atıfları](https://google.github.io/crossmodal-3600/web-data/image_attributions.csv)
- [Görseller](https://open-images-dataset.s3.amazonaws.com/crossmodal-3600/images.tgz)

Proje kökünde Python ve Pillow ile çalıştırın.

```powershell
python tools/a14_prepare.py
python tools/a14_validate.py --freeze
```

Doğrulayıcı eksik çiftleri, uygunsuz dereceleri, yetersiz yeniden incelemeyi, model deneyi öncesi pozitif/negatif koşullarını ve görsel özetlerini denetler. frozen.json dondurulan dosyaların özetlerini tutar. Veri değişirse deney yeni veri revision'ıyla tekrar yürütülmelidir. A15 ölçümleri henüz çalıştırılmadı.
