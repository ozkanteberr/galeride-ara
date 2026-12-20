# Galeride Ara

Türkçe istem kullanarak galeride fotoğraf arayan Android uygulaması. KTÜ Bilgisayar Mühendisliği Bölümü
Mobil Programlama dersi dönem projesidir.

"karlı dağ", "sarı çiçek", "geçen yaz sahilde köpek" gibi serbest Türkçe istemlere uyan fotoğrafları telefondaki
galeride bulur. İnternet bağlantısı gerekmez ve fotoğraflar cihazdan çıkmaz.

## Özellikler

- Türkçe serbest metinle fotoğraf arama
- Tarih ifadeleriyle süzme: "dün", "geçen ay", "geçen yaz", "2023", "ağustosta"
- Galeride sık geçen Türkçe etiketlerle (çiplerle) göz atma
- Tek sözcüklük aramalar ("çorba") ve üst kategoriler ("hayvan", "taşıt", "yemek", "tatlı" gibi dokuz grup)
- Sonuçların "eşleşmeler" ve "daha az benzer sonuçlar" olarak ayrılması
- Fotoğraf önizlemesinde çekim tarihi, etiketler ve benzerlik bilgisi
- **Benzerlerini bul:** Önizlemedeki fotoğrafa benzeyen fotoğrafları listeleme. Fotoğrafın kayıtlı vektörü
  kullanılır, hiçbir model çalışmaz.
- Yeni fotoğrafların uygulama kapalıyken bile arka planda indekslenmesi
- Hazırlamayı kalıcı olarak duraklatma: kullanıcı "Devam et" diyene kadar yeni fotoğraflar da kendiliğinden işlenmez
- Yalnızca seçili fotoğraflara izin verildiğinde aramanın bu fotoğraflarla sınırlanması

## Nasıl çalışır

```
İndeksleme:  Galeri (MediaStore) ─► görsel model (CLIP ViT-B/32)
             ─► 512 sayılık vektör + en olası 5 Türkçe etiket + çekim tarihi ─► Room veritabanı

Arama:       Türkçe sorgu ─► tarih ifadesi ayrılır
             ─► kısa sorgu cümle kalıbına çevrilir ("çorba" ─► "bir çorba resmi")
             ─► çok dilli metin modeli ─► sorgu vektörü
             ─► kayıtlı indeksle karşılaştırma (vektör benzerliği + Türkçe etiket desteği)
             ─► eşleşen sonuçlar ve daha az benzer sonuçlar

Benzer:      seçilen fotoğrafın kayıtlı vektörü ─► kayıtlı indeksle karşılaştırma (model çalışmaz)
```

- **Önceden oluşturulan indeks:** Her fotoğraf yalnızca bir kez, galeriye eklendiğinde incelenir. Değişmeyen
  fotoğraflar tekrar incelenmez.
- **Aramada fotoğraf analizi yok:** Arama sırasında görsel model yüklenmez, ML Kit gibi bir araç ya da internet
  servisi kullanılmaz. Yalnızca yazılan sorgu telefonda işlenir.
- **Türkçe ek yapısına uyum:** "köpeğim" sözcüğü "köpek" kavramıyla eşleşir, "kardeşim" ise yanlışlıkla "kar"
  kavramıyla eşleşmez. Sözlükte 260 gündelik Türkçe kavram ve dokuz üst kategori vardır. "hayvan" sorgusu köpek,
  kedi, at gibi etiketleri taşıyan fotoğrafları da öne çıkarır.

## Sonuçlar

XM3600 veri setinden rastgele seçilen 200 fotoğraf ve 30 Türkçe test sorgusuyla ölçülmüştür.

| Ölçüt | Yalnız vektör benzerliği | Önceki ayarlar (λ = 0,1) | Bu sürüm (λ = 0,2) |
|---|---|---|---|
| nDCG@10 | 0,613 | 0,632 | **0,635** |
| Recall@5 | %67,5 | **%70,0** | %67,6 |
| Recall@10 | %76,3 | **%77,5** | %74,4 |
| Precision@5 | %24,7 | **%26,7** | %26,0 |

Kısa sorgu kalıbı, etiket kalıpları, λ ve sonuç eşiği test verisinde kullanılmayan 3.400 XM3600 fotoğrafıyla
seçilmiştir. Bir kavram, fotoğrafın bütün Türkçe açıklamalarında geçiyorsa doğru cevap sayılmıştır
(`python tools/short_queries.py`, sonuçlar `evaluation/short_queries.json`).

| Ölçüt (3.400 fotoğraf) | Önceki ayarlar | Bu sürüm |
|---|---|---|
| 159 tek sözcüklük kavram sorgusu, nDCG@10 | 0,384 | **0,529** |
| 9 üst kategori sorgusu, nDCG@10 | 0,435 | **0,755** |
| Karşılığı olmayan kontrol sorgularında gösterilen sonuç | 3,4 | **0,2** |

