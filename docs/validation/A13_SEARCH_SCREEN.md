# A13 Redmi arama ekranı

Redmi Note 7, API 29 ARM64 üzerinde A13ScreenDeviceTest başarılı. Normal MainActivity açıldı. Kontrollü PNG MediaStore'a eklendi, gerçek görsel modeliyle indekslendi ve gerçek metin modeliyle Türkçe sorgu gönderildi. Yazmak sorguyu başlatmadı. Ara düğmesiyle sonuç görüldü. Sonuçtan önizleme açılıp kapandı. Metin sözlüğü kontrollü olarak geçici taşındığında eksik model mesajı görüldü. Sözlük geri yüklendi. Kontrollü vektör kaldırıldıktan sonra boş sonuç mesajı doğrulandı. Test fotoğrafı ve ona ait katalog kaydı temizlendi.

Ekran görünür sonuç gecikmesi tek örnekte yaklaşık 1,8 saniye. Bu süre metin oturumunun açılmasını, MediaStore taramasını ve UI erişilebilirlik kontrolünü içerir. 90 sıcak çekirdek sorgusu süreleri farklı kapsamda A15'te kayıtlıdır. Klavye arama tuşu aynı gönderim işlevine bağlıdır, cihaz otomasyonu Ara düğmesini kullanmıştır.

Room, artımlı indeksleme ve erişilebilir arama için 22 regresyon testi ayrıca geçti. 2 uygulama JVM testi ve 9 çekirdek testi başarılı. Lint 0 hata, 16 uyarı. Kanıt dosyası evaluation/a15/redmi/screen.json ve tekrar üretim aracı tools/a15_android_check.py dosyasıdır.
