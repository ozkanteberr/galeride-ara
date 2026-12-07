"""Build the GaleriAra academic PDF from frozen experiment artifacts."""
import argparse
import hashlib
import json
import re
from pathlib import Path
from html import escape

from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.enums import TA_CENTER, TA_JUSTIFY, TA_LEFT
from reportlab.platypus import SimpleDocTemplate, Paragraph, Spacer, PageBreak, Table, TableStyle
from reportlab.graphics.shapes import Drawing, Rect, Ellipse, Line, String

parser = argparse.ArgumentParser()
parser.add_argument('--repo', type=Path, required=True)
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
repo = args.repo
for filename, digest in json.loads((repo / 'evaluation/a14/frozen.json').read_text('utf8')).items():
    assert hashlib.sha256((repo / 'evaluation/a14' / filename).read_bytes()).hexdigest() == digest

for name, file in [('TNR', 'times.ttf'), ('TNR-Bold', 'timesbd.ttf'), ('TNR-Italic', 'timesi.ttf')]:
    pdfmetrics.registerFont(TTFont(name, 'C:/Windows/Fonts/' + file))
pdfmetrics.registerFontFamily('TNR', normal='TNR', bold='TNR-Bold', italic='TNR-Italic', boldItalic='TNR-Bold')
W = A4[0] - 128
body = ParagraphStyle('Body', fontName='TNR', fontSize=12, leading=12, alignment=TA_JUSTIFY, spaceAfter=7)
heading = ParagraphStyle('Heading', parent=body, fontName='TNR-Bold', alignment=TA_LEFT, spaceBefore=9, spaceAfter=8, keepWithNext=True)
center = ParagraphStyle('Center', parent=body, alignment=TA_CENTER)
caption = ParagraphStyle('Caption', parent=body, fontName='TNR-Italic', alignment=TA_LEFT, spaceBefore=5, spaceAfter=9)
cell = ParagraphStyle('Cell', parent=body, alignment=TA_LEFT, spaceAfter=0)
refs = ParagraphStyle('References', parent=body, alignment=TA_LEFT, spaceAfter=8)
story = []

def p(text, style=body):
    story.append(Paragraph(escape(text).replace('\n', '<br/>'), style))

def h(text):
    p(text, heading)

def table(rows, widths):
    data = []
    for index, row in enumerate(rows):
        cells = []
        for value in row:
            numeric = re.fullmatch(r'\d+(?:[,.]\d+)?', str(value)) is not None
            style = ParagraphStyle('TableText', parent=cell, fontName='TNR-Bold' if index == 0 else 'TNR', alignment=2 if numeric and index else TA_LEFT)
            cells.append(Paragraph(escape(str(value)).replace('\n', '<br/>'), style))
        data.append(cells)
    t = Table(data, colWidths=widths, repeatRows=1, hAlign='LEFT')
    t.setStyle(TableStyle([
        ('BACKGROUND', (0, 0), (-1, 0), colors.HexColor('#eeeeee')),
        ('GRID', (0, 0), (-1, -1), .5, colors.HexColor('#aaaaaa')),
        ('VALIGN', (0, 0), (-1, -1), 'TOP'),
        ('LEFTPADDING', (0, 0), (-1, -1), 6), ('RIGHTPADDING', (0, 0), (-1, -1), 6),
        ('TOPPADDING', (0, 0), (-1, -1), 5), ('BOTTOMPADDING', (0, 0), (-1, -1), 5),
    ]))
    story.extend([t, Spacer(1, 8)])

def new_page():
    story.append(PageBreak())

def draw_text(d, x, y, lines, bold=False):
    for i, line in enumerate(lines):
        d.add(String(x, y - i * 13, line, textAnchor='middle', fontName='TNR-Bold' if bold else 'TNR', fontSize=12))

def path(d, points, arrow=True, dashed=False):
    for a, b in zip(points, points[1:]):
        d.add(Line(*a, *b, strokeWidth=.8, strokeDashArray=[3, 2] if dashed else None))
    if arrow:
        import math
        a, b = points[-2:]
        angle = math.atan2(b[1] - a[1], b[0] - a[0])
        for offset in (-.45, .45):
            d.add(Line(b[0], b[1], b[0] - 7 * math.cos(angle + offset), b[1] - 7 * math.sin(angle + offset), strokeWidth=.8))

def actor(d, x, y, label):
    d.add(Ellipse(x, y + 24, 7, 7, fillColor=None, strokeWidth=.8))
    for a, b in [((x, y + 17), (x, y - 5)), ((x - 12, y + 8), (x + 12, y + 8)), ((x, y - 5), (x - 10, y - 20)), ((x, y - 5), (x + 10, y - 20))]:
        path(d, [a, b], arrow=False)
    draw_text(d, x, y - 35, label)

