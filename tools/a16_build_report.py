"""Build the Galeride Ara pre-report PDF (assignment template) from frozen experiment artifacts.

python tools/a16_build_report.py --repo . --output output/pdf/GaleriAra_On_Rapor.pdf

Follows the course template (Proje_Mobil_26.pdf): cover page laid out as in the template, "İçindekiler",
sections 1-4 with the template's headings, consecutive page numbers, Times New Roman 12 pt, single line
spacing and at most 10 pages excluding the cover and contents. Tables use the three-rule journal layout with
captions above; figure captions go below; references are numbered in IEEE style.
"""
import argparse
import csv
import hashlib
import json
import math
from html import escape
from pathlib import Path

from reportlab.graphics.shapes import Drawing, Ellipse, Group, Line, Rect, String
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER, TA_JUSTIFY, TA_LEFT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import cm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import CondPageBreak, KeepTogether, PageBreak, Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle
from reportlab.platypus.tableofcontents import TableOfContents

parser = argparse.ArgumentParser()
parser.add_argument('--repo', type=Path, required=True)
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
repo = args.repo
for filename, digest in json.loads((repo / 'evaluation/a14/frozen.json').read_text('utf8')).items():
    assert hashlib.sha256((repo / 'evaluation/a14' / filename).read_bytes()).hexdigest() == digest

for name, file in [('TNR', 'times.ttf'), ('TNR-Bold', 'timesbd.ttf'), ('TNR-Italic', 'timesi.ttf'), ('TNR-BoldItalic', 'timesbi.ttf')]:
    pdfmetrics.registerFont(TTFont(name, 'C:/Windows/Fonts/' + file))
pdfmetrics.registerFontFamily('TNR', normal='TNR', bold='TNR-Bold', italic='TNR-Italic', boldItalic='TNR-BoldItalic')

MARGIN = 2.5 * cm
W = A4[0] - 2 * MARGIN
LEADING = 14  # Word's "single" (1 satır) spacing for 12 pt Times New Roman is about 13.8 pt.
body = ParagraphStyle('Body', fontName='TNR', fontSize=12, leading=LEADING, alignment=TA_JUSTIFY,
                      firstLineIndent=1 * cm, spaceAfter=3)
plain = ParagraphStyle('Plain', parent=body, firstLineIndent=0)
center = ParagraphStyle('Center', parent=plain, alignment=TA_CENTER)
h1 = ParagraphStyle('H1', parent=plain, fontName='TNR-Bold', alignment=TA_LEFT, spaceBefore=16, spaceAfter=8, keepWithNext=True)
h2 = ParagraphStyle('H2', parent=h1, spaceBefore=12, spaceAfter=6)
h3 = ParagraphStyle('H3', parent=h1, fontName='TNR-BoldItalic', spaceBefore=10, spaceAfter=6)
table_caption = ParagraphStyle('TableCaption', parent=center, spaceBefore=6, spaceAfter=4, keepWithNext=True)
# A long table may split: its caption must then not be glued to the whole table (that moves both to the next page).
split_caption = ParagraphStyle('SplitTableCaption', parent=table_caption, keepWithNext=False)
figure_caption = ParagraphStyle('FigureCaption', parent=center, spaceBefore=4, spaceAfter=10)
note = ParagraphStyle('Note', parent=plain, spaceBefore=3, spaceAfter=10)
cell_left = ParagraphStyle('CellLeft', parent=plain, alignment=TA_LEFT, spaceAfter=0)
cell_center = ParagraphStyle('CellCenter', parent=cell_left, alignment=TA_CENTER)
reference = ParagraphStyle('Reference', parent=plain, alignment=TA_LEFT, leftIndent=0.9 * cm, firstLineIndent=-0.9 * cm, spaceAfter=2)

# Frozen inputs.
results = {name: json.loads((repo / f'evaluation/a15/{name}.json').read_text('utf8')) for name in ['B0', 'B1', 'B2']}
remaining = json.loads((repo / 'evaluation/a15/redmi/remaining_summary.json').read_text('utf8'))
redmi = json.loads((repo / 'evaluation/current_device/Redmi_Note_7/summary.json').read_text('utf8'))
cur, prev = redmi['current'], redmi['previous_a15']
assert cur['device'] == 'Redmi Note 7' and cur['query_image_encoder_calls'] == 0 and cur['search_ms']['n'] == 90
assert cur['ui_visible_ms']['n'] == 90 and cur['similar_ui_visible_ms']['n'] == 20
assert round(cur['test_quality']['ndcg@10'], 3) == 0.635 and round(cur['test_quality']['recall@5'], 3) == 0.676
hybrid = json.loads((repo / 'evaluation/concepts_hybrid.json').read_text('utf8'))
filter_old = json.loads((repo / 'docs/validation/SEARCH_FILTER.json').read_text('utf8'))
filter_new = json.loads((repo / 'evaluation/search_filter_hybrid.json').read_text('utf8'))
similar = json.loads((repo / 'evaluation/similar_photos.json').read_text('utf8'))
short = json.loads((repo / 'evaluation/short_queries.json').read_text('utf8'))
paired = json.loads((repo / 'evaluation/paired_comparison.json').read_text('utf8'))
b2b3 = paired['pairs']['B2_vs_B3']
assert (b2b3['better'], b2b3['worse'], b2b3['same']) == (11, 9, 10) and b2b3['bootstrap_95'][0] < 0 < b2b3['bootstrap_95'][1]
v1s, v2s = short['versions']['v1'], short['versions']['v2']
v2_test = v2s['a14_test']
assert short['heldout_photos'] == 3400 and short['concept_queries'] == 159 and len(short['group_queries']) == 9
assert (round(v1s['xm_concepts']['ndcg10'], 3), round(v2s['xm_concepts']['ndcg10'], 3)) == (0.384, 0.529)
assert (round(v1s['xm_groups']['ndcg10'], 3), round(v2s['xm_groups']['ndcg10'], 3)) == (0.435, 0.755)
assert (round(v2_test['ndcg@10'], 3), round(v2_test['recall@5'], 3)) == (0.635, 0.676)
assert v2s['filter']['minimum_similarity'] == 0.31 and v2s['filtered']['test']['empty_queries'] == 11
assert similar['sources'] == 76 and similar['chosen_drop'] == 0.08 and similar['cutoffs']['0.08']['empty'] == 0
queries = {q['query_id']: q for q in map(json.loads, (repo / 'evaluation/a14/queries.jsonl').read_text('utf8').splitlines())}
relevant = {k: 0 for k, q in queries.items() if q['split'] == 'test' and q['kind'] == 'positive'}
with open(repo / 'evaluation/a14/qrels.tsv', encoding='utf8') as f:
    for row in csv.DictReader(f, delimiter='\t'):
        if row['query_id'] in relevant and row['grade'] == '2':
            relevant[row['query_id']] += 1
single_answer = sum(1 for v in relevant.values() if v == 1)

assert remaining['ui_visible_ms']['n'] == 90
assert hybrid['chosen_weight'] == 0.1 and filter_new['maximum_drop_from_best'] == 0.04
plain_test, hybrid_test = hybrid['test_plain'], hybrid['test_hybrid']
# The Turkish case suffixes in the text are written for these exact values.
assert (round(plain_test['recall@5'], 3), round(hybrid_test['recall@5'], 3)) == (0.675, 0.7)
assert (round(plain_test['ndcg@10'], 3), round(hybrid_test['ndcg@10'], 3)) == (0.613, 0.632)
assert hybrid['matched_queries'] == 39 and len(relevant) == 30 and single_answer == 19


