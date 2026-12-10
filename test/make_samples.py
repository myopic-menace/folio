import zipfile, io, re, random
from PIL import Image, ImageDraw
random.seed(7)
se=zipfile.ZipFile('/home/claude/samples/se/mary-shelley_frankenstein.epub')
def body(n):
    t=se.read('epub/text/%s.xhtml'%n).decode()
    b=re.search(r'<body[^>]*>(.*)</body>',t,re.S).group(1)
    b=re.sub(r'<(/?)(section|hgroup|header|footer)\b[^>]*>',r'<\1div>',b)
    b=re.sub(r'\s(epub:type|role|aria-[a-z]+|xml:lang|lang)="[^"]*"','',b)
    b=re.sub(r'<h2[^>]*>.*?</h2>','',b,flags=re.S)
    return b
def photo(w,h,fmt,q=95,alpha=False):
    im=Image.new('RGBA' if alpha else 'RGB',(w,h),(20,30,60,0) if alpha else (20,30,60))
    d=ImageDraw.Draw(im)
    for i in range(1400):
        x,y=random.randint(0,w),random.randint(0,h); r=random.randint(5,90)
        d.ellipse([x,y,x+r,y+r],fill=tuple(random.randint(0,255) for _ in range(3))+((255,) if alpha else ()))
    b=io.BytesIO(); im.save(b,fmt,quality=q) if fmt=='JPEG' else im.save(b,fmt); return b.getvalue()
X1='<?xml version="1.0" encoding="utf-8"?>\n<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.1//EN" "http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd">\n<html xmlns="http://www.w3.org/1999/xhtml">\n<head><title>%s</title><link rel="stylesheet" type="text/css" href="stylesheet.css"/></head>\n<body>%s</body></html>'
WM='<p class="calibre1"><a href="https://oceanofpdf.com">OceanofPDF.com</a></p>'
def write(path, opf, files, opfpath):
    with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
        z.writestr(zipfile.ZipInfo('mimetype'),'application/epub+zip',compress_type=zipfile.ZIP_STORED)
        z.writestr('META-INF/container.xml','<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="%s" media-type="application/oebps-package+xml"/></rootfiles></container>'%opfpath)
        z.writestr(opfpath,opf)
        for n,d in files.items(): z.writestr(n,d)

# ---------- A: store-style EPUB 2 with junk ----------
files={}
files['stylesheet.css']='.calibre1{margin:0 0 1em} h1{text-align:center}'
files['images/cover.jpg']=photo(2400,3600,'JPEG',95)
files['images/map.png']=photo(2200,1500,'PNG')
files['images/ornament.png']=photo(300,80,'PNG',alpha=True)
files['images/leftover.jpg']=photo(400,400,'JPEG',80)
files['index_split_000.html']=X1%('Frankenstein','<div><h1>FRANKENSTEIN</h1><p>Mary Shelley</p><p>NIGHTFALL&nbsp;PRESS</p></div>')
files['index_split_001.html']=X1%('Copyright','<div><p>Copyright &copy; 2019 Nightfall Press</p><p>All rights reserved. No part of this book may be reproduced in any form without permission.</p><p>ISBN 978-1-4028-9462-6</p><p>First published in 1818. Cover design by A. Studio.</p><p>Published by Nightfall Press, New York</p></div>')
files['index_split_002.html']=X1%('Dedication','<div><h1>Dedication</h1><p><i>To William Godwin, author of Political Justice.</i></p></div>')
files['index_split_003.html']=X1%('Also by','<div><h1>ALSO BY MARY SHELLEY</h1><p>Mathilda</p><p>Valperga</p><p>The Last Man</p><p>Lodore</p><p>Falkner</p></div>')
files['titlepage.xhtml']=X1%('Cover','<div><svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" version="1.1" width="100%" height="100%" viewBox="0 0 2400 3600" preserveAspectRatio="none"><image width="2400" height="3600" xlink:href="images/cover.jpg"/></svg></div>')
chap=[]
for i in range(1,9):
    b=body('chapter-%d'%i)
    b=b.replace('</p>','</p>\n')
    if i in (2,5): b=b+WM
    if i==3: b='<p class="calibre1">Downloaded from Z-Library — z-lib.org</p>'+b+'<div><img src="images/map.png" alt="map" width="2200" height="1500"/></div>'
    if i==1: b=b+'<div><img src="images/ornament.png" alt=""/></div>'
    name='index_split_%03d.html'%(i+3)
    files[name]=X1%('Chapter','<div><h1>CHAPTER %s</h1>%s</div>'%(['ONE','TWO','THREE','FOUR','FIVE','SIX','SEVEN','EIGHT'][i-1],b.replace(' ','&nbsp;')))
    chap.append(name)
