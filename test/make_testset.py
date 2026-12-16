"""Builds the Optimize test set (2.6): real books plus three store-style books made from real text and pictures.

    python3 make_testset.py /tmp/books

Real books: Standard Ebooks sources (fetched file by file from raw.githubusercontent.com, zipped as EPUB),
IDPF epub3-samples release files. Made books use Standard Ebooks text and the paintings Standard Ebooks
keeps as cover sources, built the way store and converter EPUBs usually are:

- store-novel.epub: Calibre-style EPUB 2 (split files, span soup, pt font sizes, two embedded fonts of which
  one is never used, a 2635x3400 q95 cover, a photo saved as PNG, a JPEG full of camera metadata,
  site watermarks, copyright and "Also by" pages).
- illustrated.epub: EPUB 3 with eight pictures in mixed formats (photo PNGs, q95 JPEGs under 300 KB,
  a transparent black-line diagram, an SVG line drawing).
- word-conversion.epub: Word "Save as HTML" style EPUB 2 with markup that isn't valid XHTML
  (unclosed <p>, <br>, unquoted attributes, a bare &, mso styles, <o:p>).
"""
import io, os, re, sys, html, zipfile, urllib.request, random
from PIL import Image, ImageDraw

OUT = sys.argv[1] if len(sys.argv) > 1 else '/tmp/books'
CACHE = os.path.join(OUT, '.cache')
os.makedirs(CACHE, exist_ok=True)
RAW = 'https://raw.githubusercontent.com/standardebooks/'
IDPF = 'https://github.com/IDPF/epub3-samples/releases/download/20230704/'

def fetch(url):
    p = os.path.join(CACHE, re.sub(r'[^\w.-]+', '_', url)[-150:])
    if not os.path.exists(p):
        with urllib.request.urlopen(url) as r: data = r.read()
        open(p, 'wb').write(data)
    return open(p, 'rb').read()

def se_book(repo, out):
    base = RAW + repo + '/master/src/'
    opf = fetch(base + 'epub/content.opf').decode()
    z = zipfile.ZipFile(out, 'w')
    z.writestr(zipfile.ZipInfo('mimetype'), 'application/epub+zip')
    z.writestr('META-INF/container.xml', fetch(base + 'META-INF/container.xml'), zipfile.ZIP_DEFLATED)
    z.writestr('epub/content.opf', opf, zipfile.ZIP_DEFLATED)
    for h in re.findall(r'<item [^>]*href="([^"]+)"', opf):
        z.writestr('epub/' + h, fetch(base + 'epub/' + h), zipfile.ZIP_DEFLATED)
    z.close()

def se_paras(repo, files):
    base = RAW + repo + '/master/src/epub/text/'
    out = []
    for f in files:
        t = fetch(base + f).decode()
        title = re.search(r'<h2[^>]*>(.*?)</h2>', t, re.S)
        ps = [html.unescape(re.sub(r'<[^>]+>', '', p)).strip() for p in re.findall(r'<p\b[^>]*>(.*?)</p>', t, re.S)]
        out.append((html.unescape(re.sub(r'<[^>]+>', '', title.group(1))).strip() if title else f, [p for p in ps if p]))
    return out

def painting(repo):
    return Image.open(io.BytesIO(fetch(RAW + repo + '/master/images/cover.source.jpg'))).convert('RGB')

def jpeg(im, q, exif=False):
    b = io.BytesIO()
    if exif:
        # what a camera or Photoshop leaves behind: EXIF with a thumbnail, XMP, a comment
        thumb = io.BytesIO(); im.copy().resize((320, 240)).save(thumb, 'JPEG', quality=90)
        ex = Image.Exif(); ex[0x010f] = 'Canon'; ex[0x0110] = 'Canon EOS 5D Mark IV'; ex[0x0131] = 'Adobe Photoshop 25.0 (Macintosh)'
        im.save(b, 'JPEG', quality=q, exif=ex.tobytes() + b'\x00' * 20000, comment=b'Created with Adobe Photoshop ' * 400)
        data = b.getvalue()
        xmp = b'http://ns.adobe.com/xap/1.0/\x00' + (b'<x:xmpmeta xmlns:x="adobe:ns:meta/">' + b' ' * 40000 + b'</x:xmpmeta>')
        seg = b'\xff\xe1' + (len(xmp) + 2).to_bytes(2, 'big') + xmp
        return data[:2] + seg + data[2:]
    im.save(b, 'JPEG', quality=q)
    return b.getvalue()

