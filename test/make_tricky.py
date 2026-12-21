"""Builds odd and broken EPUBs for testing Optimize (Folio 2.9): the books it used to turn away
("Can't optimize"), zips that other tools write, and the quirks of store, Kobo, Windows and PDF-made files.

    python3 make_tricky.py /tmp/books /tmp/tricky

Needs se-frankenstein.epub and idpf-haruko-html-jpeg.epub from make_testset.py in the first folder.
Every book is made from real text (Standard Ebooks' Frankenstein) and real pictures, changed the way
real files are broken. The name says what is odd about it.
"""
import io, os, re, sys, zipfile, random, hashlib, struct, html, uuid
from PIL import Image

SRC = sys.argv[1] if len(sys.argv) > 1 else '/tmp/books'
OUT = sys.argv[2] if len(sys.argv) > 2 else '/tmp/tricky'
os.makedirs(OUT, exist_ok=True)
base = zipfile.ZipFile(os.path.join(SRC, 'se-frankenstein.epub'))
FILES = {i.filename: base.read(i) for i in base.infolist() if not i.is_dir()}
OPF = FILES['epub/content.opf'].decode()
random.seed(7)


def write(name, files, mimetype=True, mimetype_first=True, mimetype_stored=True, compress=zipfile.ZIP_DEFLATED):
    """files: list of (path, bytes or str). Writes OUT/name."""
    z = zipfile.ZipFile(os.path.join(OUT, name), 'w')
    def mt():
        if mimetype:
            z.writestr(zipfile.ZipInfo('mimetype'), b'application/epub+zip', zipfile.ZIP_STORED if mimetype_stored else zipfile.ZIP_DEFLATED)
    if mimetype_first: mt()
    for p, d in files:
        if isinstance(d, str): d = d.encode('utf-8')
        z.writestr(zipfile.ZipInfo(p, date_time=(2020, 1, 1, 0, 0, 0)), d, compress)
    if not mimetype_first: mt()
    z.close()


def frank(changes=None, drop=(), opf=None):
    """Frankenstein's files with some replaced or dropped, as a list."""
    changes = changes or {}
    out = []
    for p, d in FILES.items():
        if p == 'mimetype' or p in drop: continue
        if p == 'epub/content.opf' and opf is not None: d = opf
        out.append((p, changes.get(p, d)))
    for p, d in changes.items():
        if p not in FILES: out.append((p, d))
    return out


def text(p): return FILES[p].decode('utf-8')


CHAPTERS = ['epub/text/chapter-%d.xhtml' % i for i in range(1, 25)]


def paragraphs(p):
    return re.findall(r'<p\b[^>]*>.*?</p>', text(p), re.S)


def jpeg(im, q=92):
    b = io.BytesIO(); im.save(b, 'JPEG', quality=q); return b.getvalue()


def png(im, **kw):
    b = io.BytesIO(); im.save(b, 'PNG', **kw); return b.getvalue()


PAINT = Image.open(io.BytesIO(open(os.path.join(SRC, '.cache', [f for f in os.listdir(os.path.join(SRC, '.cache')) if 'great-expectations' in f and f.endswith('cover.source.jpg')][0]), 'rb').read())).convert('RGB')


def container(opf):
    return ('<?xml version="1.0"?>\n<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
            '<rootfiles><rootfile full-path="%s" media-type="application/oebps-package+xml"/></rootfiles></container>' % opf)


def page(title, body, v3=True, head_extra=''):
    return ('<?xml version="1.0" encoding="utf-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml"%s><head><title>%s</title>%s</head><body>%s</body></html>'
            % (' xmlns:epub="http://www.idpf.org/2007/ops"' if v3 else '', html.escape(title), head_extra, body))


