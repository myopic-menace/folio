import subprocess, re, os, html, json, zipfile, sys
from epubcheck import EpubCheck
books=[('/home/claude/samples/se/mary-shelley_frankenstein.epub','Frankenstein','Standard Ebooks build'),
('/home/claude/samples/se/jane-austen_pride-and-prejudice.epub','Pride and Prejudice','Standard Ebooks build'),
('/home/claude/samples/se/edgar-allan-poe_short-fiction.epub','Poe: Short Fiction','Standard Ebooks build'),
('/home/claude/samples/dl/moby-dick.epub','Moby-Dick','IDPF sample EPUB 3'),
('/home/claude/samples/made/Gothic Classics [2] Frankenstein.epub','“Gothic Classics [2] Frankenstein”','Store-style EPUB 2 with junk (made for this test)'),
('/home/claude/samples/made/Poe - Tales (broken contents).epub','Poe: Tales','EPUB 3 with a broken contents list (made for this test)')]
def rt(f):
    o=subprocess.run(['java','-cp','/home/claude/tc/jvmxml:.','com.ev.folio.RT',f],capture_output=True,text=True).stdout
    m=re.search(r'title=(.*?) \| author=(.*?) \| series=(.*?) \| pages=(\d+) \| first=(.*?) \| contents=(\d+)',o)
    bad=re.search(r'!! (\d+) contents',o)
    return dict(title=m.group(1),author=m.group(2),series=m.group(3),pages=int(m.group(4)),first=os.path.basename(m.group(5)),toc=int(m.group(6)),bad=int(bad.group(1)) if bad else 0)
def toc(f):
    z=zipfile.ZipFile(f)
    for n in z.namelist():
        if n.endswith('.xhtml') or n.endswith('.html'):
            t=z.read(n).decode('utf8','replace')
            m=re.search(r'<nav[^>]*epub:type="[^"]*\btoc\b[^"]*"[^>]*>(.*?)</nav>',t,re.S)
            if m: return [html.unescape(re.sub(r'<[^>]+>','',x)).strip() for x in re.findall(r'<(?:a|span)\b[^>]*>(.*?)</(?:a|span)>',m.group(1),re.S)]
    for n in z.namelist():
        if n.endswith('.ncx'):
            return [html.unescape(x).strip() for x in re.findall(r'<text>(.*?)</text>',z.read(n).decode('utf8','replace'),re.S)][1:]
    return []
def errs(f):
    r=EpubCheck(f); return len([m for m in r.messages if m.level in('ERROR','FATAL')])
rows=[]
for f,name,kind in books:
    out='out/'+os.path.basename(f)
    rep=subprocess.run(['java','-cp','.','com.ev.folio.OT',f,out],capture_output=True,text=True).stdout
    lines=[l.strip() for l in rep.splitlines() if l.startswith('   ') and not l.strip().startswith('pages:') and not l.strip().startswith('Size:')]
    a,b=rt(f),rt(out)
    ta,tb=toc(f),toc(out)
    rows.append(dict(name=name,kind=kind,lines=lines,a=a,b=b,ta=ta[:5],tb=tb[:5],sa=os.path.getsize(f),sb=os.path.getsize(out),ea=errs(f),eb=errs(out)))
json.dump(rows,open('rows.json','w'),ensure_ascii=False,indent=1)
print(len(rows))