def num(value, digits=1):
    return f'{value:.{digits}f}'.replace('.', ',')


def pct(value, digits=1):
    return num(value * 100, digits)


# ---------------------------------------------------------------- document

class Heading(Paragraph):
    def __init__(self, text, level):
        self.level, self.title = level, text
        super().__init__(escape(text), [h1, h2, h3][level])


class ReportTemplate(SimpleDocTemplate):
    def afterFlowable(self, flowable):
        if isinstance(flowable, Heading):
            key = f'h{id(flowable)}'
            self.canv.bookmarkPage(key)
            self.notify('TOCEntry', (flowable.level, flowable.title, self.page, key))


story = []


def p(text, style=body):
    story.append(Paragraph(text, style))


def heading(text, level):
    story.append(Heading(text, level))


table_count = [0]
figure_count = [0]


def table(title, rows, widths, align=None, bold_cells=(), notes=None, keep=True):
    """Three-rule academic table: caption above, rules at top, under the header and at the bottom."""
    table_count[0] += 1
    align = align or ['L'] * len(widths)
    data = []
    for r, row in enumerate(rows):
        cells = []
        for c, value in enumerate(row):
            style = ParagraphStyle(f'c{r}{c}', parent=cell_center if align[c] == 'C' else cell_left,
                                   fontName='TNR-Bold' if r == 0 or (r, c) in bold_cells else 'TNR')
            cells.append(Paragraph(escape(str(value)), style))
        data.append(cells)
    t = Table(data, colWidths=widths, repeatRows=1, hAlign='CENTER')
    t.setStyle(TableStyle([
        ('LINEABOVE', (0, 0), (-1, 0), 1.0, colors.black),
        ('LINEBELOW', (0, 0), (-1, 0), 0.5, colors.black),
        ('LINEBELOW', (0, -1), (-1, -1), 1.0, colors.black),
        ('VALIGN', (0, 0), (-1, -1), 'TOP'),
        ('LEFTPADDING', (0, 0), (-1, -1), 4), ('RIGHTPADDING', (0, 0), (-1, -1), 4),
        ('TOPPADDING', (0, 0), (-1, -1), 3), ('BOTTOMPADDING', (0, 0), (-1, -1), 4),
        ('TOPPADDING', (0, 1), (-1, 1), 5),
    ]))
    parts = [Paragraph(f'<b>Tablo {table_count[0]}.</b> {title}', table_caption if keep else split_caption), t]
    parts.append(Paragraph(notes, note) if notes else Spacer(1, 10))
    if keep:
        story.append(KeepTogether(parts))
    else:  # long table: may continue on the next page with its header row repeated
        story.append(CondPageBreak(3.2 * cm))  # never leave the caption alone at the bottom of a page
        story.extend(parts)


def figure(drawing, title, shrink=1.0):
    figure_count[0] += 1
    scale = min(1.0, W / drawing.width) * shrink
    group = Group(*drawing.contents)
    group.scale(scale, scale)
    scaled = Drawing(drawing.width * scale, drawing.height * scale)
    scaled.add(group)
    scaled.hAlign = 'CENTER'
    story.append(KeepTogether([Spacer(1, 4), scaled, Paragraph(f'<b>Şekil {figure_count[0]}.</b> {title}', figure_caption)]))


# ---------------------------------------------------------------- diagrams

def draw_text(d, x, y, lines, bold=False, size=12):
    for i, line in enumerate(lines):
        d.add(String(x, y - i * 13, line, textAnchor='middle', fontName='TNR-Bold' if bold else 'TNR', fontSize=size))


def path(d, points, arrow=True, dashed=False):
    for a, b in zip(points, points[1:]):
        d.add(Line(*a, *b, strokeWidth=.7, strokeDashArray=[3, 2] if dashed else None))
    if arrow:
        a, b = points[-2:]
        angle = math.atan2(b[1] - a[1], b[0] - a[0])
        for offset in (-.4, .4):
            d.add(Line(b[0], b[1], b[0] - 7 * math.cos(angle + offset), b[1] - 7 * math.sin(angle + offset), strokeWidth=.7))


def actor(d, x, y, label):
    d.add(Ellipse(x, y + 24, 7, 7, fillColor=None, strokeWidth=.7))
    for a, b in [((x, y + 17), (x, y - 5)), ((x - 12, y + 8), (x + 12, y + 8)), ((x, y - 5), (x - 10, y - 20)), ((x, y - 5), (x + 10, y - 20))]:
        path(d, [a, b], arrow=False)
    draw_text(d, x, y - 35, label)


def use_cases():
    d = Drawing(460, 412)
    d.add(Rect(103, 4, 262, 384, fillColor=None, strokeWidth=.7))
    draw_text(d, 234, 397, ['Galeride Ara'], True)
    actor(d, 38, 285, ['Kullanıcı'])
    actor(d, 38, 72, ['Android', 'sistemi'])
    actor(d, 428, 80, ['Geliştirici', '(test)'])
    cases = [
        ('Galeri iznini yönet', 'user'), ('Türkçe sorgu gönder', 'user'), ('Tarih ifadesiyle süz', 'user'),
        ('Etiket çipiyle göz at', 'user'), ('Sonuçları incele', 'user'),
        ('Fotoğrafı önizle', 'user'), ('Benzer fotoğrafları bul', 'user'), ('İndekslemeyi duraklat', 'user'),
        ('Yeni fotoğrafları indeksle', 'system'), ('Modelleri hazırla', 'dev'),
        ('Test deneylerini çalıştır', 'dev'),
    ]
    for index, (label, who) in enumerate(cases):
        y = 370 - index * 33 - (8 if index >= 2 else 0)  # room for the «include» label
        d.add(Ellipse(234, y, 112, 12, fillColor=colors.white, strokeWidth=.7))
        draw_text(d, 234, y - 4, [label])
        start = {'user': (51, 293), 'system': (51, 80), 'dev': (415, 88)}[who]
        path(d, [start, (122, y) if who != 'dev' else (346, y)], arrow=False)
    path(d, [(234, 325), (234, 308)], dashed=True)
    d.add(String(241, 312, '«include»', fontName='TNR-Italic', fontSize=12))
    return d