def png(im):
    b = io.BytesIO(); im.save(b, 'PNG'); return b.getvalue()

def container(opf):
    return ('<?xml version="1.0"?>\n<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="%s" media-type="application/oebps-package+xml"/></rootfiles></container>' % opf)

def write(out, files):
    z = zipfile.ZipFile(out, 'w')
    z.writestr(zipfile.ZipInfo('mimetype'), 'application/epub+zip')
    for n, d in files:
        z.writestr(n, d, zipfile.ZIP_DEFLATED)
    z.close()

# ------------------------------------------------------------------ store novel
def store_novel(out):
    chs = se_paras('arthur-conan-doyle_the-hound-of-the-baskervilles', ['chapter-%d.xhtml' % i for i in range(1, 8)])
    files = [('META-INF/container.xml', container('OEBPS/content.opf'))]
    man, spine, nav = [], [], []
    def page(name, body, idv=None):
        x = ('<?xml version="1.0" encoding="utf-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Unknown</title>'
             '<link href="stylesheet.css" rel="stylesheet" type="text/css"/><link href="page_styles.css" rel="stylesheet" type="text/css"/>'
             '</head><body class="calibre">' + body + '</body></html>')
        files.append(('OEBPS/' + name, x))
        i = idv or 'id' + str(len(man))
        man.append('<item href="%s" id="%s" media-type="application/xhtml+xml"/>' % (name, i))
        spine.append('<itemref idref="%s"/>' % i)
    page('titlepage.xhtml', '<div class="calibre1"><svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" version="1.1" width="100%" height="100%" viewBox="0 0 2635 3400" preserveAspectRatio="none"><image width="2635" height="3400" xlink:href="cover.jpeg"/></svg></div>', 'titlepage')
    page('index_split_000.html', '<p class="calibre5">The Hound of the Baskervilles</p><p class="calibre6">Copyright &copy; 2019 Classic House Books. All rights reserved. No part of this publication may be reproduced without permission.</p><p class="calibre6">ISBN 978-0-00-000000-0</p><p class="calibre6">OceanofPDF.com</p>')
    for k, (title, ps) in enumerate(chs):
        body = '<h2 class="calibre7" id="ch%d"><span class="calibre8">%s</span></h2>\n' % (k, html.escape(title))
        for j, p in enumerate(ps):
            words = html.escape(p).split(' ')
            spans = ' '.join('<span class="calibre%d">%s</span>' % (9 + (w % 3), ' '.join(words[w * 12:(w + 1) * 12])) for w in range((len(words) + 11) // 12))
            body += '<p class="calibre3">%s</p>\n' % spans.replace('. ', '.&nbsp; ', 1)
            if j == 3 and k == 1: body += '<div class="calibre12"><img alt="" class="calibre13" src="images/00001.png"/></div>\n'
            if j == 5 and k == 4: body += '<div class="calibre12"><img alt="" class="calibre13" src="images/00002.jpg"/></div>\n'
        body += '<p class="calibre6">OceanofPDF.com</p>'
        page('index_split_%03d.html' % (k + 1), body)
        nav.append((title, 'index_split_%03d.html#ch%d' % (k + 1, k)))
    page('index_split_%03d.html' % (len(chs) + 1), '<h2 class="calibre7">Also by Arthur Conan Doyle</h2><p class="calibre3">A Study in Scarlet</p><p class="calibre3">The Sign of the Four</p><p class="calibre3">The Lost World</p><p class="calibre3">Sign up for our newsletter to hear about new releases and special offers!</p>')
    css = ['@font-face { font-family: "Noto Serif"; src: url(fonts/NotoSerif.ttf); }',
           '@font-face { font-family: "Lora"; src: url(fonts/Lora.ttf); }',
           '.calibre { display: block; font-family: "Noto Serif", serif; font-size: 12pt; line-height: 1.2; margin: 0 5pt; padding: 0 }',
           '.calibre1 { display: block; margin: 0; padding: 0 }',
           '.calibre3 { display: block; font-size: 1em; line-height: 1.2; text-indent: 1.5em; margin: 0 }',
           '.calibre5 { display: block; font-size: 24pt; font-weight: bold; text-align: center; margin: 2em 0 }',
           '.calibre6 { display: block; font-size: 9pt; text-align: center; margin: 0.5em 0 }',
           '.calibre7 { display: block; font-size: 18pt; font-weight: bold; text-align: center; page-break-before: always; margin: 1.5em 0 1em }',
           '.calibre8 { font-size: 1em; font-variant: small-caps }', '.calibre9 { font-size: 1em }', '.calibre10 { font-size: 1em }', '.calibre11 { font-size: 1em }',
           '.calibre12 { display: block; text-align: center; margin: 1em 0 }', '.calibre13 { height: auto; width: 100% }']
    for i in range(14, 70):   # converter leftovers no page uses
        css.append('.calibre%d { display: block; font-size: %.4fem; line-height: 1.2; margin: 0 0 %dpt; text-indent: %dpt; color: #000 }' % (i, 0.8 + i / 100, i % 7, i % 5))
    files.append(('OEBPS/stylesheet.css', '\n'.join(css)))
    files.append(('OEBPS/page_styles.css', '@page { margin-bottom: 5pt; margin-top: 5pt }'))
    files.append(('OEBPS/fonts/NotoSerif.ttf', fetch('https://raw.githubusercontent.com/google/fonts/main/ofl/notoserif/NotoSerif%5Bwdth,wght%5D.ttf')))
    files.append(('OEBPS/fonts/Lora.ttf', fetch('https://raw.githubusercontent.com/google/fonts/main/ofl/lora/Lora%5Bwght%5D.ttf')))
    files.append(('OEBPS/cover.jpeg', jpeg(painting('charles-dickens_great-expectations'), 95)))
    files.append(('OEBPS/images/00001.png', png(painting('arthur-conan-doyle_the-hound-of-the-baskervilles'))))
    files.append(('OEBPS/images/00002.jpg', jpeg(painting('bram-stoker_dracula'), 97, exif=True)))
    man += ['<item href="stylesheet.css" id="css" media-type="text/css"/>', '<item href="page_styles.css" id="page_css" media-type="text/css"/>',
            '<item href="fonts/NotoSerif.ttf" id="f1" media-type="application/x-font-truetype"/>', '<item href="fonts/Lora.ttf" id="f2" media-type="application/x-font-truetype"/>',
            '<item href="cover.jpeg" id="cover" media-type="image/jpeg"/>', '<item href="images/00001.png" id="i1" media-type="image/png"/>',
            '<item href="images/00002.jpg" id="i2" media-type="image/jpeg"/>', '<item href="toc.ncx" id="ncx" media-type="application/x-dtbncx+xml"/>']
    opf = ('<?xml version="1.0" encoding="utf-8"?>\n<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="uuid_id" version="2.0">'
           '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">'
           '<dc:title>The Hound of the Baskervilles (OceanofPDF.com)</dc:title><dc:creator opf:role="aut">DOYLE, ARTHUR CONAN</dc:creator>'
           '<dc:identifier id="uuid_id" opf:scheme="uuid">5f1c0f6e-1d1e-4b33-9b55-3f0c8f0a0001</dc:identifier><dc:language>en</dc:language>'
           '<dc:subject>Fiction</dc:subject><dc:subject>Mystery</dc:subject><meta name="cover" content="cover"/></metadata>'
           '<manifest>' + ''.join(man) + '</manifest><spine toc="ncx">' + ''.join(spine) + '</spine>'
           '<guide><reference href="titlepage.xhtml" title="Cover" type="cover"/></guide></package>')
    files.append(('OEBPS/content.opf', opf))
    pts = ''.join('<navPoint id="n%d" playOrder="%d"><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>' % (i, i + 1, html.escape(t.upper()), h) for i, (t, h) in enumerate(nav))
    files.append(('OEBPS/toc.ncx', '<?xml version="1.0" encoding="utf-8"?>\n<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="5f1c0f6e-1d1e-4b33-9b55-3f0c8f0a0001"/></head><docTitle><text>Hound</text></docTitle><navMap>' + pts + '</navMap></ncx>'))
    write(out, files)

# ------------------------------------------------------------------ illustrated
def illustrated(out):
    chs = se_paras('mary-shelley_frankenstein', ['letter-1.xhtml', 'letter-2.xhtml', 'letter-3.xhtml', 'letter-4.xhtml', 'chapter-1.xhtml', 'chapter-2.xhtml', 'chapter-3.xhtml', 'chapter-4.xhtml'])
    pics = []
    for i, repo in enumerate(['emily-bronte_wuthering-heights', 'h-g-wells_the-time-machine', 'oscar-wilde_the-picture-of-dorian-gray', 'fyodor-dostoevsky_crime-and-punishment_constance-garnett',
                              'jane-austen_pride-and-prejudice', 'herman-melville_moby-dick']):
        im = painting(repo)
        if i < 3:   # photos saved as PNG at a size a layout program exports
            im.thumbnail((1400, 1400)); pics.append(('images/fig%d.png' % i, 'image/png', png(im)))
        else:       # high-quality JPEGs that stay under the old 300 KB rule
            im.thumbnail((900, 900)); pics.append(('images/fig%d.jpg' % i, 'image/jpeg', jpeg(im, 95)))
    # a black-line diagram on a transparent background (charts, maps, equations)
    d = Image.new('RGBA', (1200, 800), (0, 0, 0, 0)); g = ImageDraw.Draw(d)
    random.seed(4)
    for k in range(12):
        x = 100 + k * 85; h = random.randint(80, 600)
        g.rectangle([x, 700 - h, x + 50, 700], outline=(20, 20, 20, 255), width=4)
    g.line([80, 700, 1150, 700], fill=(0, 0, 0, 255), width=5); g.line([80, 60, 80, 700], fill=(0, 0, 0, 255), width=5)
    pics.append(('images/chart.png', 'image/png', png(d)))
    svg = fetch(RAW + 'lewis-carroll_alices-adventures-in-wonderland/master/src/epub/images/illustration-6.svg')
    pics.append(('images/drawing.svg', 'image/svg+xml', svg))
    files = [('META-INF/container.xml', container('EPUB/package.opf'))]
    man, spine, toc = [], [], []
    files.append(('EPUB/images/cover.jpg', jpeg(painting('leo-tolstoy_war-and-peace_louise-maude_aylmer-maude').resize((1600, 882)), 92)))
    for k, (title, ps) in enumerate(chs):
        body = '<section epub:type="chapter" id="c%d"><h2>%s</h2>\n' % (k, html.escape(title))
        for j, p in enumerate(ps):
            body += '<p>%s</p>\n' % html.escape(p)
            if j == 2 and k < len(pics):
                body += '<figure><img src="../%s" alt="Figure %d"/><figcaption>Figure %d.</figcaption></figure>\n' % (pics[k][0], k + 1, k + 1)
        name = 'text/ch%02d.xhtml' % k
        files.append(('EPUB/' + name, '<?xml version="1.0" encoding="utf-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>%s</title><link rel="stylesheet" href="../css/book.css"/></head><body>%s</section></body></html>' % (html.escape(title), body)))
        man.append('<item id="ch%d" href="%s" media-type="application/xhtml+xml"/>' % (k, name)); spine.append('<itemref idref="ch%d"/>' % k)
        toc.append('<li><a href="%s">%s</a></li>' % (name, html.escape(title)))
    files.append(('EPUB/nav.xhtml', '<?xml version="1.0" encoding="utf-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head><body><nav epub:type="toc"><h1>Contents</h1><ol>%s</ol></nav></body></html>' % ''.join(toc)))
    files.append(('EPUB/css/book.css', 'body { font-family: Georgia, serif; } figure { margin: 1em 0; text-align: center } img { max-width: 100% } figcaption { font-size: 0.85em; font-style: italic }'))
    for i, (p, t, data) in enumerate(pics):
        files.append(('EPUB/' + p, data)); man.append('<item id="img%d" href="%s" media-type="%s"/>' % (i, p, t))
    man += ['<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>', '<item id="css" href="css/book.css" media-type="text/css"/>',
            '<item id="cover" href="images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>']
    opf = ('<?xml version="1.0" encoding="utf-8"?>\n<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
           '<dc:identifier id="uid">urn:uuid:9b0e7c1e-2a52-4c52-8d36-2d6d8c0a0002</dc:identifier><dc:title>Paintings and Letters</dc:title><dc:creator>Mary Shelley</dc:creator>'
           '<dc:language>en</dc:language><dc:subject>Art</dc:subject><meta property="dcterms:modified">2024-01-01T00:00:00Z</meta></metadata><manifest>' + ''.join(man) + '</manifest><spine>' + ''.join(spine) + '</spine></package>')
    files.append(('EPUB/package.opf', opf))
    write(out, files)

# ------------------------------------------------------------------ word conversion (not valid XHTML)
def word_conversion(out):
    chs = se_paras('mary-shelley_frankenstein', ['chapter-%d.xhtml' % i for i in range(1, 11)])
    files = [('META-INF/container.xml', container('content.opf'))]
    parts = [chs[:5], chs[5:]]
    man, spine, pts = [], [], []
    for n, part in enumerate(parts):
        b = ['<html><head><meta http-equiv=Content-Type content="text/html; charset=utf-8"><title>Frankenstein</title><link rel=stylesheet href="style.css"></head>',
             '<body lang=EN-US style="tab-interval:.5in">', '<div class=WordSection1>']
        for k, (title, ps) in enumerate(part):
            cid = 'chap%d' % (n * 5 + k)
            b.append("<h1 id=%s style='mso-margin-top-alt:auto'><span style='font-size:16.0pt;font-family:\"Garamond\",serif'>%s</span></h1>" % (cid, html.escape(title)))
            for j, p in enumerate(ps):
                t = html.escape(p, quote=False).replace('&amp;', '&')
                if j % 4 == 0:
                    b.append("<P class=MsoNormal style='text-indent:.25in;line-height:150%%'><span style='font-size:12.0pt;line-height:150%%;font-family:\"Garamond\",serif;mso-bidi-font-family:\"Times New Roman\"'>%s<o:p></o:p></span>" % t)
                elif j % 4 == 1:
                    b.append("<p class=MsoNormal><span lang=EN-GB style='font-size:12.0pt'>%s</span></p><br>" % t)
                else:
                    b.append("<p class=MsoNormal>%s&nbsp;</p>" % t)
            pts.append((title, 'part%d.html#%s' % (n, cid)))
        b.append('<p class=MsoNormal>Printed by Smith & Sons, London.<o:p>&nbsp;</o:p></p>')
        b.append('</div></body></html>')
        files.append(('part%d.html' % n, '\n'.join(b)))
        man.append('<item id="p%d" href="part%d.html" media-type="application/xhtml+xml"/>' % (n, n)); spine.append('<itemref idref="p%d"/>' % n)
    files.append(('style.css', 'p.MsoNormal, li.MsoNormal, div.MsoNormal { margin:0in; font-size:12.0pt; font-family:"Garamond",serif; mso-fareast-font-family:"Times New Roman" }\nh1 { font-size:16.0pt; mso-font-kerning:18.0pt }\n@page WordSection1 { size:8.5in 11.0in; margin:1.0in 1.0in 1.0in 1.0in }\ndiv.WordSection1 { page:WordSection1 }'))
    man += ['<item id="css" href="style.css" media-type="text/css"/>', '<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>']
    files.append(('content.opf', '<?xml version="1.0" encoding="utf-8"?>\n<package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>FRANKENSTEIN</dc:title><dc:creator>Shelley, Mary</dc:creator><dc:identifier id="id">frank-word-0003</dc:identifier><dc:language>en</dc:language></metadata><manifest>' + ''.join(man) + '</manifest><spine toc="ncx">' + ''.join(spine) + '</spine></package>'))
    files.append(('toc.ncx', '<?xml version="1.0" encoding="utf-8"?>\n<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head></head><docTitle><text>Frankenstein</text></docTitle><navMap>' + ''.join('<navPoint id="n%d" playOrder="%d"><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>' % (i, i + 1, html.escape(t), h) for i, (t, h) in enumerate(pts)) + '</navMap></ncx>'))
    write(out, files)

if __name__ == '__main__':
    for repo in ['mary-shelley_frankenstein', 'arthur-conan-doyle_the-hound-of-the-baskervilles', 'lewis-carroll_alices-adventures-in-wonderland']:
        se_book(repo, os.path.join(OUT, 'se-' + repo.split('_')[1] + '.epub'))
    for name in ['moby-dick', 'accessible_epub_3', 'childrens-literature', 'cole-voyage-of-life', 'wasteland', 'haruko-html-jpeg']:
        open(os.path.join(OUT, 'idpf-' + name + '.epub'), 'wb').write(fetch(IDPF + name + '.epub'))
    store_novel(os.path.join(OUT, 'store-novel.epub'))
    illustrated(os.path.join(OUT, 'illustrated.epub'))
    word_conversion(os.path.join(OUT, 'word-conversion.epub'))
    for f in sorted(os.listdir(OUT)):
        if f.endswith('.epub'): print('%-48s %9d' % (f, os.path.getsize(os.path.join(OUT, f))))