30 test sorgusu az olduğu için bu sürüm ile yalnız vektör benzerliği arasındaki fark istatistiksel olarak anlamlı
değildir: sorgu sorgu bakıldığında 11 sorgu iyileşmiş, 9 sorgu kötüleşmiştir (nDCG@10 farkı için %95 bootstrap
aralığı −0,060 ile 0,109). Türkçe etiketler sahne ve ilişki sorgularına yardım eder, eylem sorgularında ise zarar
verir ("otlayan hayvanlar" sorgusunda otlamayan hayvanlar da öne çıkar). Ölçüm `python tools/paired_comparison.py
--repo .` ile tekrarlanabilir, sonuçlar `evaluation/paired_comparison.json` dosyasındadır.

Bilinen sınırlılıklar: tek başına "at", "cami" ya da "şelale" yazıldığında doğru fotoğraf "en yakın sonuçlar"
listesinde çıkar ama kesin eşleşme sayılmaz. Üst kategori aramalarında birkaç ilgisiz fotoğraf da gösterilebilir.

### Redmi Note 7'de önceki sürümle karşılaştırma

Önceki sürüm uygulamanın 7 Aralık 2026 tarihli hâlidir: arama yalnızca vektör benzerliğiyle yapılıyor, 32 bitlik
görsel model telefona ayrıca kopyalanıyor, metin modeli ve vektörler her aramada yeniden yükleniyordu. İki sürüm
aynı telefonda, aynı 200 fotoğraf ve aynı sorgularla ölçülmüştür (90 arama, ortanca değerler).

| Ölçüm | Önceki sürüm | Bu sürüm |
|---|---|---|
| 200 fotoğrafın ilk indekslenmesi | 163,3 s | **112,1 s** |
| Arama süresi (ekrana çizim hariç) | 125 ms | **44 ms** |
| Sonucun ekrana gelmesi | 1.099 ms | **178 ms** |
| Benzer fotoğraf sonuçlarının ekrana gelmesi | – | 95 ms |
| En yüksek bellek kullanımı | **626,8 MiB** | 1.007,8 MiB |
| Telefonda üretilen sıralamanın kalitesi (nDCG@10) | 0,612 | **0,635** |

Bellek artışının büyük kısmı, APK'dan kopyalanmadan okunan model dosyalarının sayfalarıdır (yaklaşık 300 MiB).
Ölçümler `python tools/current_device_check.py --serial <seri> --phase backend|screen` ile tekrarlanabilir,
sonuçlar `evaluation/current_device/` klasöründedir.

Benzer fotoğraf araması aynı galeride, aynı sorguda açıkça ilgili sayılan fotoğraflar benzer kabul edilerek
ölçülmüştür. 76 fotoğrafın %80'inde ilk 5 sonuçta en az bir benzer fotoğraf vardır (rastgele seçimde %21).
Ölçüm `tools/similar_photos.py` ile tekrarlanabilir.

Ölçütlerin açıklaması ve tüm deneyler raporda, ham sonuçlar `evaluation/` klasöründedir.

## Kullanılan teknolojiler

Kotlin, Jetpack Compose, ViewModel/StateFlow, Room (SQLite), WorkManager, MediaStore, Coil, ONNX Runtime
Android. Modeller: [clip-ViT-B-32-multilingual-v1](https://huggingface.co/sentence-transformers/clip-ViT-B-32-multilingual-v1)
ve [clip-ViT-B-32](https://huggingface.co/sentence-transformers/clip-ViT-B-32).

## Kurulum ve derleme

Gereksinimler: JDK 17, Android SDK 36, Python 3.11+ (yalnızca model hazırlığı için).

1. **Modelleri hazırla** (bir kez). Kaynak modeller [tools/README.md](tools/README.md) adımlarıyla indirildikten
   sonra:

   ```powershell
   python tools/prepare_app_models.py
   ```

   Modeller `model-assets/models/` klasörüne yazılır ve derlemede APK'ya eklenir. Bu klasör boyutu nedeniyle
   Git'e eklenmez.

2. **Derle ve test et:**

   ```powershell
   ./gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug
   ```

3. APK'yı Android 8.0 veya üzeri 64-bit bir cihaza yükleyin. Galeri izni verildiğinde fotoğraflar arka planda
   hazırlanır ve hazırlanan fotoğraflar hemen aranabilir.

## Proje yapısı

- `core/`: Arama mantığı (saf Kotlin, Android'den bağımsız, birim testli). Türkçe kavram eşleme, tarih
  ifadeleri, sıralama ve eşik.
- `app/`: Android uygulaması. Arayüz (`ui/`), galeri erişimi, veritabanı, model çalıştırma ve indeksleme (`data/`).
- `tools/`: Model hazırlama, değerlendirme ve rapor üretme betikleri.
- `evaluation/`: Test verisi ve ölçüm sonuçları.

## Sınırlamalar

- Doğru cevapları belirleyen puanlar bir yapay zekâ aracıyla verilmiştir ve insanlarca kontrol edilmemiştir.
  Sonuçlar ön bulgu olarak değerlendirilmelidir.
- Model fotoğraftaki yazıları okuyamaz ve kişileri tanıyamaz.
- Modeller uygulamanın içinde olduğu için APK yaklaşık 370 MB'tır.

## Referanslar

[PicQuery](https://github.com/greyovo/PicQuery) yaklaşım referansı olarak incelenmiştir, kodu kopyalanmamıştır.
Model kaynakları ve lisansları `docs/MODEL_REFERENCES.json` ve `tools/licenses/` altındadır.