def component_diagram():
    d = Drawing(460, 425)

    def box(x, y, w, height, title, lines):
        d.add(Rect(x, y, w, height, fillColor=colors.white, strokeWidth=.7))
        d.add(Rect(x + w - 15, y + height - 18, 10, 13, fillColor=colors.white, strokeWidth=.6))
        d.add(Rect(x + w - 19, y + height - 12, 7, 3, fillColor=colors.white, strokeWidth=.6))
        d.add(Rect(x + w - 19, y + height - 17, 7, 3, fillColor=colors.white, strokeWidth=.6))
        draw_text(d, x + w / 2 - 6, y + height - 22, [title], True)
        draw_text(d, x + w / 2, y + height - 37, lines)

    box(140, 365, 180, 58, 'Kullanıcı arayüzü', ['Jetpack Compose', 'ViewModel / StateFlow'])
    box(0, 255, 145, 72, 'İndeksleme', ['GalleryIndexWorker', 'WorkManager', 'İçerik tetikleyicisi'])
    box(157, 255, 146, 72, 'Arama motoru', ['SearchEngine', 'Bellek içi indeks', 'Metin oturumu'])
    box(315, 255, 145, 72, 'Galeri erişimi', ['GalleryRepository', 'MediaStoreGallery', 'ContentObserver'])
    box(0, 130, 145, 87, 'Model katmanı', ['ModelManager', 'ClipImageEncoder', 'ClipQueryEncoder', 'ONNX Runtime'])
    box(157, 130, 146, 87, 'core (Kotlin)', ['Concepts', 'DateQueryParser', 'HybridRanker', 'RelevanceFilter'])
    box(315, 130, 145, 87, 'Room', ['photos', 'embeddings', 'photo_tags'])
    box(0, 15, 145, 60, 'APK varlıkları', ['ONNX modelleri', 'Kavram vektörleri'])
    box(157, 15, 146, 60, 'MediaStore', ['ContentResolver'])
    box(315, 15, 145, 60, 'SQLite', ['gallery.db'])
    for dest in [72, 230, 387]:
        path(d, [(230, 365), (dest, 327)])
    path(d, [(72, 255), (72, 217)])
    path(d, [(110, 255), (190, 217)])
    path(d, [(135, 255), (135, 236), (420, 236), (420, 217)])
    path(d, [(200, 255), (120, 217)])
    path(d, [(240, 255), (240, 217)])
    path(d, [(285, 255), (355, 217)])
    path(d, [(303, 300), (315, 300)])
    path(d, [(330, 255), (330, 244), (309, 244), (309, 100), (262, 100), (262, 75)])
    path(d, [(72, 130), (72, 75)])
    path(d, [(387, 130), (387, 75)])
    return d


# ---------------------------------------------------------------- cover (laid out as in the template) and contents

cover = ParagraphStyle('Cover', parent=center, fontName='TNR-Bold')
story.append(Spacer(1, 90))
for gap, line in [(26, 'KTÜ'), (26, 'MÜHENDİSLİK FAKÜLTESİ'), (70, 'BİLGİSAYAR MÜHENDİSLİĞİ BÖLÜMÜ'),
                  (26, 'TÜRKÇE İSTEM KULLANARAK GALERİDE'), (70, 'FOTOĞRAF ARAMA'),
                  (26, 'MOBİL PROGRAMLAMA DERSİ DÖNEM PROJESİ'), (70, 'ÖN RAPORU'),
                  (26, '449823 – ÖZKAN TEBER'), (0, '449823@ogr.ktu.edu.tr')]:
    p(line, cover)
    story.append(Spacer(1, gap))
story.append(PageBreak())

p('İçindekiler', ParagraphStyle('TocTitle', parent=plain, fontName='TNR-Bold', spaceAfter=14))
toc = TableOfContents(dotsMinLevel=0, rightColumnWidth=30)
toc.levelStyles = [
    ParagraphStyle('Toc0', parent=plain, alignment=TA_LEFT, fontName='TNR-Bold', leftIndent=0, firstLineIndent=0, spaceBefore=6, spaceAfter=2),
    ParagraphStyle('Toc1', parent=plain, alignment=TA_LEFT, leftIndent=0.6 * cm, firstLineIndent=0, spaceBefore=1, spaceAfter=1),
    ParagraphStyle('Toc2', parent=plain, alignment=TA_LEFT, leftIndent=1.2 * cm, firstLineIndent=0, spaceBefore=1, spaceAfter=1),
]
story.append(toc)
story.append(PageBreak())

# ---------------------------------------------------------------- 1. methods

heading('1. Kullanılması planlanan algoritmalar ve yazılım mimarileri', 0)
heading('1.1. Önerilen yöntemin geliştirilmesi/yeniden kullanımı', 1)
heading('1.1.1. Literatür taraması ve aday yöntemler', 2)
p('Akıllı telefonlarda fotoğraf sayısı arttıkça aranan fotoğrafı bulmak zorlaşmaktadır. Galeri uygulamaları '
  'genellikle tarihe, klasöre ya da dosya adına göre arama yapar. Oysa kullanıcılar bir fotoğrafı çoğu zaman '
  'içeriğiyle hatırlar. Bu projede geliştirilen Galeride Ara uygulaması Türkçe yazılan bir isteme uyan '
  'fotoğrafları telefondaki galeride bulur. Uygulama internet bağlantısı gerektirmez. Fotoğraflar galeriye '
  'eklendiğinde bir kez incelenir ve sonuç bir <i>indekse</i> kaydedilir. İndeks, kitap sonundaki dizin gibi, '
  'aramayı hızlandırmak için önceden hazırlanan özet bilgilerin tutulduğu kayıttır. Arama sırasında yalnızca '
  'yazılan metin işlenir ve bu indeksle karşılaştırılır.')
p('Bu tür aramalarda yaygın yaklaşım fotoğrafı ve metni aynı türden sayı dizilerine dönüştürmektir. Bu sayı '
  'dizisine <i>vektör</i>, dönüştürmeyi yapan modele ise <i>kodlayıcı</i> denir. Anlamca birbirine yakın bir '
  'fotoğrafın ve metnin vektörleri de birbirine yakın olur. Bu yakınlık <i>kosinüs benzerliği</i> ile ölçülür. '
  'Değer 1\'e yaklaştıkça fotoğraf ile metin birbirine daha çok benzer. Bu yaklaşımı yaygınlaştıran CLIP modeli '
  '[1] çok sayıda fotoğraf ve açıklama çiftiyle eğitilmiştir. Böylece önceden belirlenmiş bir etiket listesine '
  'bağlı kalmadan serbest metinle arama yapılabilir.')
p('CLIP\'in metin kodlayıcısı yalnızca İngilizce metinlerle eğitildiği için Türkçe istemleri doğru anlayamaz. '
  'Reimers ve Gurevych [2] İngilizce bir modelin öğrendiklerini başka dillere aktaran bir yöntem önermiştir. Bu '
  'yöntemle eğitilen çok dilli kodlayıcı Türkçe bir cümleyi İngilizce karşılığına çok yakın bir vektöre '
  'dönüştürür. Projede bu yöntemle hazırlanmış ve açık lisansla yayımlanmış hazır bir model çifti [3], [4] '
  'kullanılmıştır. Yeni bir model eğitilmemiştir. Açık kaynaklı PicQuery uygulaması [5] ise CLIP ile galeri '
  'aramasının Android üzerinde nasıl yapılabileceğini gösterdiği için incelenmiştir.')
p('Literatürde ve hazır araçlarda başka yollar da vardır. Google ML Kit [6] fotoğraflara 400\'den fazla '
  'etiketlik sabit bir listeden İngilizce etiketler verir. BLIP [7] gibi modeller fotoğraf için bir açıklama cümlesi üretir ve arama bu '
  'cümlelerde yapılabilir. MobileCLIP [8] ise CLIP\'in telefonlar için küçültülmüş bir hâlidir. Adaylar dört '
  'ölçüte göre karşılaştırılmıştır: Türkçe serbest metni anlama, renk, eylem ve ilişki gibi ayrıntıları '
  'yakalama, telefonda internetsiz çalışma ve aramanın fotoğrafları yeniden incelemeden yapılabilmesi. Son '
  'ölçüt ödevin (b) maddesinden gelir. Tüm adaylar fotoğrafları önceden işleyerek bu ölçütü sağlayabildiği için '
  'tabloda ayrıca gösterilmemiştir. Karşılaştırma Tablo 1\'de verilmiştir.')
