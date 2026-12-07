# A15 arama başarımı ölçümleri

Veri A14 frozen.json özetleriyle denetlenir. Etiketler tek AI görsel değerlendiricisinden gelir. İnsan etiketlemesi yapılmadığından bu sonuçlar keşif deneyi olarak raporlanmalıdır.

B0, sabit Türkçe açıklamalar üzerinde NFC ve Türkçe küçük harf dönüşümü sonrası harf/rakam token kümelerinin Jaccard benzerliğidir. Aynı skordaki sonuçlar kalıcı görsel kimliğiyle sıralanır. Sözcük kökü çıkarımı uygulanmaz. B0.json geliştirme ve test ortalamalarını, sorgu başına sonuçları ve negatif kontrollerin en yüksek skorlarını içerir.

B1, PyTorch FP32 görsel projeksiyonu ve DistilBERT metin gövdesinin maskeli ortalaması ile Dense projeksiyonudur. Görsellerin EXIF yönü düzeltilir ve kaynak CLIP processor kullanılır. Her iki dalın 512 boyutlu vektörleri L2 normalize edilir. Çalışma ortamı ayrı kaydedilir. Ham sıralamalar ve masaüstü süreleri tmp/a15 altındadır.

Pozitif kalite ortalamaları 30 test sorgusundan hesaplanır. Geliştirme ayrımı 10 sorgudur. Beş negatif kontrol ayrı raporlanır. Derece 2 binary ilgili kabul edilir. nDCG için kazanç 2^grade - 1, indirim log2(rank + 1) ve ideal sıralama bütün galeri dereceleridir. Eksik sonuçlar Precision@5 paydasını değiştirmez. Negatif sorgularda Recall ve nDCG tanımsız olarak null kaydedilir.

## Çalıştırma

Proje kökünden B0 ve ölçüt aracı çalıştırılır.

```powershell
python tools/a15_evaluate.py
```

A05/A06 kaynak checkpoint'leri ve tools/requirements-models.txt ortamı hazır olduğunda FP32 referansını çalıştırın.

```powershell
python tools/a15_fp32.py
python tools/a15_evaluate.py --runs tmp/a15/B1_runs.jsonl --output evaluation/a15/B1.json
```

B2 cihaz çıktısı aynı JSONL biçiminde ayrıca puanlanabilir. Satırlarda method_id, query_id, image_id, rank ve similarity bulunmalıdır. Bütün sorgular bulunmalı, görsel ve sıra tekrarları olmamalıdır.

A13 ekranı ve B2 Android ölçümleri Redmi üzerinde doğrulandı. Ayrıntılı kapsam ve tamamlanan ölçümler aşağıdadır.

## Ölçülen sonuçlar

30 test sorgusunun makro ortalamaları aşağıdadır. Negatif kontroller bu ortalamaya alınmadı.

| Yöntem | Recall@5 | Recall@10 | Precision@5 | Hit@5 | Hit@10 | nDCG@10 |
|---|---|---|---|---|---|---|
| B0 | 0.7019 | 0.7019 | 0.2267 | 0.8333 | 0.8333 | 0.5986 |
| B1 | 0.6750 | 0.7750 | 0.2467 | 0.8000 | 0.8333 | 0.6111 |

FP32 referansı Recall@10 ve nDCG@10 değerlerinde daha yüksek, Recall@5 ve Hit@5 değerlerinde daha düşük sonuç verdi. Yöntemlerin genel üstünlüğü veya istatistiksel anlamlılık iddiası yapılmadı. Etiketlerin tek AI değerlendiricisine dayanması ve küçük örneklem sonuçların yorumunu sınırlar.

## Redmi sonuçları

B2 Android/ONNX sürümü 200 görsel ve 45 sorguda çalıştı. 30 test sorgusunda Recall@5 67.50, Recall@10 76.30, Hit@5 76.67, Hit@10 83.33 ve nDCG@10 0.6118 ölçüldü.

İlk indeksleme yaklaşık 163,3 saniye sürdü. Değişmeyen üç yenilemede 0 yeniden kodlama oldu. Değişen tek fotoğraf 1 kez kodlandı. 90 sıcak çekirdek sorgusunda p50 124,6 ms, p95 174,7 ms ölçüldü. Çekirdek sorgusu boyunca görsel encoder çağrı sayısı 0. Gözlenen en yüksek PSS 626,8 MiB; örnekleme aralığı 500 ms. Bu örnekte görsel ve metin oturumları birlikte açıktır ve instrumentation maliyeti dahildir.

