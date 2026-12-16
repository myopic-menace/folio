"""Before/after numbers for Optimize on a folder of books (2.6).

    python3 measure.py /tmp/books /tmp/out /tmp/ft [label]

Runs OT on every EPUB (forced), then a second pass on the result, and prints one row per book:
file size, picture bytes, font bytes, page markup (bytes and element count), pages that aren't
valid XHTML, EPUBCheck errors (pip install epubcheck), and whether the second pass changed anything.
Writes <out>/measure-<label>.json.
"""
import os, re, sys, json, zipfile, subprocess
src, out, cp = sys.argv[1], sys.argv[2], sys.argv[3]
label = sys.argv[4] if len(sys.argv) > 4 else 'run'
os.makedirs(out, exist_ok=True)
try:
    from epubcheck import EpubCheck
except Exception:
    EpubCheck = None
from xml.dom import minidom

def stats(f):
    z = zipfile.ZipFile(f)
    s = dict(size=os.path.getsize(f), img=0, font=0, css=0, markup=0, elements=0, bad=0, imgs=0)
    for i in z.infolist():
        n = i.filename.lower()
        if re.search(r'\.(jpe?g|png|gif|webp|svg)$', n): s['img'] += i.compress_size; s['imgs'] += 1
        elif re.search(r'\.(ttf|otf|woff2?)$', n): s['font'] += i.compress_size
        elif n.endswith('.css'): s['css'] += i.compress_size
        elif re.search(r'\.(x?html?)$', n):
            s['markup'] += i.file_size
            t = z.read(i).decode('utf-8', 'replace')
            s['elements'] += len(re.findall(r'<[A-Za-z]', t))
            try: minidom.parseString(z.read(i))
            except Exception: s['bad'] += 1
    return s

def errs(f):
    if EpubCheck is None: return None
    try: return len([m for m in EpubCheck(f).messages if m.level in ('ERROR', 'FATAL')])
    except Exception: return None

def ot(a, b, force=True):
    r = subprocess.run(['java', '-cp', cp, 'com.ev.folio.OT', a, b, os.path.basename(a)] + (['force'] if force else []), capture_output=True, text=True)
    return [l.strip() for l in r.stdout.splitlines() if l.startswith('   ')], r.stdout

rows = []
for f in sorted(os.listdir(src)):
    if not f.endswith('.epub'): continue
    a = os.path.join(src, f); b = os.path.join(out, f); c = os.path.join(out, '2-' + f)
    for x in (b, c):
        if os.path.exists(x): os.remove(x)
    lines, raw = ot(a, b)
    ms = re.search(r'\((\d+) ms\)', raw)
    sa = stats(a)
    sb = stats(b) if os.path.exists(b) else None
    again = None
    if sb:
        l2, raw2 = ot(b, c)
        again = 'unchanged' if not os.path.exists(c) else 'CHANGED AGAIN: ' + '; '.join(l2)
    rows.append(dict(book=f, report=lines, ms=int(ms.group(1)) if ms else None, before=sa, after=sb, ea=errs(a), eb=errs(b) if sb else None, again=again))
    r = rows[-1]
    def kb(x): return '%7.0f' % (x / 1024)
    print('%-44s %s KB -> %s KB  img %s->%s  font %s->%s  elems %6d->%6s  badXHTML %d->%s  epubcheck %s->%s  %s' % (
        f, kb(sa['size']), kb(sb['size']) if sb else '   same', kb(sa['img']), kb(sb['img']) if sb else '  -', kb(sa['font']), kb(sb['font']) if sb else '  -',
        sa['elements'], sb['elements'] if sb else '-', sa['bad'], sb['bad'] if sb else '-', r['ea'], r['eb'], again or ''))
    for l in lines: print('      ' + l)
json.dump(rows, open(os.path.join(out, 'measure-%s.json' % label), 'w'), indent=1)