table('İncelenen aday yöntemlerin aynı ölçütlerle karşılaştırılması', [
    ['Yöntem', 'Türkçe serbest metin', 'Renk, eylem, ilişki', 'Telefonda, internetsiz', 'Karar'],
    ['Dosya adı, klasör ve tarihe göre arama', 'Hayır', 'Hayır', 'Evet', 'Yalnızca tarih süzgeci olarak kullanıldı'],
    ['Nesne etiketleme (ML Kit) [6] ve Türkçe sözlük', 'Kısmen, sabit etiket listesi', 'Az sayıda eylem; renk ve ilişki yok', 'Evet', 'Elendi'],
    ['Açıklama üretme (BLIP) [7] ve metin araması', 'Çeviri gerekir', 'Evet', 'Zor, model büyük', 'Elendi'],
    ['Türkçeden İngilizceye çeviri ve CLIP [1]', 'Çeviri gerekir', 'Evet', 'Ek çeviri modeli gerekir', 'Elendi'],
    ['Küçük CLIP (MobileCLIP) [8]', 'Hayır, yalnızca İngilizce', 'Evet', 'Evet, hızlı', 'Türkçe desteği yok, ileriye bırakıldı'],
    ['Çok dilli CLIP [2]–[4]', 'Evet', 'Evet', 'Evet', 'Seçildi, Türkçe etiketlerle güçlendirildi'],
], [W * 0.30, W * 0.17, W * 0.12, W * 0.15, W * 0.26], keep=False)
p('Seçilen modelin görsel kodlayıcısı her fotoğraf için 512 sayıdan oluşan bir vektör üretir. Modelin telefonda '
  'daha az yer kaplaması için içindeki sayılar daha düşük duyarlıkla (32 bit yerine 16 bit) saklanmıştır. Bu '
  'işlem model dosyasını 351,6 MB\'tan 176,1 MB\'a indirmiş ve arama sonuçlarını değiştirmemiştir. Dosyayı daha '
  'da küçültmek için 8 bitlik saklama da denenmiştir. Ancak bu seçenek arama kalitesini düşürdüğü için '
  'kullanılmamıştır. Modeller telefonda ONNX Runtime [9] ile çalıştırılır. ONNX Runtime, farklı araçlarla '
  'eğitilmiş yapay zekâ modellerini telefonda çalıştırmaya yarayan açık kaynaklı bir kütüphanedir.')
p('Türkçede sözcüklere art arda ekler gelir [10]. Bu nedenle "köpeğim" ya da "ağaçların" gibi sözcükler bir '
  'sözlükte bu biçimleriyle bulunmaz. Bu sorunu çözmek için Türkçe ek kurallarını bilen bir kavram eşleyici '
  'geliştirilmiştir. Eşleyici sözcüğün kökünü bulur ve gelen ekin o köke uyup uymadığını denetler. Böylece '
  '"köpeğim" sözcüğü "köpek" kavramıyla eşleşir. Buna karşılık "kardeşim" sözcüğü yanlışlıkla "kar" kavramıyla '
  'eşleşmez. Sorgudaki "dün", "geçen yaz" ya da "2023 yazı" gibi zaman ifadeleri de ayrıca tanınır. Bu ifadeler '
  'sonuçları fotoğrafın çekildiği tarihe göre süzmek için kullanılır.')

heading('1.1.2. Veri setleri ve seçilme nedenleri', 2)
p('Değerlendirme için Crossmodal-3600 (XM3600) veri seti [11] seçilmiştir. Bu veri seti farklı ülkelerden '
  'toplanmış 3.600 fotoğraf içerir. Her fotoğrafın Türkçe dâhil 36 dilde insanlar tarafından yazılmış '
  'açıklamaları vardır. Açıklamalar CC BY 4.0 lisansıyla serbestçe kullanılabilir. Seçimde iki özellik '
  'belirleyici olmuştur. Veri seti Türkçe açıklamalar içermektedir ve fotoğrafları gündelik yaşamdan alınmıştır. '
  'Bu sayede bir telefon galerisine benzeyen ve başkalarınca tekrarlanabilen bir deney ortamı kurulmuştur. '
  'Kullanılan veri kaynakları Tablo 2\'de verilmiştir.')
table('Kullanılan ve değerlendirilen veri kaynakları', [
    ['Veri kaynağı', 'Kullanım amacı'],
    ['XM3600 [11]', 'Rastgele seçilen 200 fotoğraftan oluşan sabit test galerisi. Kalan 3.400 fotoğraf ayar yapmak için kullanıldı.'],
    ['Türkçe kavram sözlüğü', 'Bu proje için hazırlanan 260 gündelik kavram (köpek, deniz, bisiklet, doğum günü gibi) ve eş anlamlıları. Fotoğraflara Türkçe etiket vermek için kullanıldı.'],
    ['Özel durum test fotoğrafları', 'Yan tutularak çekilmiş ve bozuk fotoğraflar ile fotoğraf ekleme ve silme durumlarını sınamak için hazırlandı.'],
    ['TasvirEt [12]', 'Flickr fotoğraflarına yazılmış Türkçe açıklamalar. İncelendi. Fotoğraflar tek bir siteden geldiği için daha çeşitli olan XM3600 seçildi. İkinci bir test galerisi olarak ileride kullanılabilir.'],
], [W * 0.30, W * 0.70], keep=False)
p('Test galerisi için beş türde Türkçe sorgu yazılmıştır. Bunlar nesne ("köpek"), sahne ("karlı dağ"), renk '
  '("sarı çiçek"), eylem ("gitar çalan insan") ve ilişki ("nehir üzerinde köprü") sorgularıdır. Her türden sekiz '
  'sorgu vardır. Bunların ikisi ayar yapmak için ayrılan <i>geliştirme kümesine</i> konmuştur. Altısı ise '
  'sonuçların ölçüldüğü <i>test kümesine</i> konmuştur. Galeride hiç karşılığı olmayan beş kontrol sorgusu da '
  'eklenmiştir ("uzayda yürüyen astronot" gibi). Böylece toplam 45 sorgu elde edilmiştir.')
p('Bir aramanın başarısını ölçmek için her sorguda hangi fotoğrafların doğru cevap olduğunu önceden bilmek '
  'gerekir. Bu amaçla 45 sorgu ile 200 fotoğrafın oluşturduğu 9.000 çiftin her biri puanlanmıştır. 0 puan '
  'fotoğrafın sorguyla ilgisiz olduğunu gösterir. 1 puan kısmen ilgili, 2 puan ise açıkça ilgili anlamına gelir. '
  'Puanlar, fotoğrafları tek tek inceleyen bir yapay zekâ aracıyla verilmiştir. Bu durumun etkisi Bölüm 1.1.3\'ün '
  'sonunda tartışılmıştır.')

heading('1.1.3. Test ve geçerleme deneyleri ile performans ölçümü', 2)
p('Kaynak kod, test verisi ve tüm ölçüm kayıtları proje deposunda paylaşılmıştır [13]: '
  '<link href="https://github.com/ozkanteberr/galeride-ara" color="black">https://github.com/ozkanteberr/galeride-ara</link>',
  ParagraphStyle('Link', parent=body, alignment=TA_LEFT))
