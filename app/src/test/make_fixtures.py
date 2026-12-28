"""Makes the test files with well-known libraries, so the readers are checked against files Lens did not write itself."""
import sys, os, io, tarfile, zipfile, datetime
from PIL import Image
import numpy as np, openpyxl, docx, pptx, py7zr
from psd_tools import PSDImage
from odf.opendocument import OpenDocumentSpreadsheet, OpenDocumentText
from odf import table, text
o = sys.argv[1]; p = lambda n: os.path.join(o, n)
# Smooth gradient plus noise, 100x70; the four corners are checked in the tests.
rng = np.random.default_rng(1); a = np.zeros((70, 100, 3), np.uint8)
a[..., 0] = np.arange(100) * 2; a[..., 1] = (np.arange(70) * 3)[:, None]; a[..., 2] = rng.integers(0, 255, (70, 100))
im = Image.fromarray(a); open(p('ref.rgb'), 'wb').write(im.tobytes())
for n, c in dict(raw='raw', lzw='tiff_lzw', deflate='tiff_adobe_deflate', pack='packbits').items(): im.save(p(f't_{n}.tif'), compression=c)
im.save(p('t_pred.tif'), compression='tiff_lzw', tiffinfo={317: 2})
im.convert('L').save(p('t_gray.tif')); im.convert('1').save(p('t_bw.tif')); im.quantize(64).save(p('t_pal.tif')); open(p('t_pal_ref.rgb'), 'wb').write(im.quantize(64).convert('RGB').tobytes())
big = Image.fromarray(np.tile(a, (9, 9, 1))); big.save(p('t_big.tif'), compression='tiff_lzw')
PSDImage.frompil(im).save(p('a.psd'))
PSDImage.frompil(im.convert('L')).save(p('gray.psd'))
im.save(p('blob.jpg'), quality=90); im.save(p('x.png'))
open(p('mystery.xyz'), 'wb').write(b'\x00\xffJUNK\x89PNG' * 9000 + open(p('x.png'), 'rb').read() + b'\x00' * 500)
open(p('mystery2.xyz'), 'wb').write(b'\x01\x02\x00' * 30000 + open(p('blob.jpg'), 'rb').read() + b'\x00' * 500)
w = openpyxl.Workbook(); s = w.active; s.title = 'Sales'
s.append(['Name', 'Date', 'Total', 'Ok']); s.append(['كتاب', datetime.date(2026, 3, 1), 0.1 + 0.2, True]); s['F5'] = 'far'; s['A6'] = datetime.datetime(2026, 12, 28, 14, 30)
w.create_sheet('Second')['A1'] = 7; w.save(p('a.xlsx'))
d = docx.Document(); d.add_heading('Big title', 1); q = d.add_paragraph('Plain <b> & '); q.add_run('bold').bold = True; d.add_paragraph('مرحبا بالعالم')
t = d.add_table(1, 2); t.cell(0, 0).text = 'left'; t.cell(0, 1).text = 'right'; d.add_picture(p('x.png')); d.save(p('a.docx'))
pr = pptx.Presentation(); s = pr.slides.add_slide(pr.slide_layouts[1]); s.shapes.title.text = 'Slide one'; s.placeholders[1].text = 'Body text'; s.shapes.add_picture(p('x.png'), 0, 0)
for i in range(2, 12): pr.slides.add_slide(pr.slide_layouts[5]).shapes.title.text = f'Slide {i}'
pr.save(p('a.pptx'))
od = OpenDocumentSpreadsheet(); tb = table.Table(name='Ods')
for r in (['a', 'b'], ['1', 'مرحبا']):
    tr = table.TableRow(); tb.addElement(tr)
    for v in r: c = table.TableCell(); c.addElement(text.P(text=v)); tr.addElement(c)