def simple_book(name, pages, v3=True, extra_files=(), extra_items='', meta='', toc=True, spine_extra='', cover=None, fixed=False, mimetype_kw=None, opf_path='OEBPS/content.opf'):
    """pages: list of (file name, title, xhtml). Builds a plain EPUB around them."""
    d = opf_path.rsplit('/', 1)[0] + '/' if '/' in opf_path else ''
    files = [('META-INF/container.xml', container(opf_path))]
    man, spine, nav = [], [], []
    for i, (fn, title, x) in enumerate(pages):
        files.append((d + fn, x))
        man.append('<item id="p%d" href="%s" media-type="application/xhtml+xml"/>' % (i, fn))
        spine.append('<itemref idref="p%d"/>' % i)
        nav.append((title, fn))
    for p, data in extra_files: files.append((d + p, data))
    if cover:
        files.append((d + 'images/cover.jpg', cover))
        man.append('<item id="cover-img" href="images/cover.jpg" media-type="image/jpeg"%s/>' % (' properties="cover-image"' if v3 else ''))
        meta += '<meta name="cover" content="cover-img"/>'
    if toc:
        if v3:
            files.append((d + 'nav.xhtml', page('Contents', '<nav epub:type="toc" id="toc"><h1>Contents</h1><ol>%s</ol></nav>' % ''.join('<li><a href="%s">%s</a></li>' % (h, html.escape(t)) for t, h in nav))))
            man.append('<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>')
        files.append((d + 'toc.ncx', '<?xml version="1.0" encoding="utf-8"?>\n<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="x"/></head><docTitle><text>T</text></docTitle><navMap>%s</navMap></ncx>'
                      % ''.join('<navPoint id="n%d" playOrder="%d"><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>' % (i, i + 1, html.escape(t), h) for i, (t, h) in enumerate(nav))))
        man.append('<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>')
    opf = ('<?xml version="1.0" encoding="utf-8"?>\n<package xmlns="http://www.idpf.org/2007/opf" version="%s" unique-identifier="uid"%s><metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">'
           '<dc:identifier id="uid">urn:uuid:%s</dc:identifier><dc:title>Frankenstein</dc:title><dc:creator>Mary Shelley</dc:creator><dc:language>en</dc:language>%s%s</metadata>'
           '<manifest>%s%s</manifest><spine%s>%s%s</spine></package>') % (
        '3.0' if v3 else '2.0', ' prefix="rendition: http://www.idpf.org/vocab/rendition/#"' if fixed else '', uuid.UUID(int=random.getrandbits(128)),
        '<meta property="dcterms:modified">2024-01-01T00:00:00Z</meta>' if v3 else '', meta, ''.join(man), extra_items, ' toc="ncx"' if toc else '', ''.join(spine), spine_extra)
    files.append((opf_path, opf))
    write(name, files, **(mimetype_kw or {}))


def chapters_as_pages(n=24, v3=True):
    out = []
    for i in range(1, n + 1):
        p = 'epub/text/chapter-%d.xhtml' % i
        title = 'Chapter %d' % i
        out.append(('text/ch%02d.xhtml' % i, title, page(title, '<h2>%s</h2>%s' % (title, ''.join(paragraphs(p))), v3)))
    return out


# ---------------------------------------------------------------- books Optimize used to turn away
def no_contents():
    simple_book('refused-no-contents.epub', chapters_as_pages(), toc=False, cover=jpeg(PAINT.resize((1800, 2700)), 95))


def giant_page():
    body = ''.join('<h2 id="c%d">Chapter %d</h2>%s' % (i, i, ''.join(paragraphs('epub/text/chapter-%d.xhtml' % i))) for i in range(1, 25))
    pics = [('images/plate%d.jpg' % k, jpeg(PAINT.resize((2400, 3200)).rotate(k * 90 % 360 if k % 2 == 0 else 0), 95)) for k in range(3)]
    for k in range(3): body = body.replace('<h2 id="c%d">' % (k * 8 + 2), '<p><img src="images/plate%d.jpg" alt=""/></p><h2 id="c%d">' % (k, k * 8 + 2), 1)
    simple_book('refused-one-giant-page.epub', [('text/book.xhtml', 'Frankenstein', page('Frankenstein', body))],
                extra_files=pics, extra_items=''.join('<item id="pl%d" href="images/plate%d.jpg" media-type="image/jpeg"/>' % (k, k) for k in range(3)))


def missing_page():
    opf = OPF.replace('</manifest>', '<item href="text/afterword.xhtml" id="afterword.xhtml" media-type="application/xhtml+xml"/></manifest>')
    opf = opf.replace('<itemref idref="endnotes.xhtml"', '<itemref idref="afterword.xhtml"/><itemref idref="endnotes.xhtml"')
    write('refused-missing-page.epub', frank(opf=opf))