files['index_split_012.html']=X1%('Newsletter','<div><h1>Stay in touch</h1><p>Sign up for our newsletter to receive exclusive offers and news about upcoming releases.</p><p>Visit www.nightfallpress.com/newsletter to join.</p></div>')
files['index_split_013.html']=X1%('More','<div><p>Thank you for buying this Nightfall Press ebook.</p><p>Discover your next great read at nightfallpress.com. Follow us on Facebook and Twitter.</p></div>')
files['index_split_014.html']=X1%('','<div><p><a href="https://oceanofpdf.com">OceanofPDF.com</a></p></div>')
order=['index_split_000.html','index_split_001.html','index_split_002.html','index_split_003.html','titlepage.xhtml']+chap+['index_split_012.html','index_split_013.html','index_split_014.html']
man=''.join('    <item id="id%d" href="%s" media-type="application/xhtml+xml"/>\n'%(i,n) for i,n in enumerate(order))
opf='''<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" unique-identifier="uuid_id" version="2.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
    <dc:title>FRANKENSTEIN (Z-Library)</dc:title>
    <dc:creator opf:role="aut">Shelley, Mary</dc:creator>
    <dc:identifier id="uuid_id" opf:scheme="uuid">b1946ac9-2492-4a3b-9c3d-7f3a1d2e5f10</dc:identifier>
    <dc:language>en</dc:language>
    <dc:publisher>Nightfall Press</dc:publisher>
    <dc:subject>Fiction</dc:subject>
    <dc:subject>Horror</dc:subject>
    <meta name="cover" content="cover"/>
  </metadata>
  <manifest>
%s    <item id="cover" href="images/cover.jpg" media-type="image/jpeg"/>
    <item id="map" href="images/map.png" media-type="image/png"/>
    <item id="orn" href="images/ornament.png" media-type="image/png"/>
    <item id="left" href="images/leftover.jpg" media-type="image/jpeg"/>
    <item id="css" href="stylesheet.css" media-type="text/css"/>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
  </manifest>
  <spine toc="ncx">
%s  </spine>
  <guide>
    <reference type="title-page" title="Title Page" href="index_split_000.html"/>
    <reference type="copyright-page" title="Copyright" href="index_split_001.html"/>
  </guide>
</package>'''%(man,''.join('    <itemref idref="id%d"/>\n'%i for i in range(len(order))))
pts=[('TITLE PAGE','index_split_000.html'),('COPYRIGHT','index_split_001.html'),('DEDICATION','index_split_002.html'),('ALSO BY MARY SHELLEY','index_split_003.html')]
pts+=[(str(i+1),n) for i,n in enumerate(chap)]
pts+=[('NEWSLETTER','index_split_012.html'),('ABOUT THE PUBLISHER','index_split_013.html')]
ncx='<?xml version="1.0" encoding="utf-8"?>\n<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">\n<head><meta name="dtb:uid" content="b1946ac9-2492-4a3b-9c3d-7f3a1d2e5f10"/><meta name="dtb:depth" content="1"/><meta name="dtb:totalPageCount" content="0"/><meta name="dtb:maxPageNumber" content="0"/></head>\n<docTitle><text>FRANKENSTEIN</text></docTitle>\n<navMap>\n'+''.join('<navPoint id="n%d" playOrder="%d"><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>\n'%(i+1,i+1,l,s) for i,(l,s) in enumerate(pts))+'</navMap>\n</ncx>'
files['toc.ncx']=ncx
write('Gothic Classics [2] Frankenstein.epub',opf,files,'content.opf')

# ---------- B: EPUB 3 with a broken contents list ----------
se2=zipfile.ZipFile('/home/claude/samples/se/edgar-allan-poe_short-fiction.epub')
names=[n for n in se2.namelist() if n.startswith('epub/text/') and n.endswith('.xhtml') and not any(k in n for k in ('titlepage','imprint','colophon','uncopyright','halftitle','endnotes','loi'))][:12]
files={}
X5='<?xml version="1.0" encoding="utf-8"?>\n<!DOCTYPE html>\n<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">\n<head><title>%s</title></head>\n<body>%s</body></html>'
stories=[]
for i,n in enumerate(names):
    t=se2.read(n).decode()
    h=re.search(r'<h2[^>]*>(.*?)</h2>',t,re.S)
    title=re.sub(r'<[^>]+>','',h.group(1)).strip() if h else 'Story %d'%i
    b=re.search(r'<body[^>]*>(.*)</body>',t,re.S).group(1)
    b=re.sub(r'\s(epub:type|role|aria-[a-z]+)="[^"]*"','',b)
    b=re.sub(r'<a [^>]*href="[^"]*"[^>]*>(.*?)</a>',r'\1',b,flags=re.S)
    b=re.sub(r'<img[^>]*/>','',b)
    f='Text/story%02d.xhtml'%(i+1)
    files['OEBPS/'+f]=X5%(title,'<section id="s%d">%s</section>'%(i+1,b))
    stories.append((title,f))