def use_cases():
    d = Drawing(460, 410)
    d.add(Rect(101, 7, 274, 374, fillColor=None, strokeWidth=.8))
    draw_text(d, 238, 395, ['GaleriAra ve doğrulama araçları'], True)
    actor(d, 40, 254, ['Kullanıcı'])
    actor(d, 430, 77, ['Geliştirici', 've test', 'yürütücüsü'])
    labels = ['Galeri iznini yönet', 'İndeksi başlat / güncelle', 'İndekslemeyi iptal et', 'Türkçe sorgu gönder', 'Sonuçları incele', 'Fotoğrafı önizle', 'Veri ve model bütünlüğünü doğrula', 'Kalite ve süre deneyini yürüt']
    for index, label in enumerate(labels):
        y = 345 - index * 45
        d.add(Ellipse(238, y, 125, 17, fillColor=colors.white, strokeWidth=.8))
        draw_text(d, 238, y - 4, [label])
        path(d, [(53, 262), (113, y)] if index < 6 else [(417, 85), (363, y)], arrow=False)
    return d

def component_diagram():
    d = Drawing(460, 370)
    def box(x, y, w, height, title, lines):
        d.add(Rect(x, y, w, height, fillColor=colors.white, strokeWidth=.8))
        d.add(Rect(x + w - 15, y + height - 18, 10, 13, fillColor=colors.white, strokeWidth=.7))
        d.add(Rect(x + w - 19, y + height - 12, 7, 3, fillColor=colors.white, strokeWidth=.7))
        d.add(Rect(x + w - 19, y + height - 17, 7, 3, fillColor=colors.white, strokeWidth=.7))
        draw_text(d, x + w / 2, y + height - 24, [title], True)
        draw_text(d, x + w / 2, y + height - 39, lines)
    box(155, 300, 150, 60, 'Kullanıcı arayüzü', ['Compose', 'ViewModel / StateFlow'])
    box(0, 205, 145, 65, 'İndeksleme', ['WorkManager', 'Kotlin yürütücüler'])
    box(157, 205, 145, 65, 'Arama çekirdeği', ['core / SearchPhotos', 'Kosinüs ve top-k'])
    box(310, 205, 140, 65, 'Galeri erişimi', ['GalleryRepository', 'MediaStoreGallery'])
    box(0, 95, 210, 80, 'Model kodlayıcıları', ['ClipImageEncoder', 'ClipQueryEncoder', 'ONNX Runtime CPU'])
    box(250, 95, 200, 80, 'Vektör deposu', ['AccessibleSearchVectors', 'RoomVectorRepository', 'Float32 dönüştürme'])
    box(0, 0, 210, 55, 'Android MediaStore', ['ContentResolver / URI'])
    box(250, 0, 200, 55, 'SQLite / Room', ['photos ve embeddings'])
    for dest in [72, 230, 380]:
        path(d, [(230, 300), (dest, 270)])
    path(d, [(72, 205), (72, 175)])
    path(d, [(120, 205), (120, 190), (350, 190), (350, 175)])
    path(d, [(230, 205), (230, 184), (180, 184), (180, 175)])
    path(d, [(280, 205), (280, 175)])
    path(d, [(105, 95), (105, 55)])
    path(d, [(350, 95), (350, 55)])
    path(d, [(450, 237), (458, 237), (458, 72), (105, 72), (105, 55)])
    return d

def percent(value):
    return f'{value * 100:.2f}'.replace('.', ',')

results = {name: json.loads((repo / f'evaluation/a15/{name}.json').read_text('utf8')) for name in ['B0', 'B1', 'B2']}
remaining = json.loads((repo / 'evaluation/a15/redmi/remaining_summary.json').read_text('utf8'))
assert remaining['ui_visible_ms']['n'] == 90

# Cover.
story.append(Spacer(1, 60))
for line in ['KARADENİZ TEKNİK ÜNİVERSİTESİ', 'MÜHENDİSLİK FAKÜLTESİ', 'BİLGİSAYAR MÜHENDİSLİĞİ BÖLÜMÜ']:
    p(line, ParagraphStyle('CoverHeading', parent=center, fontName='TNR-Bold', spaceAfter=20))
story.append(Spacer(1, 56))
for line in ['TÜRKÇE İSTEM KULLANARAK GALERİDE', 'FOTOĞRAF ARAMA', 'GaleriAra']:
    p(line, ParagraphStyle('CoverTitle', parent=center, fontName='TNR-Bold', spaceAfter=14))
story.append(Spacer(1, 45))
p('MOBİL PROGRAMLAMA DERSİ DÖNEM PROJESİ', center)
p('ÖN RAPORU', center)
story.append(Spacer(1, 45))
for line in ['Özkan TEBER', '449823', '449823@ogr.ktu.edu.tr']:
    p(line, center)
story.append(Spacer(1, 35))
p('Ders Sorumlusu', center)
p('Prof. Dr. Bekir DİZDAROĞLU', center)
story.append(Spacer(1, 30))
p('Trabzon, Aralık 2026', center)
new_page()