def fixed_layout():
    hz = zipfile.ZipFile(os.path.join(SRC, 'idpf-haruko-html-jpeg.epub'))
    files = []
    for i in hz.infolist():
        if i.filename == 'mimetype' or i.is_dir(): continue
        d = hz.read(i)
        if i.filename.endswith('.jpg'):
            # a comic at print resolution, saved at q97: what scanning groups and some stores ship
            im = Image.open(io.BytesIO(d)).convert('RGB')
            im = im.resize((im.width * 2, im.height * 2), Image.LANCZOS)
            d = jpeg(im, 97)
        files.append((i.filename, d))
    write('refused-fixed-layout-comic.epub', files)


def pdf_made():
    # every line of text placed at a fixed spot, the way PDF-to-EPUB converters write it
    pages = []
    for i in range(1, 7):
        lines = re.sub(r'<[^>]+>', '', ' '.join(paragraphs('epub/text/chapter-%d.xhtml' % i))).split('. ')
        body = ''.join('<p style="position:absolute;top:%dpx;left:72px;font-size:11pt">%s.</p>' % (60 + 18 * k, html.escape(html.unescape(l))) for k, l in enumerate(lines[:40]))
        body += '<img style="position:absolute;top:0;left:0" src="../images/bg%d.png" alt=""/>' % i
        pages.append(('text/page%02d.xhtml' % i, 'Page %d' % i, page('Page %d' % i, body)))
    bg = png(Image.new('RGB', (1275, 1650), (250, 248, 240)))
    simple_book('refused-pdf-conversion.epub', pages, extra_files=[('images/bg%d.png' % i, bg) for i in range(1, 7)] + [('images/cover.png', png(PAINT.resize((1275, 1650))))],
                extra_items=''.join('<item id="bg%d" href="images/bg%d.png" media-type="image/png"/>' % (i, i) for i in range(1, 7)) + '<item id="cover" href="images/cover.png" media-type="image/png"/>',
                meta='<meta name="cover" content="cover"/>')


def unrepairable():
    # a page the repair can't make whole: an html element inside the body text, a comment that never ends
    ch = text('epub/text/chapter-3.xhtml')
    bad = ch.replace('</p>', '</p><!-- converter note: <p> started here', 1)
    write('refused-broken-page.epub', frank({'epub/text/chapter-3.xhtml': bad}))


def drm():
    enc = ('<?xml version="1.0"?><encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">'
           '<enc:EncryptedData><enc:EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/><enc:CipherData><enc:CipherReference URI="epub/text/chapter-1.xhtml"/></enc:CipherData></enc:EncryptedData></encryption>')
    write('refused-drm.epub', frank({'META-INF/encryption.xml': enc, 'META-INF/rights.xml': '<rights/>'}))


# ---------------------------------------------------------------- zips and paths written by other tools
def zip_quirks():
    write('zip-no-mimetype.epub', frank(), mimetype=False)
    write('zip-mimetype-last-compressed.epub', frank(), mimetype_first=False, mimetype_stored=False)
    # Windows zippers: backslashes in entry names
    files = [(p.replace('/', '\\') if p.startswith('epub/text') else p, d) for p, d in frank()]
    write('zip-backslash-paths.epub', files)
    # streamed zip with data descriptors and directory entries
    out = os.path.join(OUT, 'zip-streamed.epub')
    with zipfile.ZipFile(out, 'w') as z:
        z.writestr(zipfile.ZipInfo('mimetype'), b'application/epub+zip')
        for dname in ['META-INF/', 'epub/', 'epub/text/', 'epub/css/', 'epub/images/']: z.writestr(zipfile.ZipInfo(dname), b'')
        for p, d in frank():
            with z.open(zipfile.ZipInfo(p), 'w', force_zip64=False) as w: w.write(d)
    # everything stored, nothing compressed
    write('zip-all-stored.epub', frank(), compress=zipfile.ZIP_STORED)


def case_mismatch():
    # made on a computer that ignores case: the package says Text/Chapter-1.xhtml, the zip has text/chapter-1.xhtml
    opf = re.sub(r'href="text/([^"]+)"', lambda m: 'href="Text/%s"' % m.group(1).capitalize(), OPF)
    write('paths-case-mismatch.epub', frank(opf=opf))