e = table.TableRow(numberrowsrepeated=1048574); e.addElement(table.TableCell(numbercolumnsrepeated=16384)); tb.addElement(e)
od.spreadsheet.addElement(tb); od.save(p('a.ods'))
ot = OpenDocumentText(); ot.text.addElement(text.H(outlinelevel=1, text='Odt title')); ot.text.addElement(text.P(text='Odt & text')); ot.save(p('a.odt'))
open(p('in.txt'), 'w').write('hello inside')
with tarfile.open(p('a.tar.gz'), 'w:gz') as z: z.add(p('in.txt'), 'dir/in.txt')
with tarfile.open(p('a.tar.xz'), 'w:xz') as z: z.add(p('in.txt'), 'dir/in.txt')
with py7zr.SevenZipFile(p('a.7z'), 'w') as z: z.write(p('in.txt'), 'dir/in.txt')
with zipfile.ZipFile(p('a.zip'), 'w', zipfile.ZIP_DEFLATED) as z: z.write(p('in.txt'), 'dir/in.txt'); z.writestr('ملف.txt', 'x')
import gzip; gzip.open(p('one.log.gz'), 'wb').write(b'just one')
with zipfile.ZipFile(p('art.procreate'), 'w') as z: z.write(p('x.png'), 'QuickLook/Thumbnail.png'); z.writestr('Document.archive', b'bplist00')
with zipfile.ZipFile(p('a.epub'), 'w') as z:
    z.writestr('mimetype', 'application/epub+zip')
    z.writestr('META-INF/container.xml', '<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/c.opf"/></rootfiles></container>')
    z.writestr('OEBPS/c.opf', '<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="b" href="text/two.xhtml"/><item id="a" href="text/one%20x.xhtml"/></manifest><spine><itemref idref="a"/><itemref idref="b"/></spine></package>')
    z.writestr('OEBPS/text/one x.xhtml', '<html/>'); z.writestr('OEBPS/text/two.xhtml', '<html/>')
open(p('ar1256.txt'), 'wb').write('هذا نص عربي قديم\nسطر ثان'.encode('cp1256')); open(p('latin.txt'), 'wb').write('café déjà vu'.encode('cp1252'))

import xlwt, struct, shutil, glob
for f in glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'samples', '*')): shutil.copy(f, o)
wb = xlwt.Workbook(encoding='utf-8'); s = wb.add_sheet('ورقة'); d = xlwt.easyxf(num_format_str='YYYY-MM-DD')
s.write(0, 0, 'كتاب'); s.write(0, 1, 1.5); s.write(0, 2, 42); s.write(0, 3, True); s.write(1, 0, datetime.date(2026, 3, 1), d); s.write(1, 1, xlwt.Formula('B1*2'))
for i in range(3000): s.write(i + 2, 0, ('long text number ' if i % 2 else 'نص طويل رقم ') + str(i))  # spills over many records
wb.save(p('new.xls'))
tri = [(0, 0, 0), (10, 0, 0), (0, 20, 0)], [(0, 0, 0), (0, 20, 0), (0, 0, 30)]
open(p('bin.stl'), 'wb').write(b'solid trap'.ljust(80) + struct.pack('<I', 2) + b''.join(struct.pack('<12fH', 0, 0, 1, *t[0], *t[1], *t[2], 0) for t in tri))
open(p('text.stl'), 'w').write('solid a\n' + ''.join('facet normal 0 0 1\n outer loop\n' + ''.join('  vertex %g %g %e\n' % v for v in t) + ' endloop\nendfacet\n' for t in tri) + 'endsolid a\n')
open(p('a.obj'), 'w').write('# x\nv 0 0 0\nv 10 0 0\nv 10 20 0\nv 0 20 30\nf 1/1/1 2/2/2 3/3/3 4/4/4\nf -4 -3 -2\n')
with zipfile.ZipFile(p('a.3mf'), 'w') as z: z.writestr('3D/3dmodel.model', '<?xml version="1.0"?><model unit="millimeter" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources><object id="1" type="model"><mesh><vertices><vertex x="0" y="0" z="0"/><vertex x="1" y="0" z="0"/><vertex x="0" y="2" z="3"/></vertices><triangles><triangle v1="0" v2="1" v3="2"/></triangles></mesh></object><object id="2"><components><component objectid="1" transform="1 0 0 0 1 0 0 0 1 5 0 0"/><component objectid="1"/></components></object></resources><build><item objectid="2" transform="2 0 0 0 2 0 0 0 2 0 0 100"/></build></model>')
from reportlab.pdfgen import canvas
for name, n in (('three.pdf', 3), ('two.pdf', 2)):
    c = canvas.Canvas(p(name), pagesize=(300, 400))
    for i in range(n): c.drawString(50, 300, f'{name} page {i + 1} Findable Word'); c.showPage()
    c.save()
ex = Image.Exif(); ex[0x010F] = 'TestCam'; g = ex.get_ifd(0x8825); g[1] = 'N'; g[2] = (33.0, 53.0, 0.0); g[3] = 'E'; g[4] = (35.0, 30.0, 0.0); im.save(p('gps.jpg'), exif=ex, quality=95)