# Contents, with links to verified planned pages.
h('İçindekiler')
toc = [
    ('1. Kullanılması planlanan algoritmalar ve yazılım mimarileri', 3),
    ('1.1. Önerilen yöntemin geliştirilmesi / yeniden kullanımı', 3),
    ('1.1.1. Literatür ve aday yöntemlerin belirlenmesi', 3),
    ('1.1.2. Veri setleri ve seçim gerekçeleri', 4),
    ('1.1.3. Test, geçerleme ve performans ölçümleri', 5),
    ('1.2. Yazılım çözümü', 7),
    ('1.2.1. Kullanım senaryosu çizeneği', 7),
    ('1.2.2. Yazılım bileşen çizeneği', 8),
    ('2. Özgünlük', 9),
    ('2.1. Geliştirilen yöntemlerin özgünlüğe katkısı', 9),
    ('3. Proje takvimi', 10),
    ('3.1. Kilometre taşları ve hedef tarihler', 10),
    ('4. Referanslar', 11),
]
toc_rows = [[Paragraph(f'<link href="#page{page}">{escape(title)}</link>', body), Paragraph(str(page), ParagraphStyle('TocNumber', parent=body, alignment=2))] for title, page in toc]
t = Table(toc_rows, colWidths=[W - 55, 55]); t.setStyle(TableStyle([('VALIGN', (0, 0), (-1, -1), 'TOP'), ('BOTTOMPADDING', (0, 0), (-1, -1), 9)])); story.append(t)
story.append(Spacer(1, 30))

new_page()

# Body page 1.
h('1. Kullanılması planlanan algoritmalar ve yazılım mimarileri')
h('1.1. Önerilen yöntemin geliştirilmesi / yeniden kullanımı')
h('1.1.1. Literatür ve aday yöntemlerin belirlenmesi')
p('Telefon galerilerinde fotoğrafları tarih, klasör veya dosya adıyla bulmak, kullanıcının hatırladığı içeriği doğrudan ifade etmesine izin vermez. GaleriAra, “sarı çiçek” veya “nehir üzerinde köprü” gibi Türkçe istemleri fotoğraflarla eşleştiren yerel bir Android prototipidir. Fotoğrafların vektörleri önceden üretilir; arama, sorgu vektörü ile kayıtlı vektörlerin benzerliğine dayanır [12].')
p('CLIP, görsel ve metin temsilini ortak bir uzayda hizalama yaklaşımı sağlar [1]. Çok dilli bilgi damıtımı, farklı dillerdeki metinlerin uyumlu bir temsil uzayına taşınmasına dayanır [2]. Bu projede yeniden kullanılan hazır çok dilli metin kodlayıcısı, eşleşen CLIP ViT-B/32 görsel kodlayıcısıyla birlikte seçilmiştir [3, 4].')
table([
    ['Aday', 'Yarar', 'Seçim gerekçesi / sınırlama'],
    ['Etiket ve sözcük eşleşmesi', 'Basit ve açıklanabilir bir başlangıç sağlar.', 'Önceden açıklama veya etiket ister. B0 karşılaştırması olarak kullanıldı.'],
    ['Türkçe sorguyu çevirip kodlama', 'İngilizce metin kodlayıcılarını kullanabilir.', 'Ek model veya servis, yükleme maliyeti ve anlam kaybı olasılığı getirir.'],
    ['Doğrudan çok dilli CLIP', 'Türkçe metni eşleşen görsel uzaya kodlar.', 'Seçilen yöntemdir. Mobil bellek ve kalite maliyeti cihazda ölçüldü.'],
], [105, 151, W - 256])
p('PicQuery, doğal dille yerel görsel aramaya yönelik uygulama referansı olarak incelendi [5]. GaleriAra’nın yöntemi Kotlin, Room, WorkManager ve seçilen çok dilli model çiftinin birlikte doğrulanmasıyla somutlaştırıldı. Hazır ağlar yeniden kullanıldı; bu çalışma kapsamında model eğitimi yapılmadı [12].')
p('Görsel dal FP32 ONNX, metin gövdesi U8U8 INT8 biçimindedir. Metin tarafında cased WordPiece, en çok 128 token, maskeli ortalama ve 768 boyuttan 512 boyuta Dense projeksiyonu kullanılır. Her iki dalda L2 normalizasyonu uygulanır. Kaynak sürümleri ve SHA-256 özetleri sabitlenmiştir [12].')
new_page()

