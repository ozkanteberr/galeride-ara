# A11 — Arka planda galeri indeksleme

Galeri ekranındaki **Fotoğrafları indeksle** düğmesi tek seferlik bir WorkManager işi başlatır. Aynı isimli iş beklerken veya çalışırken gelen istek için KEEP politikası geçerlidir. Ekrandaki iptal düğmesi bu işi adıyla iptal eder. Sonraki başlatmada Worker erişilebilir galeriyi yeniden tarar ve A10 kayıtlarından kalan işleri hesaplar. Worker her çalışmada kendi görsel oturumunu kapatır. Fotoğraf başına tamamlanan yazma işlemleri Room'da kalır.

## Debug cihazında kullanım

Debug APK kurulduktan sonra Python 3.11 veya üstüyle proje kökünde aşağıdaki komutu çalıştırın. ADB PATH üzerinde değilse araca `--adb` ile tam yolunu verin.

```powershell
python tools/a11_install_model.py tmp/a05/clip_vit_b32_visual_fp32.onnx --serial SERIAL
```

Araç dosya özetini bilgisayarda ve cihazda denetler, ardından modeli uygulamanın özel alanında `files/models/visual.onnx` konumuna taşır. Galeri iznini verip **Fotoğrafları indeksle** düğmesini kullanın. İş başarısız olursa ekran hata mesajını gösterir.

## Doğrulama

API 35 x86_64 emülatörde 2 WorkManager testi ve 8 A10 regresyon testi geçti. İlk WorkManager testi gecikmeli isteğin kimliğinin ikinci istekte korunduğunu, iptal durumunu ve yeni isteğin kabul edildiğini denetler. İkinci test MediaStore'a kontrollü PNG ekler, gerçek ONNX modeliyle Worker üzerinden vektörün Room'a yazıldığını ve ikinci çalışmada sıfır yeni vektör hesaplandığını doğrular. A10 testi ise ikinci fotoğraf işlenirken iptal uygular ve önceki kaydın korunup yalnız kalan fotoğrafın yeniden işlendiğini denetler. İşletim sistemi tarafından süreç sonlandırılması bu testlerde sınanmadı.

Test ve debug APK'ları kurulu, görsel model hazırlanmış ve galeri izni verilmiş test emülatöründe çalıştırın. Gerçek Worker testi emülatörün erişilebilir galerisini tarar.

```powershell
adb -s SERIAL shell am instrument -w -e a11Fixture true -e class com.galeriara.data.indexing.GalleryIndexWorkTest,com.galeriara.data.indexing.IncrementalIndexInstrumentedTest com.galeriara.test/androidx.test.runner.AndroidJUnitRunner
```