def spaces_and_unicode():
    ren = {'epub/text/chapter-%d.xhtml' % i: 'epub/text/Chapter %d – Frankenstein.xhtml' % i for i in range(1, 25)}
    opf = OPF
    for o, n in ren.items():
        enc = n.split('/')[-1].replace(' ', '%20').replace('–', '%E2%80%93')
        opf = opf.replace('href="text/%s"' % o.split('/')[-1], 'href="text/%s"' % (enc if int(re.search(r'\d+', o).group()) % 2 else n.split('/')[-1]))
    toc = text('epub/toc.xhtml')
    for o, n in ren.items(): toc = toc.replace('href="text/%s"' % o.split('/')[-1], 'href="text/%s"' % n.split('/')[-1].replace(' ', '%20').replace('–', '%E2%80%93'))
    files = [(ren.get(p, p), d) for p, d in frank({'epub/toc.xhtml': toc}, opf=opf)]
    write('paths-spaces-unicode.epub', files)


def no_container():
    write('zip-no-container.epub', frank(drop=('META-INF/container.xml',)))


# ---------------------------------------------------------------- text encodings
def encodings():
    ch = {}
    for i, p in enumerate(CHAPTERS[:6]):
        t = text(p)
        if i == 0:   # UTF-16 with a BOM
            ch[p] = '\ufeff'.encode('utf-16-le') + t.replace('encoding="utf-8"', 'encoding="utf-16"').encode('utf-16-le')
        elif i == 1:   # declared windows-1252, written in it
            ch[p] = t.replace('encoding="utf-8"', 'encoding="windows-1252"').encode('cp1252', 'xmlcharrefreplace')
        elif i == 2:   # windows-1252 bytes with no declaration at all (shows as garbage)
            ch[p] = re.sub(r'^<\?xml[^>]*\?>\s*', '', t).encode('cp1252', 'xmlcharrefreplace')
        elif i == 3:   # UTF-8 with a BOM
            ch[p] = b'\xef\xbb\xbf' + t.encode('utf-8')
        elif i == 4:   # HTML-only entities with an XHTML 1.1 DOCTYPE
            ch[p] = t.replace('<html', '<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">\n<html', 1).replace('’', '&rsquo;').replace('—', '&mdash;').replace(' I ', '&nbsp;I&nbsp;').encode('utf-8')
        else:   # latin-1 declared as ISO-8859-1
            ch[p] = t.replace('encoding="utf-8"', 'encoding="ISO-8859-1"').encode('latin-1', 'xmlcharrefreplace')
    write('text-encodings.epub', frank(ch))


# ---------------------------------------------------------------- store, Kobo and converter quirks
def kobo():
    # Kobo's kepub: every sentence wrapped in <span class="koboSpan" id="kobo.N.M">, plus its scripts and styles
    ch = {}
    for p in CHAPTERS:
        t = text(p)
        k = [0]
        def para(m):
            k[0] += 1
            n = [0]
            def sent(s):
                n[0] += 1
                return '<span class="koboSpan" id="kobo.%d.%d">%s</span>' % (k[0], n[0], s.group(0))
            # sentences in the text between tags only (never inside a tag)
            parts = re.split(r'(<[^>]+>)', m.group(2))
            inner = ''.join(x if x.startswith('<') else re.sub(r'[^.!?]+[.!?]+\s*', sent, x) for x in parts)
            return m.group(1) + inner + '</p>'
        t = re.sub(r'(<p\b[^>]*>)(.*?)</p>', para, t, flags=re.S)
        t = t.replace('<body', '<body><div id="book-columns"><div id="book-inner">', 1) if False else t
        t = t.replace('</head>', '<style type="text/css">div#book-inner { margin-top: 0; margin-bottom: 0; }</style><script type="text/javascript" src="../js/kobo.js"></script></head>')
        ch[p] = t
    ch['epub/js/kobo.js'] = 'var KOBO_TAG = { koboSpan: "koboSpan" };'
    opf = OPF.replace('</manifest>', '<item href="js/kobo.js" id="kobo.js" media-type="application/javascript"/></manifest>')
    write('store-kobo-kepub.epub', frank(ch, opf=opf))