# Body page 2.
h('1.1.2. Veri setleri ve seçim gerekçeleri')
p('Ana değerlendirme kaynağı XM3600 seçildi. Kaynak 3.600 görseli 36 dilde, Türkçe dahil, insan açıklamalarıyla sunar. Açıklamalar CC BY 4.0 kapsamındadır; görsellerin kaynak ve atıf bilgileri ayrıca yayımlanır [6]. Bu özellikler, Türkçe istemlerle yeniden hazırlanabilir bir deney kurulmasını destekledi.')
table([
    ['Veri kaynağı', 'Projede kullanım / karar'],
    ['XM3600', 'Sabit 200 görsellik ana galeri. Kaynak bağlantıları, lisanslar, boyutlar ve SHA-256 özetleri saklandı.'],
    ['Kontrollü yerel görseller', 'PNG örüntüsü, EXIF yönleri, bozuk kayıt, ekleme/silme ve izin senaryolarında kullanıldı.'],
    ['Flickr30k', 'Görsel açıklama araştırmaları için adaydır [7]. Türkçe sorgu ve etiket hazırlama yükü nedeniyle ikinci ana veri kaynağına alınmadı.'],
], [125, W - 125])
p('XM3600 kimlikleri sıralandı ve Random(42) ile 200 farklı kimlik seçildi. İndirilen görsellerde bayt düzeyinde kopya bulunmadı. Seçim ve dosya özetleri donduruldu; model sonuçlarına bakılarak galeri değiştirilmedi. Sistematik yakın kopya gruplaması yapılmadı [12].')
table([
    ['Sorgu türü', 'Geliştirme', 'Test', 'Toplam'],
    ['Nesne', '2', '6', '8'], ['Sahne', '2', '6', '8'], ['Renk', '2', '6', '8'],
    ['Eylem', '2', '6', '8'], ['İlişki', '2', '6', '8'],
    ['Negatif kontrol', '-', '-', '5'],
], [W - 210, 70, 70, 70])
p('Toplam 45 sorgunun her biri 200 fotoğrafla eşleştirilerek 9.000 ilgililik derecesi üretildi. Derece 2 açık eşleşmeyi, 1 kısmi veya belirsiz eşleşmeyi, 0 ilgisizliği gösterir. Beş negatif sorguda inceleme sonucu derece 1 veya 2 atanmadı [12].')
p('Etiketleri Codex, tek yapay zekâ görsel değerlendiricisi olarak küçük görsel sayfalarından hazırladı. İnsan hakem değerlendirmesi yapılmadı. Model sıralamaları gösterilmeden beş belirgin sorgunun 1.000 çifti yeniden incelendi. Bu tekrar rastgele örneklem veya bağımsız değerlendiriciler arası uyum olarak yorumlanamaz. Deney, AI etiketli bir keşif çalışmasıdır [12].')
new_page()

# Body page 3.
h('1.1.3. Test, geçerleme ve performans ölçümleri')
p('Deneyler aynı 200 görsel, aynı sorgu ayrımı ve dondurulmuş ilgililik kayıtlarıyla yürütüldü. B0, Türkçe açıklamalar üzerinde NFC ve Türkçe küçük harf dönüşümünden sonra token kümelerinin Jaccard benzerliğidir. B1, PyTorch FP32 model referansıdır. B2, Android/ONNX uygulamasıdır; metin gövdesinde seçilen INT8 nicemleme kullanılır [12].')
p('B0 hazır açıklama metadatasından yararlanır. Bu metadata gereksinimi kişisel galerilerde kendiliğinden karşılanmayabilir. B1 ve B2, sorgu ve fotoğraf vektörleriyle çalışır. Aynı skordaki sonuçlar kalıcı görsel kimliği sırasıyla çözülür. On geliştirme sorgusu kalite ortalamasına katılmaz; son kalite tablosu 30 test sorgusunun makro ortalamasıdır [12].')
p('Binary ölçütlerde yalnız derece 2 ilgili sayılır. Recall@K bulunan ilgili fotoğrafların tüm ilgili fotoğraflara oranıdır. Precision@5 paydası her sorguda 5 olarak kalır. Hit@K, ilk K sonuçta en az bir ilgili fotoğraf bulunmasını gösterir. nDCG@10 için kazanç 2^derece - 1, indirim log2(sıra + 1) ve ideal sıralama bütün galeri dereceleridir [12].')
metric_rows = [['Yöntem', 'R@5 (%)', 'R@10 (%)', 'P@5 (%)', 'H@5 (%)', 'H@10 (%)', 'nDCG@10']]
for name in ['B0', 'B1', 'B2']:
    m = results[name]['aggregate']['test']
    metric_rows.append([name] + [percent(m[key]) for key in ['recall@5', 'recall@10', 'precision@5', 'hit@5', 'hit@10']] + [f"{m['ndcg@10']:.4f}".replace('.', ',')])
