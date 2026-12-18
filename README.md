# Galeride Ara

Türkçe istem kullanarak galeride fotoğraf arayan Android uygulaması (KTÜ Mobil Programlama dönem projesi).
"geçen yaz sahilde köpek", "karlı dağ", "doğum günü pastası" gibi serbest Türkçe tarifleri, internet
bağlantısı olmadan ve fotoğrafları cihazdan çıkarmadan eşleştirir.

## Nasıl çalışır

```
Galeri (MediaStore) ──► Arka plan indeksleme (WorkManager, ön plan bildirimi)
                          görsel CLIP ViT-B/32 ─► 512 boyutlu vektör + 5 Türkçe kavram etiketi ─► Room
Arama:  Türkçe sorgu ─► tarih ifadesi ayrıştırma ("geçen yaz", "2023", "ağustosta")
                     ─► çok dilli CLIP metin modeli (açık tutulur) ─► sorgu vektörü
                     ─► bellekteki indekste kosinüs + Türkçe etiket desteği (hibrit sıralama)
                     ─► güven eşiği: "eşleşmeler" ve "daha az benzer sonuçlar"
```

- **Ön analiz edilmiş indeks (ödev 2.1a):** Her fotoğraf yalnızca bir kez, eklendiğinde analiz edilir.
  Vektörler ve 260 kavramlık Türkçe sözlükten hesaplanan etiketler Room'da saklanır. Yeni fotoğraflar
  MediaStore tetikleyicisiyle uygulama kapalıyken de indekslenir.
- **Aramada dinamik görüntü analizi yok (ödev 2.1b):** Arama sırasında görsel model hiç yüklenmez,
  ML Kit gibi bir servis çağrılmaz. Yalnızca kısa Türkçe sorgu kodlanır, ardından saklanan vektörlerle
  karşılaştırılır.
- **Türkçeye özgü işlemler:** Türkçe küçük harf dönüşümü (I/ı, İ/i), ek ve ünsüz yumuşaması farkındalıklı
  kavram eşleme ("köpeğim" → köpek, "kitabı" → kitap; "kardeşim" kar ile eşleşmez), Türkçe tarih ifadeleri.

## Ölçülen sonuçlar

XM3600 alt kümesi: 200 fotoğraf, 45 Türkçe sorgu (10 geliştirme, 30 test, 5 negatif kontrol).
Ayrıntılar `evaluation/` altındadır.

| Test kümesi (30 sorgu) | Yalnız kosinüs | Hibrit (bu sürüm) |
|---|---|---|
| nDCG@10 | 0,613 | **0,632** |
| Recall@5 | 0,675 | **0,700** |
| Recall@10 | 0,763 | **0,775** |
| Precision@5 | 0,247 | **0,267** |

- Hibrit ağırlık (0,1) sabit, sınırlı bir eşitlik bozucudur. Geliştirme kümesinde daha büyük ağırlıklar daha
  iyi görünse de 10 sorguya aşırı uyum riski nedeniyle seçilmedi (`evaluation/concepts_hybrid.json`).
- Güven eşiği hibrit skorlara göre yeniden ayarlandı (en az 0,25, en iyiden en fazla 0,04 düşüş;
  `evaluation/search_filter_hybrid.json`). Sonuçsuz test sorgusu sayısı 4'ten 2'ye indi. Eşiğin altında
  kalan adaylar "Daha az benzer sonuçlar" bölümünde gösterilir.
- Görsel model FP16 ağırlıklarla saklanır, hesaplama FP32 yapılır: 351,6 MB → 176,1 MB, A14 vektörleri
  aynıdır (kosinüs 1,0). INT8 nicemleme denendi ve kalite kaybı (test nDCG 0,587) nedeniyle reddedildi.
- Fotoğraflar 448 piksel kısa kenarla, ikinin kuvveti örnekleme ile çözülür. Tam çözünürlüğe göre kosinüs
  ≥ 0,992'dir ve metrikler değişmez. 50 MP bir fotoğraf için bellek ihtiyacı ~200 MB'tan birkaç MB'a iner.

## Optimizasyonlar