Sıcak süreler model oturumu yeniden kullanılarak ve kontrollü erişim görüntüsüyle ölçüldü. A13 gerçek ekran testi oturumu açan uygulama yolunu izler ve tek örnekte yaklaşık 1,8 saniyede görünür sonuç aldı. Bu değerler doğrudan birbirinin yerine kullanılamaz. 90 tekrarlı görünür UI süresi ve 200 görselin ayrı decoder/ön işleme/çıkarım/depolama süreleri ek geçişlerde tamamlandı. Ekleme/silme kontrolünün süreleri ayrı tek fotoğraflık test veritabanına aittir. Şarj ve pil sıcaklığı kayıtları redmi klasöründedir. Enerji tüketimi deneyi yapılmadı.

## Android tekrar üretimi

Güncel debug/test APK kurulu ve A11/A13 modelleri yüklenmiş telefonda çalıştırın. Araç yalnız belirtilen cihazı hedefler.

```powershell
python tools/a15_android_check.py --serial SERIAL --phase screen
python tools/a15_android_check.py --serial SERIAL --phase cold
python tools/a15_android_check.py --serial SERIAL --phase measure
python tools/a15_android_check.py --serial SERIAL --phase delta
python tools/a15_android_check.py --serial SERIAL --phase regression
```

Gerekirse --adb ile tam yolu verin. Ölçüm aracı frozen.json dosya özetlerini ve 200 görselin baytlarını kontrol eder. Sonuçlar tmp/a15 altında ve B2 puanları evaluation/a15/B2.json içinde saklanır. Normal galeri taramasını kullanan ekran ve erişim regresyon testleri galeri okuma izni ister. Testler yalnız kendilerinin oluşturduğu fotoğrafları temizler.

## Tamamlanan ekran ve aşama ölçümleri

Beş geliştirme sorgusuyla ısınmadan sonra 30 test sorgusu üçer kez, Kotlin Random(42) sırasıyla normal MainActivity üzerinden gönderildi. Model her gönderimde uygulamanın mevcut davranışıyla açılıp kapanır. Sorgu gönderiminden ilk sonuç öğesinin erişilebilirlik ağacında görünmesine kadar ölçülür. Küçük resmin tamamen çözümlenmesi bu gözlemin kapsamı dışındadır. Gözlem aralığı 25 ms.

90 örnekte ortalama 1.103 saniye, p50 1.099 saniye ve p95 1.213 saniye ölçüldü.

| Aşama | Örnek | Ortalama (ms) | p50 (ms) | p95 (ms) |
|---|---:|---:|---:|---:|
| Açma ve EXIF | 200 | 26.389 | 22.051 | 47.924 |
| Ön işleme ve Bitmap serbest bırakma | 200 | 172.992 | 165.686 | 244.470 |
| ONNX çıkarımı | 200 | 468.199 | 464.054 | 482.458 |
| L2 normalizasyonu | 200 | 0.025 | 0.023 | 0.034 |
| Room metadata ve vektör transaction | 200 | 30.061 | 29.486 | 45.331 |

Aşama geçişi üretim decoder, ön işlemci, görsel model ve Room depo işlevlerini sıralı çağırır. Depolama süresi metadata upsert ve vektör yazmasını aynı transaction içinde kapsar. Bu geçiş tam SinglePhotoIndexer uçtan uca süresi olarak yorumlanmamalıdır. Üretilen 200 vektör önceki Android deneyindeki vektörlerle cosine >= 0.99999 koşulunu sağladı.

İlk aşama geçişi tamamlandıktan sonra telefon ekranı uykuya geçti. Doğrulanan aşama kayıtları completed-phases.json içinde korundu. Ekran geçişinde aynı kaynakların kayıtlı vektörleri kullanıldı ve 200 görsel yeniden geçici olarak MediaStore üzerinden sunuldu. Test penceresi ve süreli WAKE_LOCK ekranı açık tuttu. Her sorgu öncesinde sonuç durumu temizlendi; galeri ızgarasının sonuç sanılmasını önlemek için arama başlığı ve görünür sonuç öğesi birlikte beklendi.

Her iki geçişten sonra oluşturulan 200 fotoğraf temizlendi. Bağımsız temizleme testi MediaStore ve katalogda test fotoğrafı kalmadığını doğruladı. Geçici ekran kilidi serbest bırakıldı. Ham kayıtlar redmi/remaining.json, faz kaynağı redmi/completed-phases.json, özet redmi/remaining_summary.json ve temizlik sonucu redmi/cleanup.json dosyalarındadır.

Tekrar üretim için önceki model ve veri kurulumu ardından çalıştırın.

```powershell
python tools/a15_android_check.py --serial SERIAL --phase remaining
python tools/a15_android_check.py --serial SERIAL --phase cleanup
python tools/a15_summarize_remaining.py
```

Ekran uyku kesintisi sonrası yalnız UI tekrarını çalıştırmak için önce cihazdaki eksiksiz, 200 vektör karşılaştırmalı remaining.json kaydını files/a15/completed-phases.json olarak koruyun ve --phase remaining-ui kullanın. Son özetleyici faz kaynağını, 200 görsel kimliğini, her test sorgusunun üç kez ölçüldüğünü ve temizlik sonucunu doğrular.