table(metric_rows, [55] + [(W - 55) / 6] * 6)
p('Tablo 1. Test sorgularında arama kalitesi; R, P ve H sırasıyla Recall, Precision ve Hit ölçütlerini gösterir. Kaynak, GaleriAra A15 deney kayıtlarıdır [12].', caption)
p('Android sürümü Recall@10 değerinde sözcük karşılaştırmasından yüksek, Recall@5 ve Hit@5 değerlerinde daha düşük sonuç verdi. nDCG@10 değerleri B1 ve B2 için birbirine yakındır. Bu tablo genel üstünlük veya istatistiksel anlamlılık kanıtı olarak sunulamaz. Küçük örneklem ve AI etiketleri sonuçların yorumunu sınırlar [12].')
p('Negatif kontroller pozitif ortalamaya katılmadı. Sistem için semantik reddetme eşiği seçilmediğinden negatif sorgular da benzerliğe göre sıralanır. Boş sonuç ekranı, erişilebilir ve güncel indeks adayı kalmadığında gösterilir. Bu davranış, bir fotoğrafın sorguyla kesin olarak ilgisiz olduğunun saptanması anlamına gelmez [12].')
p('Model uyumu ayrıca doğrulandı. A06’da 24 tokenizer örneği iki padding profiliyle sınandı; 48 karşılaştırmada seçilen INT8 akışının FP32 referansa en düşük kosinüs uyumu 0,993826 oldu. Bu değer kodlayıcı uyumunu ölçer; arama doğruluk yüzdesi değildir [12].')
p('İşlevsel geçerlemede 9 çekirdek ve 2 uygulama JVM testi başarılıdır. Redmi’de 22 Room, artımlı indeksleme ve erişim regresyonu; bozuk vektör, model sürümü ayrımı, hata/iptal sonrası devam ve silinen fotoğrafın sonuçtan çıkarılması gibi davranışları sınamıştır [12].')
new_page()

# Body page 4.
h('1.1.3. Test, geçerleme ve performans ölçümleri (devam)')
p('Fiziksel cihaz Redmi Note 7, Android 10 / API 29 ve ARM64’tür. ONNX Runtime Android 1.23.2 CPU yürütücüsü, iki intra-op ve bir inter-op iş parçacığıyla çalıştırıldı. İlk indeksleme ve 90 sıcak çekirdek sorgusu, kişisel galeriyle karışmayan test URI’leri ve ayrı disk Room veritabanıyla ölçüldü [12].')
ui = remaining['ui_visible_ms']
table([
    ['Ölçüm', 'Kapsam', 'Sonuç'],
    ['İlk indeksleme', '200 fotoğraf', '163,32 saniye'],
    ['Sıcak arama çekirdeği', '30 sorgu x 3 tekrar', 'p50 124,56 ms; p95 174,74 ms'],
    ['Ekranda ilk sonuç', '30 sorgu x 3 tekrar', f"p50 {ui['p50']/1000:.3f} s; p95 {ui['p95']/1000:.3f} s".replace('.', ',')],
    ['Gözlenen en yüksek PSS', '500 ms örnekleme', '626,8 MiB'],
], [128, 139, W - 267])
p('Tablo 2. Cihaz maliyeti. Çekirdek ölçümünde tek metin oturumu yeniden kullanılır. Ekran ölçümü model açılışını, gerçek MediaStore taramasını ve UI gözlemini içerir [12].', caption)
p('Görünür sonuç süresi, ilk sonuç öğesinin erişilebilirlik ağacında görünmesiyle sonlandırıldı; gözlem aralığı 25 ms’dir. Küçük resmin tamamen çözümlenmesi bu gözlemin kapsamı dışındadır. Ekran geçişinde beş ısınma sorgusu sonrasında 90 test örneği sabit tohumla karıştırıldı. Uygulama metin oturumunu her gönderimde açıp kapattığı için bu süre çekirdek süresinden ayrıdır [12].')
phase_rows = [['Aşama', 'Ortalama ms', 'p50 ms', 'p95 ms']]
for key, label in [('decode_exif_ms', 'Açma ve EXIF'), ('preprocessing_ms', 'Ön işleme ve Bitmap serbest bırakma'), ('inference_ms', 'ONNX çıkarımı'), ('normalization_ms', 'L2 normalizasyonu'), ('room_transaction_ms', 'Room metadata ve vektör yazma')]:
    v = remaining['phase_ms'][key]
    phase_rows.append([label] + [f'{v[k]:.3f}'.replace('.', ',') for k in ['mean', 'p50', 'p95']])
table(phase_rows, [W - 225, 75, 75, 75])
p('Tablo 3. Aynı 200 görselde ayrı aşama süreleri. Depolama, metadata ve vektörün tek transaction içinde yazılmasını kapsar. Aşama ve ekran ölçümleri ayrı geçişlerde yürütüldü [12].', caption)
p('Üç ayrı süreçte metin modeli açılışı 0,97-1,09 saniye, görsel model açılışı 1,74-1,84 saniye aralığındadır. PSS gözlemi test yükünü ve birlikte açık görsel/metin oturumlarını içerir. Cihaz şarjdaydı. Enerji tüketimi yüzdesi hesaplanmadı. Süre yüzdelikleri sıralı örneklerde ceil(p x n) konumuyla elde edildi [12].')
p('Görsel ONNX dosyası 351,6 MB, metin ONNX gövdesi 135,4 MB büyüklüğündedir; Dense projeksiyonu ve sözlük ek dosyalardır. Deneyde ölçülen ana SQLite indeks dosyası 904 KiB’dir. WAL/SHM ek yükü çalışma durumuna bağlıdır [12].')
new_page()

