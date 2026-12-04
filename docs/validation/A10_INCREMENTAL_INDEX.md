# A10 — Artımlı indeksleme iş listesi

Durum: tamamlandı. Kullanıcı her taramada katalog ve kayıtlı vektörlerden listeyi yeniden üretme seçeneğini seçti. Kalıcı kuyruk tablosu veya fotoğraf başına WorkManager işi eklenmedi.

## Plan ve yürütme

`IncrementalIndexPlanner.plan(currentPhotos, model)` çağıranın verdiği erişilebilir fotoğraf görüntüsünü kullanır. Katalog ve seçilen model vektörleri Room transaction içinde birlikte okunur. Yeni fotoğraf, değişmiş modifiedSeconds/sizeBytes veya güncel model vektörü eksikliği pending iş üretir. Ad değişikliği tek başına içerik değişikliği sayılmaz. URI sırası deterministiktir. Yinelenen URI, boş URI ve negatif zaman/boyut reddedilir. Planlama kayıt yazmaz, taramada görünmeyen fotoğrafları silmez; katalog uzlaştırması GalleryRepository'nin sorumluluğunda kalır.

`IncrementalPhotoIndexer.run(snapshot)` aynı örnekte Mutex ile sıraya alınır. Pending işten önce kaynak metadata ve güncel kayıt yeniden kontrol edilir; bu arada tamamlanan iş atlanır. A09 SinglePhotoIndexer gerçek yazma ve transaction denetimlerini yapar. Encoder/veritabanı sahibinden alınır; runner kapatmaz. Başarı sonucunda işlenen ve atlanan URI'lar döner. Hata veya CancellationException yutulmaz; bitmiş fotoğraf transaction'ları korunur. Yeni runner kalan işleri kayıtlardan hesaplar. Kalıcı başarısız iş sayacı veya ayrı resume tablosu yoktur.

A08'in bozuk vektörde okumayı durdurup kaydı koruma politikası geçerlidir. Seçilen modelin kayıtları doğrulanır; bozuk vektör tamamlanmış iş gibi atlanmaz veya otomatik silinmez. Model/revision değişince uyumlu vektörü olmayan fotoğraflar yeniden sıraya girer; aynı içerik için eski revision kayıtları ayrıdır.

## Kanıt

| Senaryo | Redmi API 29 ARM64 | Emülatör API 35 x86_64 |
|---|---|---|
| İlk çalıştırma | 2 encoder çağrısı | 2 encoder çağrısı |
| Değişmeyen tekrar | 0 encoder çağrısı | 0 encoder çağrısı |
| Tek içerik değişimi | 1 encoder çağrısı | 1 encoder çağrısı |
| A10 + A08 testleri | 8 + 12 geçti | 8 + 12 geçti |

Sekiz A10 testi karma plan/reason ve ad değişimi; yeniden çalıştırma/değişmiş içerik; yeni revision; hata sonrası kalan iş; iptal sonrası kalan iş; bozuk vektör; plan sonrasında başka işlemce tamamlanmış işin yeniden kontrolü; geçersiz/boş görüntü ve silmeme davranışını kapsar. Test encoder'ı sayaçlı/kontrollüdür; bu testler yeni neural kalite veya hız deneyi değildir. SinglePhotoIndexer ve Room yazmaları gerçektir. Kişisel galeri kullanılmadı; test veritabanları bellek içindedir. A08 regresyonları disk round-trip'i ayrıca kapsar.

9 çekirdek testi, debug/test APK ve lint geçti: 0 hata, 15 uyarı. Şema sürüm 1 ve `a119765104aef865a7368184c9ba26f2` kimliği değişmedi. Yeni bağımlılık veya model ağırlığı eklenmedi. [JSON kanıtı](A10_INCREMENTAL_INDEX.json), [tekrar üretim](../../tools/README.md).

## Sınırlar ve sonraki adım

Zaman/boyut korunarak yapılan değişiklikler saptanamaz; fotoğraf atlandıktan sonra kaynak değişebilir ve sonraki taramada ele alınır. Planner mevcut sözleşme gereği seçilen modelin bütün vektörlerini belleğe alır; büyük galeri ölçümü yapılmadı. Aynı runner Mutex'i farklı örnekler/processler arasında küresel kilit değildir; yeniden kontrol ile kodlama arasında başka yazar çalışırsa gereksiz tekrar hesap olabilir. A09 transaction kontrolleri kayıt tutarlılığını korur. Benzersiz arka plan işini A11 yönetecek. Ekran veya otomatik tarama bağlantısı eklenmedi. Commit/push yapılmadı.
