#!/usr/bin/env python3
"""Reads the robot's reports and says how it went. Exits 1 when something is wrong.
With "unpack <log> <folder>" it takes the pictures and words back out of a run's log.
With "soft" it exits 0 only when every problem could be the emulator being slow, so a second try is worth it."""
import base64, glob, io, json, os, re, sys, tarfile
if sys.argv[1] == 'unpack':
    packed = ''.join(re.findall(r'robot-pack:(\S+)', open(sys.argv[2], encoding='utf-8', errors='replace').read()))
    tarfile.open(fileobj=io.BytesIO(base64.b64decode(packed))).extractall(sys.argv[3], filter='data')
    sys.exit(0)
out = sys.argv[1]
reports = [json.load(open(f, encoding='utf-8')) for f in sorted(glob.glob(out + '/report-*.json'), reverse=True)]
problems = [dict(p, mode=r['mode']) for r in reports for p in r['problems']]
SOFT = {'missing', 'freeze', 'stuck', 'blank', 'robot'}
if sys.argv[2:] == ['soft']:
    sys.exit(0 if problems and all(p['kind'] in SOFT for p in problems) else 1)
NAMES = {'crash': 'Crashed', 'freeze': 'Froze', 'error': 'Error in the page', 'words': 'Broken words', 'blank': 'Empty screen',
         'missing': 'Screen not reached', 'stuck': 'No way back', 'robot': 'The robot itself'}
t = ['# Robot tester: ' + ('%d problem%s' % (len(problems), 's' * (len(problems) != 1)) if problems else 'passed'), '']
for r in reports:
    if r['mode'] == 'tour':
        t += ['%d taps on %d different buttons. Screens: %s' % (r.get('taps', 0), r.get('controls', 0), ', '.join(r['visited']) or 'none'), '']
    else:
        t += ['Updating from the version before: ' + ('opens' if not r['problems'] else 'problems'), '']
for p in problems:
    t += ['## %s: %s%s' % (NAMES.get(p['kind'], p['kind']), p['where'], ' (after updating)' if p['mode'] == 'open' else ''), '```', p['text'].replace('```', "'''"), '```']
    if p.get('steps'): t += ['Steps before it: ' + ' → '.join(s.replace('\n', ' ') for s in p['steps'])]
    if p.get('picture'): t += ['Picture: `%s`' % p['picture']]
    t += ['']
if problems: t += ['Nothing is released until this passes. How to read it and what to do: tools/robot/README.md.']
text = '\n'.join(t)
print(text)
open(out + '/summary.md', 'w', encoding='utf-8').write(text)
if os.environ.get('GITHUB_STEP_SUMMARY'): open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8').write(text + '\n')
sys.exit(1 if problems else 0)