# Body page 5.
h('1.2. Yazılım çözümü')
h('1.2.1. Kullanım senaryosu çizeneği')
p('Kullanıcı, Android’in verdiği erişim kapsamında indeks oluşturur ve Türkçe sorgu gönderir. İndeksleme arka planda sürerken iptal edilebilir. Sonuç seçimi fotoğraf önizlemesini açar. Test yürütücüsü ise kontrollü girdilerle veri/model bütünlüğünü ve kalite/süre deneylerini çalıştırır [12].')
story.append(use_cases())
p('Şekil 1. GaleriAra’nın kullanım ve doğrulama senaryoları. Çizim bu çalışmada mevcut uygulama ve test araçları esas alınarak oluşturuldu [12].', caption)
p('Galeri erişimi reddedildiğinde liste temizlenir. Uygulama ayarlardan dönüşte erişim kapsamını yeniden değerlendirir. Her aramada erişilebilir galeri yeniden listelenir; yalnız bu kapsamdaki, model sürümü ve içerik metadatası güncel fotoğraflar sıralamaya girer [8, 12].')
p('A13 fiziksel ekran testinde yazmanın tek başına aramayı başlatmadığı, Ara düğmesiyle gerçek model sonucunun geldiği, önizlemenin açılıp kapandığı, eksik model ve boş indeks mesajlarının gösterildiği doğrulandı. Klavyenin arama tuşu aynı gönderim işlevine bağlıdır; cihaz otomasyonu Ara düğmesini kullanmıştır [12].')
new_page()

# Body page 6.
h('1.2.2. Yazılım bileşen çizeneği')
p('Uygulama, Android arayüz ve veri erişimini içeren app modülü ile platformdan bağımsız core modülünden oluşur. Compose ve ViewModel ekran durumunu yönetir. MediaStore dosya yolu yerine URI üzerinden erişim sağlar [8]. Room, SQLite üzerinde fotoğraf metadatasını ve vektörleri kalıcı tutar [9]. ONNX Runtime, yerel model çalıştırma katmanıdır [11, 12].')
story.append(component_diagram())
p('Şekil 2. Kullanılan teknolojiler ve başlıca bileşen bağımlılıkları. Oklar çağıran bileşenden bağımlı olunan bileşene yönelir. UML bileşen simgeleriyle gösterilen kutular uygulama, model, veri ve Android hizmetlerini ayırır [12].', caption)
p('İndeksleme yolu WorkManager’dan artımlı yürütücüye, görsel kodlayıcıya ve Room deposuna uzanır. Arama yolu SearchPhotos üzerinden metin kodlayıcısını ve erişilebilir vektör deposunu kullanır. Model kimliği, ön işleme revision’ı ve 512 boyut bilgisi ortak sözleşmeyle denetlenir [12].')
p('WorkManager işi benzersiz adla KEEP politikası kullanır; iş sürerken yinelenen istek mevcut işi korur [10]. Bekleyen fotoğraflar her taramada katalog ve vektörlerden yeniden hesaplanır. İptal veya hata öncesinde tamamlanan fotoğraf transaction’ları saklanır. Sonraki çalıştırma kalan fotoğrafları belirler [12].')
p('Her görsel veya metin adaptörü kendi ONNX oturumunun sahibidir. Dosya yükleme ve çıkarım ana iş parçacığı dışında yürütülür. Ekranın mevcut sorgu yolu adaptörü gönderim başına açıp kapatır; model kurulumu geliştirme aracıyla cihazın özel dosya alanına yapılır [12].')
new_page()