p('Raporda uygulamanın iki sürümü karşılaştırılmaktadır. <i>Önceki sürüm</i> 7 Aralık 2026 tarihli hâldir. Bu '
  'sürümde arama yalnızca vektör benzerliğiyle yapılıyor ve metin modeli her aramada yeniden yükleniyordu. '
  '<i>Bu sürüm</i> 20 Aralık 2026 tarihli hâldir. Bu sürümde model 16 bitle uygulamanın içinde gelir. Türkçe '
  'etiketler, üst kategoriler ve tarih ifadeleri aramaya katılır. Metin modeli ve indeks bellekte tutulur. '
  'Benzer fotoğraf araması da eklenmiştir.')
p('Deneylerde dört yöntem karşılaştırılmıştır. B0 fotoğrafların hazır Türkçe açıklamalarında sorgu sözcüklerini '
  'arayan basit bir yöntemdir. Gerçek bir telefon galerisinde fotoğrafların böyle hazır açıklamaları yoktur. '
  'Bu nedenle B0 uygulamada kullanılamaz ve yalnızca bir karşılaştırma noktasıdır. B1 modelin bilgisayarda tam '
  'duyarlıkla çalıştırılan referans hâlidir. B2 uygulamanın önceki sürümünün telefonda ürettiği sonuçlardır. B3 '
  'ise bu sürümün arama yöntemidir. Tüm yöntemler aynı 200 fotoğraf ve aynı sorgularla denenmiştir. Yalnızca 2 '
  'puan alan fotoğraflar doğru cevap kabul edilmiştir. Kullanılan ölçütler Tablo 3\'te açıklanmıştır. nDCG '
  'ölçütü bilgi erişimi alanında yaygın kullanılan bir sıralama ölçütüdür [14].')
table('Arama başarısını ölçmek için kullanılan ölçütler', [
    ['Ölçüt', 'Ne ölçer?'],
    ['Recall@5 (R@5), bulma oranı', 'Doğru fotoğrafların ne kadarının ilk 5 sonuçta olduğu. 4 doğru fotoğraftan 3\'ü ilk 5 sonuçtaysa %75.'],
    ['Recall@10 (R@10)', 'Aynı oranın ilk 10 sonuç için hâli.'],
    ['Precision@5 (P@5), isabet oranı', 'İlk 5 sonucun yüzde kaçının doğru olduğu. 5 sonuçtan 2\'si doğruysa %40.'],
    ['Hit@5 (H@5)', 'İlk 5 sonuçta en az bir doğru fotoğraf bulunan sorguların oranı.'],
    ['nDCG@10', 'Doğru fotoğrafların ilk 10 sonuçta ne kadar üstte olduğu. 0 ile 1 arasındadır, 1 en iyisidir. Açıkça ilgili fotoğraflar kısmen ilgililerden değerli sayılır.'],
], [W * 0.24, W * 0.76], keep=False)
p('Her ölçüt önce her sorgu için ayrı hesaplanmış, sonra 30 test sorgusunun ortalaması alınmıştır. Sonuçlar '
  'Tablo 4\'te verilmiştir. Test sorgularının 19\'unda galeride yalnızca bir doğru fotoğraf vardır. Bu sorgularda '
  'ilk 5 sonucun en fazla biri doğru olabilir. P@5 değerlerinin düşük görünmesinin nedeni budur.')
p('B3\'te her fotoğrafın puanı iki parçanın toplamıdır. Birinci parça sorgu ile fotoğraf arasındaki kosinüs '
  'benzerliğidir. İkinci parça fotoğrafın sorguda geçen Türkçe kavramı (örneğin "deniz") içerme olasılığıdır. '
  'λ (lamda) katsayısı bu ikinci parçanın ne kadar etkili olacağını belirler. λ = 0 iken yalnızca vektör '
  'benzerliği kullanılır.')
metric_keys = ['recall@5', 'recall@10', 'precision@5', 'hit@5', 'ndcg@10']
metric_rows = [('B0', results['B0']['aggregate']['test']), ('B1', results['B1']['aggregate']['test']),
               ('B2', results['B2']['aggregate']['test']), ('B3 (yalnızca vektör)', plain_test), ('B3 (λ = 0,2)', v2_test)]
rows = [['Yöntem', 'R@5 (%)', 'R@10 (%)', 'P@5 (%)', 'H@5 (%)', 'nDCG@10']]
for name, m in metric_rows:
    rows.append([name] + [pct(m[k]) for k in metric_keys[:-1]] + [num(m['ndcg@10'], 3)])
best = {(r + 1, c + 1) for c, k in enumerate(metric_keys)
        for r, (_, m) in enumerate(metric_rows) if round(m[k], 4) == max(round(x[k], 4) for _, x in metric_rows)}
table('Test sorgularında arama başarısı', rows, [W * 0.22] + [W * 0.15] * 4 + [W * 0.18], ['L'] + ['C'] * 5, best,
      'Her sütundaki en iyi değer kalın yazılmıştır.')
p('B0\'ın R@5 ve H@5 sütunlarında önde olması insanların yazdığı hazır açıklamaları kullanmasından gelir. '
  'B3\'ün yalnızca vektör benzerliği kullanan hâli B2 ile neredeyse aynı sonucu vermektedir. Bu sonuç modelin '
  '16 bitle saklanmasının arama kalitesini düşürmediğini gösterir.')
p('Metin modeli cümlelerle eğitildiği için "çorba" gibi tek sözcüklük aramalar zayıf kalmıştır. Bu nedenle bir '
  'ya da iki sözcüklük sorgular "bir çorba resmi" kalıbına çevrilir. Ayrıca "hayvan", "taşıt" ve "yemek" gibi '
  'dokuz üst kategori tanınır.')
p('Bu ayarlar ve λ = 0,2 değeri test verisinde kullanılmayan 3.400 Crossmodal-3600 fotoğrafıyla seçilmiştir. '
  'Bu fotoğraflarda bir kavram, fotoğrafın bütün Türkçe açıklamalarında geçiyorsa doğru cevap sayılmıştır. '
  f'159 tek sözcüklük kavram sorgusunda nDCG@10 {num(v1s["xm_concepts"]["ndcg10"], 3)}\'ten '
  f'{num(v2s["xm_concepts"]["ndcg10"], 3)}\'a, dokuz üst kategori sorgusunda {num(v1s["xm_groups"]["ndcg10"], 3)}\'ten '
  f'{num(v2s["xm_groups"]["ndcg10"], 3)}\'e çıkmıştır. Test sorgularında nDCG@10 önceki ayarlardaki 0,632\'den 0,635\'e çıkmış, '
  'Recall@5 ise %70\'ten %67,6\'ya düşmüştür.')