files['OEBPS/Images/cover.jpg']=photo(1200,1800,'JPEG',85)
lis=''
lis+='<li><a href="Text/frontmatter.xhtml">TITLE PAGE</a></li>\n'                       # missing file
lis+='<li><span></span><ol>\n'                                                           # empty wrapper
for t,f in stories[:4]: lis+='<li><a href="%s">%s</a></li>\n'%(f,t.upper())
lis+='</ol></li>\n'
lis+='<li><span>PART TWO</span><ol>\n'                                                   # heading-only wrapper
for t,f in stories[4:8]: lis+='<li><a href="%s#nowhere">%s</a></li>\n'%(f,t.upper())      # dead anchors
lis+='</ol></li>\n'
t,f=stories[8]; lis+='<li><a href="%s">%s</a></li>\n<li><a href="%s">%s</a></li>\n'%(f,t.upper(),f,t.upper())   # duplicate
lis+='<li><a href="Text/story99.xhtml">A LOST STORY</a></li>\n'                           # missing file
for t,f in stories[9:]: lis+='<li><a href="%s">%s</a></li>\n'%(f,t.upper())
files['OEBPS/nav.xhtml']=X5%('Contents','<nav epub:type="toc" id="toc"><h1>CONTENTS</h1><ol>\n%s</ol></nav><nav epub:type="landmarks" hidden="hidden"><ol><li><a epub:type="titlepage" href="Text/frontmatter.xhtml">Title</a></li><li><a epub:type="bodymatter" href="%s">Start</a></li></ol></nav>'%(lis,stories[0][1]))
man=''.join('    <item id="s%d" href="%s" media-type="application/xhtml+xml"/>\n'%(i+1,f) for i,(t,f) in enumerate(stories))
opf='''<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="pub-id" xml:lang="en">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="pub-id">urn:uuid:8f14e45f-ceea-467f-a9d1-6a2b3c4d5e6f</dc:identifier>
    <dc:title>TALES OF MYSTERY AND IMAGINATION</dc:title>
    <dc:creator>EDGAR ALLAN POE</dc:creator>
    <dc:language>en</dc:language>
    <meta property="dcterms:modified">2020-01-01T00:00:00Z</meta>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="cover-img" href="Images/cover.jpg" media-type="image/jpeg" properties="cover-image"/>
%s  </manifest>
  <spine>
%s  </spine>
</package>'''%(man,''.join('    <itemref idref="s%d"/>\n'%(i+1) for i in range(len(stories))))
write('Poe - Tales (broken contents).epub',opf,files,'OEBPS/content.opf')

# ---------- C: books that should only be flagged ----------
base={'OEBPS/Text/a.xhtml':X5%('A','<h1>One</h1><p>Text.</p>'),'OEBPS/nav.xhtml':X5%('C','<nav epub:type="toc"><ol><li><a href="Text/a.xhtml">One</a></li></ol></nav>')}
def mini(extra_meta='',files2=None,nav=True,spine_extra=''):
    f=dict(base); 
    if files2: f.update(files2)
    if not nav: f.pop('OEBPS/nav.xhtml')
    man='<item id="a" href="Text/a.xhtml" media-type="application/xhtml+xml"/>'+('<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>' if nav else '')
    o='<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>T</dc:title><dc:language>en</dc:language>%s</metadata><manifest>%s</manifest><spine><itemref idref="a"/></spine></package>'%(extra_meta,man)
    return o,f
o,f=mini(); f['META-INF/encryption.xml']='<encryption xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><EncryptedData xmlns="http://www.w3.org/2001/04/xmlenc#"><EncryptionMethod Algorithm="http://www.w3.org/2001/04/xmlenc#aes128-cbc"/><CipherData><CipherReference URI="OEBPS/Text/a.xhtml"/></CipherData></EncryptedData></encryption>'
write('flag-drm.epub',o,f,'OEBPS/content.opf')
o,f=mini('<meta property="rendition:layout">pre-paginated</meta>'); write('flag-fixed-layout.epub',o,f,'OEBPS/content.opf')
o,f=mini(nav=False); write('flag-no-contents.epub',o,f,'OEBPS/content.opf')
o,f=mini(files2={'OEBPS/Text/a.xhtml':X5%('A','<p>'+' '.join('<span style="position:absolute;left:%dpx;top:%dpx">w%d</span>'%(i%600,i*3,i) for i in range(200))+'</p>')}); write('flag-pdf-style.epub',o,f,'OEBPS/content.opf')
o,f=mini(files2={'OEBPS/Text/a.xhtml':X5%('A','<h1>One</h1><p>Unclosed <b>tag.</p>')}); write('flag-bad-xhtml.epub',o,f,'OEBPS/content.opf')
big=''.join(body('chapter-%d'%i) for i in range(1,25))
o,f=mini(nav=False,files2={'OEBPS/Text/a.xhtml':X5%('A',big)}); write('flag-one-giant-page.epub',o,f,'OEBPS/content.opf')
print('made')