| Konu | Önce | Şimdi |
|---|---|---|
| Model kurulumu | adb ile elle kopyalama | APK içinde, sıkıştırmasız; kopyalanmadan bellek eşlemeyle (mmap) okunur |
| Model bütünlüğü | Her model açılışında ~490 MB SHA-256 (her sorguda dahil) | APK sürümü başına bir kez doğrulama |
| Sorgu gecikmesi | Her aramada metin modeli açılıyordu (~1,1 sn) | Model açık tutulur, uygulama açılırken ısıtılır |
| Arama indeksi | Her sorguda galeri taraması ve Room okuma | Bellekte önbellek; Room değişince geçersizleşir |
| Görsel model | Her indekslemede açılıyordu | Yalnızca bekleyen fotoğraf varsa açılır |
| Fotoğraf çözme | Tam çözünürlük; yalnız JPEG/PNG | 448 px'e örnekleme; HEIC/WebP/AVIF ve Display P3 → sRGB |
| İş parçacıkları | Sabit 2 | Performans çekirdeği sayısı (2–4); arka planda spin kapalı |
| Sınırlı erişim | Seçim dışı fotoğrafın vektörü siliniyordu | Vektör korunur, yalnızca aranmaz |
| Arayüz | Geri dönünce arama sıfırlanıyordu | Sorgu ve sonuçlar korunur; ilerleme çubuğu, etiketler, tarih çipleri |

## Kurulum ve derleme

Gereksinimler: JDK 17 (Gradle 8.13, JDK 25 ile çalışmaz), Android SDK 36, Python 3.11+ (model hazırlığı için).

1. **Model paketini hazırla** (bir kez). Kaynak modeller `tools/README.md` adımlarıyla `tmp/a05` ve `tmp/a06`
   altına indirilir/dışa aktarılır. Ardından:

   ```powershell
   python tools/prepare_app_models.py
   ```

   Betik FP16 ağırlıklı görsel modeli üretir ve dört dosyayı `model-assets/models/` klasörüne koyar. Bu klasör
   Git'e eklenmez, Gradle onu APK'ya sıkıştırmadan paketler. SHA-256 değerleri `MultilingualClipProfile` ile
   eşleşmelidir.
2. **Derle ve test et:**

   ```powershell
   $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.18.8-hotspot"
   ./gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug
   ```

3. APK'yı Android 8.0+ (64-bit) cihaza yükleyin. İlk açılışta modeller bir kez doğrulanır, galeri izni
   verildiğinde fotoğraflar arka planda hazırlanır. Hazırlanan fotoğraflar hemen aranabilir.

Model paketi olmadan derlenen APK da çalışır, ancak arama için `tools/a11_install_model.py` ve
`tools/a13_install_text.py` ile modellerin cihaza yüklenmesi gerekir.

## Proje yapısı

- `core/`: Saf Kotlin, Android bağımlılığı yok, birim testli.
  - `Search.kt`: Vektör modeli ve top-k.
  - `Concepts.kt`: Türkçe metin ve kavram eşleme.
  - `DateQuery.kt`: Türkçe tarih ifadeleri.
  - `HybridSearch.kt`: Hibrit sıralama.
  - `RelevanceFilter.kt`: Güven eşiği.
- `app/data/`:
  - MediaStore tarama, Room (v2: çekim tarihi ve `photo_tags`).
  - ONNX Runtime kodlayıcıları.
  - `models/ModelManager`: APK'dan eşleme ve doğrulama.
  - `search/SearchEngine`: Arama motoru.
  - `indexing/`: WorkManager indeksleme.
- `app/ui/`: Jetpack Compose arayüzü.
- `tools/`: Model hazırlama, değerlendirme ve kalibrasyon betikleri.
  - `model_variants.py`: Nicemleme ve çözme deneyleri.
  - `concept_index.py`: Türkçe kavram vektörleri ve hibrit değerlendirme.
- `evaluation/`: Dondurulmuş A14 verisi ve ölçüm raporları.

## Sınırlamalar

- İlgililik etiketleri tek bir yapay zekâ değerlendiricisinden gelir, insan doğrulaması yoktur. Metrikler
  göreli karşılaştırma içindir.
- CLIP, fotoğraftaki yazıyı (OCR) ve kişileri tanımaz. "Annemle fotoğraf" gibi kişi sorguları desteklenmez.
- APK ~370 MB'tır. Mağaza dağıtımı için Play Asset Delivery (install-time asset pack) önerilir.

## Referanslar

[PicQuery](https://github.com/greyovo/PicQuery) yaklaşım referansıdır, kaynak kodu kopyalanmadı. Model
kaynakları ve lisansları `docs/MODEL_REFERENCES.json` ve `tools/licenses/` altındadır.