lo, hi = b2b3['bootstrap_95']
p(f'Ortalamalar yanıltıcı olabileceği için B2 ve B3 sorgu sorgu karşılaştırılmıştır. B3 30 test '
  f'sorgusunun {b2b3["better"]}\'inde daha iyi, {b2b3["worse"]}\'unda daha kötü sonuç vermiş, {b2b3["same"]}\'unda '
  'değişmemiştir. Farkın şans eseri olup olmadığını görmek için <i>bootstrap</i> yöntemi kullanılmıştır. Bu '
  'yöntemde 30 sorgu rastgele yeniden seçilerek ortalama fark 10.000 kez hesaplanır. nDCG@10 farkı %95 olasılıkla '
  f'{num(lo, 3).replace("-", "−")} ile {num(hi, 3)} arasında çıkmıştır. Aralık sıfırı içerdiği için iki sürüm arasındaki kalite farkı '
  'istatistiksel olarak anlamlı değildir. Yani bu kadar az sorguyla B3\'ün daha iyi olduğu kesin olarak '
  'söylenemez. Sorgu türlerine göre sonuçlar Tablo 5\'te verilmiştir.')
cat_names = [('object', 'Nesne'), ('scene', 'Sahne'), ('color', 'Renk'), ('action', 'Eylem'), ('relation', 'İlişki')]
cat_rows = [['Yöntem'] + [name for _, name in cat_names]]
for m in ['B0', 'B2', 'B3']:
    cat_rows.append([m] + [num(paired['by_category'][key][m]['ndcg@10'], 3) for key, _ in cat_names])
table('Sorgu türlerine göre nDCG@10 (her türde 6 test sorgusu)', cat_rows, [W * 0.20] + [W * 0.16] * 5, ['L'] + ['C'] * 5)
p('Türkçe etiketler sahne ve ilişki sorgularında yardımcı olmuş, eylem sorgularında ise zarar vermiştir. Örneğin '
  '"otlayan hayvanlar" sorgusunda "hayvan" üst kategorisi otlamayan hayvanları da öne çıkarmıştır. "Yemek yiyen '
  'insan" sorgusunda da içinde insan olmayan yemek fotoğrafları yükselmiştir. Etiket desteği nesneyi ödüllendirir, '
  'eylemi ödüllendirmez. Bu sorun ileride eylem içeren sorgularda etiket etkisini azaltarak çözülebilir.')
p('Uygulama her aramada en benzer 30 fotoğrafı bulur. Puanı belirli bir eşiğin üzerinde olanlar "eşleşen '
  'sonuçlar" olarak gösterilir. Kalanlar ise "daha az benzer sonuçlar" başlığı altında listelenir. Eşik değeri '
  '159 kavram sorgusuyla seçilmiştir. Önceki ve yeni eşiğin test kümesindeki etkisi Tablo 6\'da verilmiştir.')
o, n = filter_old['splits']['test']['filtered'], v2s['filtered']['test']
oc = filter_old['splits']['control']['filtered']
table('Eşleşen sonuçları ayıran eşiğin etkisi', [
    ['Sürüm', 'Doğru sonuç oranı (%)', 'Bulunan doğru oranı (%)', 'Ortalama sonuç', 'Boş kalan sorgu', 'Kontrol sorgusunda sonuç'],
    ['Önceki sürüm', pct(o['precision']), pct(o['recall']), num(o['mean_results']), str(o['empty_queries']),
     num(oc['mean_results'])],
    ['Bu sürüm', pct(n['precision']), pct(n['recall']), num(n['mean_results']), str(n['empty_queries']),
     num(v2s['filtered']['control_results'])],
], [W * 0.18] + [W * 0.164] * 5, ['L'] + ['C'] * 5)
p('Yeni eşik daha seçicidir. Galeride karşılığı olmayan kontrol sorgularında (örneğin "kar üzerinde zürafa") '
  f'gösterilen yanlış sonuç ortalama {num(oc["mean_results"])}\'dan {num(v2s["filtered"]["control_results"])}\'ye '
  'inmiştir. Bunun bedeli test sorgularında daha az sonuç gösterilmesidir. Kesin eşleşme bulunamayan '
  f'{n["empty_queries"]} sorguda en yakın fotoğraflar doğrudan gösterilir. Sıralama kalitesi ise bu eşikten '
  'etkilenmez.')
p('İki sürümün hızı ve bellek kullanımı aynı Redmi Note 7 telefonda, aynı 200 fotoğraf ve aynı sorgularla '
  'ölçülmüştür. Her test sorgusu üçer kez, toplam 90 kez çalıştırılmış ve ortanca değerler alınmıştır. '
  'Bellek MiB (yaklaşık megabayt) cinsinden verilmiştir. Sonuçlar Tablo 7\'de verilmiştir.')
ui = remaining['ui_visible_ms']
ms = lambda value: f'{value:,.0f}'.replace(',', '.') + ' ms'  # Turkish thousands separator
table('Redmi Note 7 telefonda hız ve bellek ölçümleri', [
    ['Ölçüm', 'Önceki sürüm', 'Bu sürüm'],
    ['200 fotoğrafın ilk indekslenmesi', num(prev['initial_index_seconds']) + ' s', num(cur['initial_index_seconds']) + ' s'],
    ['Arama süresi (ekrana çizim hariç)', ms(prev['search_ms']['p50']), ms(cur['search_ms']['p50'])],
    ['Sonucun ekrana gelmesi', ms(ui['p50']), ms(cur['ui_visible_ms']['p50'])],
    ['En yüksek bellek kullanımı', num(prev['max_sampled_pss_mib']) + ' MiB', num(cur['max_sampled_pss_mib']) + ' MiB'],
], [W * 0.40, W * 0.30, W * 0.30], ['L', 'C', 'C'])
p('Sonucun ekrana gelme süresindeki büyük fark metin modelinin aramalar arasında açık tutulmasından gelir. '
  'Önceki sürüm bu modeli her aramada yeniden açıyordu. En yüksek bellek kullanımı ise artmıştır. Bu sürümde '
  'modeller uygulama paketinden (APK) kopyalanmadan okunduğu için okunan model sayfaları da uygulamanın belleğine '
  'sayılır. Android\'in bellek dökümünde bu payın yaklaşık 300 MiB olduğu görülmüştür. Sistem bu sayfaları '
  'gerektiğinde boşaltıp dosyadan yeniden okuyabilir. Telefonda üretilen sıralamalar da aynı kaliteyi vermiştir '
  f'(nDCG@10 {num(cur["test_quality"]["ndcg@10"], 3)}).')
p('Uygulamanın doğru çalıştığı otomatik testlerle de denetlenmiştir. Kodun küçük parçalarını ayrı ayrı sınayan '
  '<i>birim testi</i> olarak Türkçe kavram eşleme, tarih ifadeleri, sıralama ve benzer fotoğraf araması için 28 test '
  'yazılmıştır. Ek dosya gerektirmeyen 45 cihaz testi bilgisayardaki sanal telefonda (emülatör) başarılı olmuştur. Telefon ölçümleri ise ayrı ölçüm testleriyle yapılmıştır. Veritabanı yeni sürüme geçerken '
  'kayıtlı verilerin korunduğu da ayrı bir testle doğrulanmıştır.')