def indesign_fonts():
    # an InDesign-style retail book: px sizes, CharOverride spans, two obfuscated fonts (IDPF algorithm), page-list
    uid = 'urn:uuid:0c9f4e2a-6c3d-4b1e-9f2a-1d2e3f4a5b6c'
    key = hashlib.sha1(re.sub(r'[\x20\x09\x0d\x0a]', '', uid).encode()).digest()
    def obf(data):
        d = bytearray(data)
        for i in range(min(1040, len(d))): d[i] ^= key[i % 20]
        return bytes(d)
    cache = os.path.join(SRC, '.cache')
    noto = [f for f in os.listdir(cache) if 'notoserif' in f.lower()]
    lora = [f for f in os.listdir(cache) if 'lora' in f.lower()]
    f1 = open(os.path.join(cache, noto[0]), 'rb').read()
    f2 = open(os.path.join(cache, lora[0]), 'rb').read()
    pages = []
    for i in range(1, 11):
        ps = paragraphs('epub/text/chapter-%d.xhtml' % i)
        body = '<div class="_idGenObjectStyleOverride-1"><h2 class="Chapter-Head"><span class="CharOverride-1">CHAPTER %d</span></h2>' % i
        for j, p in enumerate(ps):
            inner = re.sub(r'^<p\b[^>]*>|</p>$', '', p)
            body += '<p class="%s"><span class="CharOverride-%d">%s</span></p>' % ('Body-Text_First' if j == 0 else 'Body-Text', 2 + j % 2, inner)
        body += '</div>'
        pages.append(('Text/chapter%02d.xhtml' % i, 'Chapter %d' % i, page('Frankenstein', body, head_extra='<link href="../Styles/idGeneratedStyles.css" rel="stylesheet" type="text/css"/>')))
    css = ('@font-face { font-family: "Minion Pro"; font-style: normal; font-weight: normal; src: url("../Fonts/MinionPro-Regular.otf"); }\n'
           '@font-face { font-family: "Myriad Pro"; font-style: normal; font-weight: bold; src: url("../Fonts/MyriadPro-Bold.otf"); }\n'
           'p.Body-Text { color:#000000; font-family:"Minion Pro", serif; font-size:13px; font-style:normal; font-weight:normal; line-height:1.385; margin:0; text-align:justify; text-indent:20px; }\n'
           'p.Body-Text_First { color:#000000; font-family:"Minion Pro", serif; font-size:13px; line-height:1.385; margin:0; text-align:justify; text-indent:0px; }\n'
           'h2.Chapter-Head { font-family:"Myriad Pro", sans-serif; font-size:24px; font-weight:bold; margin:36px 0 18px; text-align:center; }\n'
           'span.CharOverride-1 { font-family:"Myriad Pro", sans-serif; font-weight:bold; letter-spacing:0.1em; }\n'
           'span.CharOverride-2 { font-size:13px; }\nspan.CharOverride-3 { font-size:13px; }\n'
           'div._idGenObjectStyleOverride-1 { border-width:0px; }\n')
    enc = ('<?xml version="1.0" encoding="UTF-8"?><encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container" xmlns:enc="http://www.w3.org/2001/04/xmlenc#">'
           + ''.join('<enc:EncryptedData><enc:EncryptionMethod Algorithm="http://www.idpf.org/2008/embedding"/><enc:CipherData><enc:CipherReference URI="OEBPS/Fonts/%s"/></enc:CipherData></enc:EncryptedData>' % f
                     for f in ('MinionPro-Regular.otf', 'MyriadPro-Bold.otf')) + '</encryption>')
    files = [('META-INF/container.xml', container('OEBPS/content.opf')), ('META-INF/encryption.xml', enc)]
    man, spine = [], []
    for k, (fn, t, x) in enumerate(pages):
        files.append(('OEBPS/' + fn, x)); man.append('<item id="c%d" href="%s" media-type="application/xhtml+xml"/>' % (k, fn)); spine.append('<itemref idref="c%d"/>' % k)
    files += [('OEBPS/Styles/idGeneratedStyles.css', css), ('OEBPS/Fonts/MinionPro-Regular.otf', obf(f1)), ('OEBPS/Fonts/MyriadPro-Bold.otf', obf(f2)),
              ('OEBPS/Images/cover.jpg', jpeg(PAINT.resize((1400, 2100)), 90))]
    files.append(('OEBPS/toc.xhtml', page('Contents', '<nav epub:type="toc"><ol>%s</ol></nav><nav epub:type="landmarks" hidden=""><ol><li><a epub:type="bodymatter" href="Text/chapter01.xhtml">Start</a></li></ol></nav>' % ''.join('<li><a href="%s">%s</a></li>' % (fn, t) for fn, t, x in pages))))
    man += ['<item id="css" href="Styles/idGeneratedStyles.css" media-type="text/css"/>', '<item id="f1" href="Fonts/MinionPro-Regular.otf" media-type="application/vnd.ms-opentype"/>',
            '<item id="f2" href="Fonts/MyriadPro-Bold.otf" media-type="application/vnd.ms-opentype"/>', '<item id="cover" href="Images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>',
            '<item id="toc" href="toc.xhtml" media-type="application/xhtml+xml" properties="nav"/>']
    files.append(('OEBPS/content.opf', '<?xml version="1.0" encoding="UTF-8"?>\n<package version="3.0" xmlns="http://www.idpf.org/2007/opf" unique-identifier="bookid"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
                  '<dc:identifier id="bookid">%s</dc:identifier><dc:title>Frankenstein</dc:title><dc:creator>Mary Shelley</dc:creator><dc:language>en-US</dc:language><meta property="dcterms:modified">2024-01-01T00:00:00Z</meta><meta name="cover" content="cover"/></metadata>'
                  '<manifest>%s</manifest><spine>%s</spine></package>' % (uid, ''.join(man), ''.join(spine))))
    write('store-indesign-obfuscated-fonts.epub', files)