# Body page 7.
h('2. Özgünlük')
h('2.1. Geliştirilen yöntemlerin özgünlüğe katkısı')
p('Çalışmanın katkısı, hazır görsel-metin modellerinin Türkçe istem, kalıcı mobil indeks ve erişim yönetimiyle birleştirilmesi ve bu davranışların ölçülmesidir. Model mimarisine yeni bir öğrenme yöntemi eklenmedi. Özgünlük, ödevde tanımlanan ön analiz ve arama sırasında fotoğrafları yeniden analiz etmeme koşulları üzerinden değerlendirildi [1-5, 12].')
p('Ön indeksleme aşamasında görsel bir kez açılır, EXIF yönü düzeltilir, RGB ön işleme ve CLIP projeksiyonuyla 512 boyutlu temsil üretilir. Normalize Float32 vektör 2.048 bayt ham veri oluşturur. Room kaydı fotoğraf URI’si, model kimliği ve revision ile ilişkilendirilir. Katalog ve vektör yazımı tek transaction içinde tamamlanır [12].')
p('Artımlı planda yeni fotoğraf, boyut/zaman değişimi veya güncel model vektörünün eksikliği kodlama işi üretir. Ad değişikliği tek başına yeniden analiz sebebi sayılmaz. Fotoğraf kodlanmadan önce ve sonra metadata karşılaştırılır; işlem sırasında değişen kaynak için kayıt tamamlanmaz. Bozuk seçili model vektöründe okuma veri bütünlüğü hatasıyla durur ve kayıt korunur [12].')
table([
    ['Ödev ölçütü', 'Çalışan davranış', 'Ölçülen kanıt'],
    ['Fotoğrafları önceden analiz etme', 'Kalıcı 512 boyutlu görsel indeks', '200 fotoğrafın ilk indeksi oluşturuldu.'],
    ['Değişmeyeni yeniden kodlamama', 'Üç artımlı yenileme', 'Her yenilemede 0 kodlama.'],
    ['Aramada görsel analizini tekrarlamama', 'Metin çıkarımı ve kayıtlı vektör sıralaması', '45 sorgu ve 90 çekirdek örneğinde 0 ek görsel encoder çağrısı.'],
    ['Tek değişikliği işleme', 'Değişmiş kaynak için artımlı iş', 'Yalnız 1 fotoğraf yeniden kodlandı.'],
], [131, 166, W - 297])
p('Tablo 4. Özgünlük koşullarının uygulama ve deneyle ilişkilendirilmesi [12].', caption)
p('Arama sırasında ML Kit veya çeviri servisi çağrısı kullanılmaz. Sorgu anında yerel metin çıkarımı yapılır; galeri yeniden listelenirken görüntü pikselleri kodlanmaz. Model dosyaları cihazda hazır olduğunda çıkarım ve sıralama yereldir. İlk model edinimi, bu çalışma zamanı davranışından ayrı bir kurulum adımıdır [12].')
p('Benzerlik, L2 normalize vektörlerin iç çarpımıyla hesaplanır. Kesin top-k için öncelik kuyruğu kullanılır. N fotoğraf ve D boyut için zaman maliyeti O(ND + N log K), yüklü vektör belleği O(ND)’dir. D burada 512’dir. Bu prototipin büyük galeri sınırları ayrıca ölçülmelidir [12].')
new_page()

# Body page 8.
h('3. Proje takvimi')
h('3.1. Kilometre taşları ve hedef tarihler')
p('Aşağıdaki aralıklar başlangıç planındaki hedefleri gösterir. Durum sütunu rapor hazırlanırken gözlenen tamamlanmayı belirtir; hedef aralıkları gerçekleşmiş çalışma tarihleri olarak yorumlanmamalıdır. 27 Aralık 2026, kullanıcı tarafından belirlenen planlama hedefidir. Resmî ders teslim tarihi olarak doğrulanmamıştır [12].')
table([
    ['Hedef aralık', 'Kilometre taşı', 'Durum'],
    ['23-26 Kasım 2026', 'Türkçe model yaklaşımı ve deney protokolü', 'Tamamlandı'],
    ['27 Kasım-3 Aralık 2026', 'Görsel/metin kodlayıcı doğrulaması', 'Tamamlandı'],
    ['4-10 Aralık 2026', 'Kalıcı indeks ve WorkManager', 'Tamamlandı'],
    ['11-16 Aralık 2026', 'Erişilebilir Türkçe arama ekranı', 'Tamamlandı'],
    ['17-21 Aralık 2026', 'Değerlendirme verisi ve cihaz ölçümleri', 'Tamamlandı'],
    ['22-25 Aralık 2026', 'Rapor yazımı ve çizimler', 'Bu raporla hazırlandı'],
    ['26 Aralık 2026', 'Son içerik ve teslim kontrolü', 'Planlandı'],
    ['27 Aralık 2026', 'Planlama hedefi / teslim payı', 'Planlandı'],
], [128, 222, W - 350])
p('Geliştirme, atomik görevler üzerinden ilerledi. Sürüm sabitleme, kodlayıcı uyumu, Room round-trip, tek fotoğraf kaydı, artımlı iş listesi, WorkManager ve arama ekranı ayrı doğrulandı. Deney girdileri dondurulduktan sonra kalite ve fiziksel cihaz ölçümleri gerçekleştirildi. Kaynak kodu ve makine tarafından okunabilir sonuçlar Git deposunda tutulur [12].')
h('Kalan sınırlamalar ve geliştirme yönleri')
p('AI etiketlerinin bağımsız insan değerlendiricilerce yeniden incelenmesi, farklı telefonlarda ölçüm ve daha büyük galeri deneyi çalışmanın geçerliğini güçlendirecektir. XM3600 doğal fotoğraflarından elde edilen sonuçlar ekran görüntüsü, belge, bulanık fotoğraf veya yoğun tekrar içeren kişisel galerilere doğrudan genellenemez [6, 12].')
p('Aynı dosya boyutu ve değişiklik zamanı korunarak yapılan içerik değişimleri mevcut parmak iziyle saptanamaz. Ön işleme, doğrulanan sRGB PNG/JPEG ve boyut sınırlarıyla çalışır. Genel kullanıcıya yönelik model edinme/kurulum ekranı ve dağıtım paketi olgunlaştırılmalıdır. Mevcut model dosyaları Git’e ve APK’ya gömülmeden geliştirme aracıyla kurulmaktadır [12].')
p('Son değerlendirmede kalite, gecikme, bellek ve veri bütünlüğü birlikte ele alınmalıdır. B2’nin Recall@10 sonucu olumlu bir kullanım göstergesidir; ilk beş sonuçta B0’ın daha yüksek Hit değeri vermesi ve etiket sınırlaması da raporun bulgularının parçasıdır. Bu nedenle sonuç, belirli veri ve cihaz koşullarında doğrulanmış bir prototip olarak sunulmaktadır [12].')
new_page()