p('Deney sonuçlarının güvenilirliğini etkileyebilecek dört durum vardır. Birincisi doğru cevapları belirleyen '
  'puanların bir yapay zekâ aracı tarafından verilmiş olmasıdır. Bu puanlar henüz insanlar tarafından kontrol '
  'edilmemiştir ve bazı hatalar içerebilir. İkincisi Türkçe kavram sözlüğü ile test sorgularının aynı kişi '
  'tarafından hazırlanmış olmasıdır. Sözlük 45 sorgunun 39\'unda en az bir kavramı tanır. Gerçek kullanıcılarda '
  'bu oran düşük olabilir ve B3\'ün kazancı daha az çıkabilir. Üçüncüsü modelin bazı tek sözcüklük kavramlarda hâlâ zayıf kalmasıdır. Örneğin yalnızca '
  '"at" ya da "cami" yazıldığında doğru fotoğraf en yakın sonuçlar arasında çıkar ama kesin eşleşme sayılmaz. '
  'Üst kategori aramalarında da birkaç ilgisiz fotoğraf gösterilebilir. Dördüncüsü test kümesinin yalnızca 30 '
  'sorgu ve 200 fotoğraftan oluşmasıdır. Yukarıda gösterildiği gibi bu boyutta küçük farklar anlamlı çıkmaz. Bu '
  'nedenle sonuçlar ön bulgu olarak değerlendirilmelidir.')

heading('1.2. Yazılım çözümü', 1)
heading('1.2.1. Kullanım (use case) çizeneği', 2)
p('Uygulamanın kullanım ve test süreçleri Şekil 1\'de gösterilmiştir. Kullanıcı önce galeri erişim izni verir. '
  'Ardından Türkçe bir sorgu yazarak ya da galerisinde sık geçen etiketlerden birini seçerek arama yapar. '
  'Sorgudaki zaman ifadeleri sonuçları tarihe göre süzer. Kullanıcı bulunan fotoğrafı büyütüp tarih ve etiket '
  'bilgilerini görebilir. Önizlemedeki bir fotoğrafa benzeyen fotoğrafları da listeleyebilir. Fotoğrafların indekslenmesi kendiliğinden başlar ve bildirimden izlenebilir. Kullanıcı '
  'isterse bu işlemi duraklatabilir. Duraklatma kalıcıdır. Kullanıcı devam ettirene kadar yeni fotoğraflar da '
  'kendiliğinden işlenmez. Galeriye yeni fotoğraf eklendiğinde Android sistemi uygulama kapalı olsa bile '
  'indekslemeyi başlatır [15], [16]. Geliştirici ise modelleri hazırlar ve test deneylerini çalıştırır.')
p('Kullanıcı yalnızca bazı fotoğraflara izin verdiğinde arama bu fotoğraflarla sınırlı kalır. İzin geri '
  'alındığında ekrandaki sonuçlar temizlenir [15].')
figure(use_cases(), 'Galeride Ara kullanım çizeneği', 0.72)

heading('1.2.2. Yazılım bileşen (component) çizeneği', 2)
p('Uygulama iki modülden oluşur. app modülü Android\'e özgü kodları içerir. core modülü ise arama mantığını '
  'içerir ve Android\'den bağımsız olarak test edilebilir. Bileşenler ve kullanılan teknolojiler Şekil 2\'de '
  'gösterilmiştir. Ekranlar Android\'in arayüz kütüphanesi Jetpack Compose ile yazılmıştır. Fotoğraflara '
  'Android\'in galeri servisi MediaStore üzerinden erişilir [15]. Vektörler, etiketler ve tarih bilgileri '
  'telefondaki SQLite veritabanında saklanır. Veritabanına erişim için Room kütüphanesi kullanılır [17]. '
  'İndeksleme, uygulama kapalıyken de iş yürütebilen WorkManager ile arka planda yapılır [16]. Modeller ONNX '
  'Runtime ile çalıştırılır [9].')
figure(component_diagram(), 'Yazılım bileşen çizeneği (oklar kullanan bileşenden kullanılan bileşene yöneliktir)', 0.78)
p('İndekslemede yeni ya da değişmiş fotoğrafların vektörü ve en olası beş Türkçe etiketi veritabanına yazılır. '
  'Aramada önce zaman ifadesi ayrılır, sonra metin kodlayıcısı sorgunun vektörünü üretir ve bellekteki indeks bu '
  'vektöre göre sıralanır.')

# ---------------------------------------------------------------- 2. originality

heading('2. Özgünlük', 0)
heading('2.1. Çözüm için geliştirilen yöntemler ve özgünlüğe katkısı', 1)
p('Projenin özgün yönü hazır modellerin Türkçeye uyarlanmış bir indeks ve tamamen çevrimdışı çalışan bir arama '
  'ile birleştirilmesidir. Ödevde belirtilen iki özgünlük ölçütü aşağıda açıklanmıştır.')
p('<i>(a) Fotoğrafların önceden analiz edilerek Türkçe istemlerle eşleştirilebilen bir indeks '
  'oluşturulması.</i> Her fotoğraf yalnızca bir kez incelenir. İnceleme sonunda veritabanına üç bilgi yazılır. '
  'Bunlar fotoğrafın 512 sayılık vektörü, 260 Türkçe kavram arasından en olası beş etiket ve çekim tarihidir. '
  'Etiketler Türkçe ek kuralları sayesinde sorgudaki sözcüklerle eşleşir. Vektör ise sözlükte bulunmayan serbest '
  'anlatımları karşılar. Değişmeyen fotoğraflar tekrar incelenmez.')
p('<i>(b) Arama sırasında ML Kit gibi araçların dinamik kullanımına ihtiyaç duyulmaması.</i> Arama sırasında '
  'fotoğraflar yeniden incelenmez ve görsel model hiç yüklenmez. ML Kit gibi bir araç ya da internet servisi de '
  'kullanılmaz. Yalnızca yazılan Türkçe sorgu telefonda vektöre dönüştürülür. Redmi Note 7 telefonda yapılan '
  'deneyde 45 sorgu boyunca görsel modelin hiç çalışmadığı ölçülmüştür [13]. "Dün" ya da "geçen ay" gibi '
  'yalnızca tarih içeren sorgular ise hiçbir model çalıştırılmadan yanıtlanır. Benzer fotoğraf araması da '
  'aşağıda açıklandığı gibi hiçbir model çalıştırmaz.')
p('Bu iki ölçütün yanında projeye özgünlük katan başka yöntemler de geliştirilmiştir. Bunların başında '
  '<i>benzer fotoğrafları bulma</i> özelliği gelir. Önizlemedeki "Benzerlerini bul" düğmesi, o fotoğrafın '
  'kayıtlı vektörünü sorgu olarak kullanır. Bu nedenle hiçbir model çalışmaz. Sonuçlar Redmi Note 7 telefonda '
  'ortanca ' + ms(cur['similar_ui_visible_ms']['p50']) + ' içinde ekrana gelmiştir. Özelliği ölçmek için aynı sorguda açıkça ilgili (2 puan) sayılan iki '
  'fotoğraf birbirine benzer kabul edilmiştir. Bu ölçüyle 76 fotoğrafın %' + pct(similar['top5']['hit'], 0) + '\'inde ilk 5 sonuç '
  'arasında en az bir benzer fotoğraf bulunmuştur. Rastgele seçimde bu oran %' + pct(similar['random_hit5'], 0) + '\'dir. Ekranda '
  'ortalama ' + num(similar['cutoffs']['0.08']['mean_shown']) + ' sonuç gösterilmiş ve hiçbir fotoğrafta liste boş kalmamıştır.')