def image_in_spine():
    # a picture listed directly in the reading order (no page around it): readers show garbage or nothing
    opf = OPF.replace('</manifest>', '<item href="images/plate.jpg" id="plate" media-type="image/jpeg"/></manifest>')
    opf = opf.replace('<itemref idref="chapter-1.xhtml"/>', '<itemref idref="plate"/><itemref idref="chapter-1.xhtml"/>')
    write('spine-picture-without-page.epub', frank({'epub/images/plate.jpg': jpeg(PAINT.resize((1200, 1800)), 88)}, opf=opf))


def wrong_media_types():
    opf = OPF.replace('media-type="application/xhtml+xml"', 'media-type="text/html"', 6).replace('media-type="text/css"', 'media-type="text/plain"', 1)
    opf = opf.replace('</manifest>', '<item href="images/photo.jpg" id="photo" media-type="image/jpg"/><item href="images/scan.png" id="scan" media-type="application/octet-stream"/></manifest>')
    ch = text('epub/text/chapter-2.xhtml').replace('</section>', '<p><img src="../images/photo.jpg" alt=""/></p><p><img src="../images/scan.png" alt=""/></p></section>')
    write('opf-wrong-media-types.epub', frank({'epub/text/chapter-2.xhtml': ch, 'epub/images/photo.jpg': jpeg(PAINT.resize((3000, 4000)), 96),
                                               'epub/images/scan.png': png(PAINT.resize((1500, 2000)))}, opf=opf))


def scanned_pngs():
    # page scans and text pictures saved as full-colour PNGs (a few grey levels): should stay sharp but get much smaller
    pics, body = [], ''
    for k in range(6):
        im = Image.new('RGB', (1400, 2000), (255, 255, 255))
        from PIL import ImageDraw, ImageFont
        g = ImageDraw.Draw(im)
        ps = re.sub(r'<[^>]+>', '', ' '.join(paragraphs(CHAPTERS[k]))).split(' ')
        y = 80
        line = ''
        for w in ps:
            if len(line) + len(w) > 70:
                g.text((90, y), html.unescape(line), fill=(30, 30, 30)); y += 28; line = ''
                if y > 1900: break
            line += w + ' '
        pics.append(('images/scan%d.png' % k, png(im)))
        body += '<p><img src="../images/scan%d.png" alt="Scanned page %d"/></p>' % (k, k + 1)
    ch = text('epub/text/chapter-1.xhtml').replace('</section>', body + '</section>')
    opf = OPF.replace('</manifest>', ''.join('<item href="images/scan%d.png" id="scan%d" media-type="image/png"/>' % (k, k) for k in range(6)) + '</manifest>')
    write('pictures-scanned-pages.epub', frank(dict([('epub/' + p, d) for p, d in pics] + [('epub/text/chapter-1.xhtml', ch)]), opf=opf))


