# A09 — Tek fotoğrafın indekslenmesi

Durum: tamamlandı. Kullanıcı BitmapFactory + açık EXIF seçeneğini seçti. URI -> görsel decoder -> CLIP ön işleme -> görsel ONNX -> normalize Embedding -> metadata/vektör transaction zinciri uygulandı.

## Uygulama ve tutarlılık

`UriBitmapDecoder` yalnız content URI açar. Tam çözünürlük kullanır; sampling yapmaz. PNG/JPEG, tanınan sRGB; açılıştan önce en çok 32 MiB dosya, 12 milyon piksel ve 100:1 en-boy oranı kabul edilir. BitmapFactory ARGB8888 çıktısına EXIF yön/ayna bir kez uygulanır. Alfa beyazla birleştirme mevcut CLIP ön işlemecisindedir. Bu sınırlar bellek tahsisini sınırlar; her cihazda 12 MP çalışma garantisi veya bellek ölçümü değildir. API 34+ tanınan gainmap reddedilir; eski API'lerde bütün HDR türlerini saptama garantisi yoktur. Diğer renk/bit derinliği yolları ayrıca doğrulanmalıdır.

`ClipImageEncoder.open` IO üzerinde doğrulanan görsel oturumu açar. Aynı adaptör sorgularını Mutex ile sıralar; bitmap/native kaynakları kapatılır. Native çağrı anında kesilmez, iptal edilmiş sonuç döndürülmez. Sahibi oturumu kapatır; Application singleton'ı eklenmedi. Ortak model revision değişmedi: `b01d72b7de9160a38730f6a8102bbbcbc799bb5a153caf9df6e21eec302a310d`.

`ContentPhotoMetadataReader`, MediaStore uyumlu ad/değişiklik zamanı/boyut alanlarını okur. `SinglePhotoIndexer` metadata'yı kodlama öncesi/sonrası karşılaştırır; katalog satırını da transaction içinde önceki görüntüsüyle denetler. Değişiklikte yeniden deneme hatası üretir. Model hesabı transaction dışında; fotoğraf upsert'i, gerekiyorsa eski vektörleri geçersizleştirme ve yeni vektör yazma tek Room transaction içindedir. Hata durumunda kısmi metadata/vektör kaydı bırakılmaz. Aynı zaman ve boyutu koruyan içerik değişikliği veya son sağlayıcı kontrolünden sonraki dış değişiklik bu yöntemle atomik olarak engellenemez; MediaStore ile Room ortak transaction paylaşmaz.

## Gerçek cihaz kanıtı

- Redmi Note 7, API 29, `arm64-v8a` üzerinde 17 Android testi: 5 A09 ve 12 A08 regresyon testi başarılı.
- Kontrollü opak PNG, debug'a özel content provider üzerinden gerçek ONNX ile kodlandı. PyTorch referansına normalize cosine: 1. Metadata eşleşti; Room'dan dönen vektör bitleri aynı.
- JPEG EXIF 1–8 dönüşümleri aynı JPEG'in Android'de açılmış temel pikselleriyle tek tek karşılaştırıldı. Bu test Pillow JPEG decoder/model paritesi iddiası değildir.
- Tam şeffaf PNG/beyaz arka plan, bozuk dosya ve boyut sınırları geçti. Metadata/katalog değişimi ve encoder hatası kısmi kayıt bırakmadı. Vektör hatası metadata'yı rollback etti; başarılı içerik güncellemesi eski revision vektörlerini geçersizleştirdi.
- 9 çekirdek testi geçti. Debug/test APK ve lint başarılı: 0 hata, 15 uyarı. Mevcut şema sürüm 1 ve kimlik `a119765104aef865a7368184c9ba26f2` değişmedi.

İlk USB kurulumu telefon tarafından reddedildi; kullanıcı izin verdikten sonra kuruldu. Android 10 exec-in/dd aktarımında modelin son baytları eksik kaldı ve SHA-256 kontrolü bunu yakaladı. Runner adb push kullanacak ve aktarım sonrasında cihazda özeti doğrulayacak şekilde düzeltildi. Eksik test kopyası temizlendi. Doğru model uygulamanın kendi external-files dizininde; Git/APK içinde değildir.

## Kapsam ve tekrar üretim

Provider yalnız debug varyantında, exported=false ve uygulamanın test cache diziniyle sınırlıdır; release manifestine eklenmez. Testler kişisel galeri fotoğraflarını kullanmadı. Uçtan uca test in-memory Room'dadır; A08 regresyonu disk close/reopen kalıcılığını ayrıca doğrular. Tek opak PNG neural paritesi bütün JPEG/ICC/HDR/kısmi alfa girdilerinin, metin modelinin ARM uyumunun veya retrieval kalitesinin doğrulanması değildir.

[JSON kanıtı](A09_SINGLE_PHOTO.json), [araç ve VS Code komutları](../../tools/README.md). Bu adım API düzeyinde tek fotoğraf indeksler; galeri taraması/ekranı henüz bu akışı çağırmaz. A10 artımlı iş listesini ekler. Commit/push yapılmadı; Markdown'a tarih eklenmedi.