# Body page 9.
h('4. Referanslar')
references = [
    ('Radford, A. ve diğerleri (2021). Learning Transferable Visual Models From Natural Language Supervision.', 'https://arxiv.org/abs/2103.00020', 'arXiv:2103.00020'),
    ('Reimers, N. ve Gurevych, I. (2020). Making Monolingual Sentence Embeddings Multilingual using Knowledge Distillation.', 'https://arxiv.org/abs/2004.09813', 'arXiv:2004.09813'),
    ('Sentence Transformers. clip-ViT-B-32-multilingual-v1 model kartı. Projede sabit revision 58edf8ca kullanılmıştır.', 'https://huggingface.co/sentence-transformers/clip-ViT-B-32-multilingual-v1', 'Hugging Face model kaydı'),
    ('Sentence Transformers. clip-ViT-B-32 görsel model kaydı. Projede sabit revision 327ab672 kullanılmıştır.', 'https://huggingface.co/sentence-transformers/clip-ViT-B-32', 'Hugging Face model kaydı'),
    ('greyovo. PicQuery kaynak deposu. İncelenen commit ba83267b06d48b11fc991d9d37a5dd186fa1c477.', 'https://github.com/greyovo/PicQuery/tree/ba83267b06d48b11fc991d9d37a5dd186fa1c477', 'GitHub / PicQuery'),
    ('Thapliyal, A., Pont-Tuset, J., Chen, X. ve Soricut, R. (2022). Crossmodal-3600: A Massively Multilingual Multimodal Evaluation Dataset. EMNLP. Veri ve atıf dosyaları.', 'https://google.github.io/crossmodal-3600/', 'XM3600 proje sayfası'),
    ('Young, P., Lai, A., Hodosh, M. ve Hockenmaier, J. (2014). From Image Descriptions to Visual Denotations: New Similarity Metrics for Semantic Inference over Event Descriptions. Flickr30k veri kaydı.', 'https://shannon.cs.illinois.edu/DenotationGraph/', 'Flickr30k kaynak projesi'),
    ('Android Developers. Access media files from shared storage. MediaStore ve ContentResolver belgeleri.', 'https://developer.android.com/training/data-storage/shared/media', 'Android / MediaStore'),
    ('Android Developers. Save data in a local database using Room. Projede kullanılan Room sürümü 2.8.5’tir.', 'https://developer.android.com/training/data-storage/room', 'Android / Room'),
    ('Android Developers. Managing work. Benzersiz iş ve çakışma politikaları; projede WorkManager 2.10.1.', 'https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/manage-work', 'Android / WorkManager'),
    ('ONNX Runtime. Mobile image recognition on Android. Projede kullanılan Android runtime sürümü 1.23.2.', 'https://onnxruntime.ai/docs/tutorials/mobile/deploy-android.html', 'ONNX Runtime / Android'),
    ('Teber, Ö. GaleriAra kaynak kodu ve deney kayıtları. Commit 22a46d0. A05-A15 doğrulamaları, evaluation/a14 ve evaluation/a15 veri/sonuç kayıtları.', 'https://github.com/ozkanteberr/galeride-ara/tree/22a46d0', 'GitHub / GaleriAra'),
]
for index, (text, url, label) in enumerate(references, 1):
    story.append(Paragraph(f'[{index}] {escape(text)}<br/><link href="{escape(url)}" color="black">{escape(url)}</link>.', refs))

def page(canvas, document):
    canvas.saveState()
    number = document.page
    canvas.bookmarkPage(f'page{number}')
    if number > 2:
        canvas.setFont('TNR-Italic', 12)
        canvas.drawString(64, A4[1] - 36, 'GaleriAra - Ön Rapor')
    canvas.setFont('TNR', 12)
    canvas.drawCentredString(A4[0] / 2, 30, str(number))
    canvas.restoreState()

args.output.parent.mkdir(parents=True, exist_ok=True)
document = SimpleDocTemplate(str(args.output), pagesize=A4, leftMargin=64, rightMargin=64,
    topMargin=64, bottomMargin=54, title='GaleriAra - Türkçe İstem Kullanarak Galeride Fotoğraf Arama',
    author='Özkan TEBER', subject='Mobil Programlama Dersi Dönem Projesi Ön Raporu')
document.build(story, onFirstPage=page, onLaterPages=page)
print(args.output)