def bloated_svg():
    # vector drawings from a drawing program: 6+ decimals, editor metadata and comments
    svg = FILES['epub/images/cover.svg'].decode()
    # path data the way some converters write it: every command spelled out, numbers padded to six decimals
    def padded(m):
        toks = re.findall(r'[MmLlHhVvCcSsQqTtZz]|-?(?:\d+\.?\d*|\.\d+)', m.group(2))
        out, cmd = [], None
        ar = {'m': 2, 'l': 2, 'h': 1, 'v': 1, 'c': 6, 's': 4, 'q': 4, 't': 2, 'z': 0}
        i = 0
        while i < len(toks):
            t = toks[i]
            if t.isalpha():
                cmd = t; i += 1
                if ar[cmd.lower()] == 0: out.append(cmd)
                continue
            k = ar[cmd.lower()]
            out.append(cmd + ' ' + ','.join('%.6f' % float(x) for x in toks[i:i + k]))
            i += k
            if cmd in 'Mm': cmd = 'l' if cmd == 'm' else 'L'
        return m.group(1) + ' '.join(out) + '"'
    big = re.sub(r'(\sd=")([^"]*)"', padded, svg)
    big = big.replace('<svg', '<!-- Generator: Adobe Illustrator 27.0.0, SVG Export Plug-In . SVG Version: 6.00 Build 0)  -->\n<svg xmlns:sodipodi="http://sodipodi.sourceforge.net/DTD/sodipodi-0.dtd" xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape" inkscape:version="1.3"', 1)
    big = re.sub(r'(<svg\b[^>]*>)', r'\1<sodipodi:namedview id="nv" pagecolor="#ffffff" inkscape:zoom="0.35"/><metadata><rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"><rdf:Description about="" title="cover"/></rdf:RDF></metadata>', big, 1)
    write('pictures-bloated-svg.epub', frank({'epub/images/cover.svg': big}))


def kindle_leftovers():
    # KindleUnpack-style output: kindle:pos links, filepos anchors, calibre_bookmarks, iTunes data
    ch = {}
    for i, p in enumerate(CHAPTERS[:4]):
        ch[p] = text(p).replace('</section>', '<p><a href="kindle:pos:fid:000%d:off:0000000000">Back to contents</a></p></section>' % i)
    ch['META-INF/calibre_bookmarks.txt'] = 'encoding=json+base64:\nW10='
    ch['iTunesMetadata.plist'] = '<plist/>'
    write('store-kindle-leftovers.epub', frank(ch))


def big_library_book():
    # a long illustrated book: 120 chapters and 60 large pictures, for speed and memory
    pages, pics, items = [], [], ''
    for k in range(120):
        p = CHAPTERS[k % 24]
        body = '<h2>Part %d</h2>%s' % (k + 1, ''.join(paragraphs(p)))
        if k % 2 == 0:
            n = k // 2
            body += '<p><img src="../images/plate%02d.jpg" alt=""/></p>' % n
            im = PAINT.rotate(n * 7, expand=False).resize((2600 + n % 5 * 100, 3600))
            pics.append(('images/plate%02d.jpg' % n, jpeg(im, 93)))
            items += '<item id="pl%d" href="images/plate%02d.jpg" media-type="image/jpeg"/>' % (n, n)
        pages.append(('text/part%03d.xhtml' % k, 'Part %d' % (k + 1), page('Part %d' % (k + 1), body)))
    simple_book('big-illustrated-book.epub', pages, extra_files=pics, extra_items=items, cover=jpeg(PAINT, 95))


if __name__ == '__main__':
    only = sys.argv[3:]      # names of the makers to run, e.g. kobo bloated_svg (default: all)
    for f in [no_contents, giant_page, missing_page, fixed_layout, pdf_made, unrepairable, drm, zip_quirks, case_mismatch, spaces_and_unicode, no_container,
              encodings, kobo, indesign_fonts, image_in_spine, wrong_media_types, scanned_pngs, bloated_svg, kindle_leftovers, big_library_book]:
        if not only or f.__name__ in only: f()
    for f in sorted(os.listdir(OUT)):
        if f.endswith('.epub'): print('%-48s %9d' % (f, os.path.getsize(os.path.join(OUT, f))))