p('"Geçen yaz deniz" gibi bir sorguda "geçen yaz" tarih süzgecine, "deniz" ise içerik aramasına ayrılır. '
  'Fotoğraflar ve vektörleri telefondan dışarı çıkmaz. Seçimden çıkarılan fotoğrafların vektörleri silinmez, bu '
  'fotoğraflar yeniden seçildiğinde tekrar incelenmez. Son olarak '
  'hazırlanan Türkçe değerlendirme verisi (45 sorgu ve 9.000 puanlı çift) proje deposunda paylaşılmıştır [13]. '
  'Böylece başka yöntemler de aynı veriyle karşılaştırılabilir.')
p('Arama süresi fotoğraf sayısıyla doğru orantılı artar. 200 fotoğraflık indeks 0,4 MB yer kaplar. On binlerce '
  'fotoğraflık galeriler için daha hızlı arama yöntemleri ayrıca denenmelidir.')

# ---------------------------------------------------------------- 3. calendar

heading('3. Proje takvimi', 0)
heading('3.1. Kilometre taşları ve tarihleri', 1)
p('Projenin kilometre taşları Tablo 8\'de verilmiştir. Tamamlanan adımların tarihleri proje deposundaki '
  'kayıtlardan alınmıştır [13]. Proje 20 Aralık 2026 tarihinde raporuyla birlikte teslim edilmiştir.')
table('Proje kilometre taşları', [
    ['Tarih', 'Kilometre taşı', 'Durum'],
    ['23 Ekim 2026', 'Proje konusunun incelenmesi ve literatür taraması', 'Tamamlandı'],
    ['26 Ekim 2026', 'Uygulama iskeleti, galeri izinleri ve arayüz', 'Tamamlandı'],
    ['23 Kasım 2026', 'Model seçimi ve kodlayıcıların telefonda doğrulanması', 'Tamamlandı'],
    ['4–5 Aralık 2026', 'Fotoğrafların arka planda indekslenmesi ve erişim izinleri', 'Tamamlandı'],
    ['7–8 Aralık 2026', 'Test verisinin hazırlanması, Türkçe arama ekranı ve telefon ölçümleri', 'Tamamlandı'],
    ['18 Aralık 2026', 'Türkçe etiket desteği, tarih sorguları ve hız iyileştirmeleri', 'Tamamlandı'],
    ['19–20 Aralık 2026', 'Benzer fotoğraf araması, kısa sorgu iyileştirmesi, kalıcı duraklatma, telefon ölçümleri ve rapor', 'Tamamlandı'],
    ['20 Aralık 2026', 'Proje ve raporun teslimi', 'Tamamlandı'],
], [W * 0.22, W * 0.60, W * 0.18], keep=False)

# ---------------------------------------------------------------- 4. references

heading('4. Referanslar', 0)
access = 'Erişim: 18 Aralık 2026.'
access2 = 'Erişim: 20 Aralık 2026.'
references = [
    'A. Radford vd., "Learning transferable visual models from natural language supervision," <i>Proc. 38th Int. Conf. on Machine Learning (ICML)</i>, 2021, ss. 8748–8763.',
    'N. Reimers ve I. Gurevych, "Making monolingual sentence embeddings multilingual using knowledge distillation," <i>Proc. Conf. on Empirical Methods in Natural Language Processing (EMNLP)</i>, 2020, ss. 4512–4525.',
    f'Sentence Transformers, "clip-ViT-B-32-multilingual-v1," Hugging Face model kartı. [Çevrimiçi]. https://huggingface.co/sentence-transformers/clip-ViT-B-32-multilingual-v1. {access}',
    f'Sentence Transformers, "clip-ViT-B-32," Hugging Face model kartı. [Çevrimiçi]. https://huggingface.co/sentence-transformers/clip-ViT-B-32. {access}',
    f'greyovo, "PicQuery: Search your local pictures with natural language," GitHub deposu. [Çevrimiçi]. https://github.com/greyovo/PicQuery. {access}',
    f'Google, "Image labeling," ML Kit belgeleri. [Çevrimiçi]. https://developers.google.com/ml-kit/vision/image-labeling. {access2}',
    'J. Li, D. Li, C. Xiong ve S. Hoi, "BLIP: Bootstrapping language-image pre-training for unified vision-language understanding and generation," <i>Proc. 39th Int. Conf. on Machine Learning (ICML)</i>, 2022, ss. 12888–12900.',
    'P. K. A. Vasu, H. Pouransari, F. Faghri, R. Vemulapalli ve O. Tuzel, "MobileCLIP: Fast image-text models through multi-modal reinforced training," <i>Proc. IEEE/CVF Conf. on Computer Vision and Pattern Recognition (CVPR)</i>, 2024, ss. 15963–15974.',
    f'ONNX Runtime, "Mobile tutorials: Android." [Çevrimiçi]. https://onnxruntime.ai/docs/tutorials/mobile/. {access}',
    'K. Oflazer, "Two-level description of Turkish morphology," <i>Literary and Linguistic Computing</i>, c. 9, sy. 2, ss. 137–148, 1994.',
    'A. V. Thapliyal, J. Pont-Tuset, X. Chen ve R. Soricut, "Crossmodal-3600: A massively multilingual multimodal evaluation dataset," <i>Proc. Conf. on Empirical Methods in Natural Language Processing (EMNLP)</i>, 2022.',
    'M. E. Ünal, B. Çıtamak, S. Yağcıoğlu, A. Erdem, E. Erdem, N. İkizler Cinbiş ve R. Çakıcı, "TasvirEt: Görüntülerden otomatik Türkçe açıklama oluşturma için bir denektaşı veri kümesi," <i>24. Sinyal İşleme ve İletişim Uygulamaları Kurultayı (SIU)</i>, Zonguldak, 2016, ss. 1977–1980.',
    f'Ö. Teber, "Galeride Ara: Kaynak kod ve deney kayıtları," GitHub deposu, 2026. [Çevrimiçi]. https://github.com/ozkanteberr/galeride-ara. {access2}',
    'K. Järvelin ve J. Kekäläinen, "Cumulated gain-based evaluation of IR techniques," <i>ACM Transactions on Information Systems</i>, c. 20, sy. 4, ss. 422–446, 2002.',
    f'Android Developers, "Access media files from shared storage." [Çevrimiçi]. https://developer.android.com/training/data-storage/shared/media. {access}',
    f'Android Developers, "Support for long-running workers." [Çevrimiçi]. https://developer.android.com/develop/background-work/background-tasks/persistent/how-to/long-running. {access}',
    f'Android Developers, "Save data in a local database using Room." [Çevrimiçi]. https://developer.android.com/training/data-storage/room. {access}',
]
for index, text in enumerate(references, 1):
    story.append(Paragraph(f'[{index}]&nbsp;&nbsp;{text}', reference))


def page(canvas, document):
    # The template numbers every page, the cover included.
    canvas.saveState()
    canvas.setFont('TNR', 12)
    canvas.drawCentredString(A4[0] / 2, 1.3 * cm, str(document.page))
    canvas.restoreState()


args.output.parent.mkdir(parents=True, exist_ok=True)
document = ReportTemplate(str(args.output), pagesize=A4, leftMargin=MARGIN, rightMargin=MARGIN, topMargin=MARGIN,
                          bottomMargin=MARGIN, title='Türkçe İstem Kullanarak Galeride Fotoğraf Arama - Ön Rapor',
                          author='Özkan TEBER', subject='Mobil Programlama Dersi Dönem Projesi Ön Raporu')
document.multiBuild(story, onFirstPage=page, onLaterPages=page)
print(args.output, 'pages:', document.page)
