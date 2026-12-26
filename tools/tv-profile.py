#!/usr/bin/env python3
"""What Streamlah TV has Android compile as it installs it (androidApp/src/tv/baselineProfiles/used.txt), from what the app was seen to run.
A TV's app doesn't open until that is done, minutes on a slow chip, so it is what is used and no more: everything (as phones have) was
146,000 methods, 5 min 40 s on the owner's projector where this takes 2 min 30 s, Home as smooth (2026-12-26).
  1. Take the profile out of a tv APK (zip -d x.apk 'assets/dexopt/*', zipalign, apksigner), put it on an emulator with adb root
     (setprop debug.streamlah 16) and use it with a remote's keys: start, Home, Explore, a title, the player and its panels.
  2. adb shell: kill -10 $(pidof com.streamlah.app); profman --dump-classes-and-methods --profile-file=/data/misc/profiles/cur/0/com.streamlah.app/primary.prof
     --apk=<its base.apk> --dex-location=<its base.apk> > seen.txt
  3. tools/tv-profile.py seen.txt <that build's mapping.txt> > androidApp/src/tv/baselineProfiles/used.txt
Names are the source's own; a method is named without what it takes, and ours with its lambdas, so a new version still fits."""
import re, sys
# Pages a run may not open, whole: their source files.
PAGES = 'SettingsScreen SettingLook SettingPictures LibraryPage Sheet TvHome TvSearch TvExtras Parts Collections ExploreScreen Screens Live PlayerScreen PlayerPanel PlayerLive UpdatePanel'.split()
seen = {}; whole = set()
for l in open(sys.argv[1], encoding='utf-8'):
    m = re.match(r'[HSP]*(\[*)L([^;]+);(?:->([^(]+)\()?', l)
    if m and not m[1]: seen.setdefault(m[2].replace('/', '.'), set()).update([m[3]] if m[3] else [])
# R8 names the class of a method it moved by its last part alone, in the package it puts things in: back to the one class so named.
simple = {}
for l in open(sys.argv[2], encoding='utf-8'):
    if l[0] not in ' #\n': c = l.split(' -> ')[0]; simple.setdefault(c.rpartition('.')[2], []).append(c)
MOVED = 'com.streamlah.r8.'
rules = set(); classes = set(); known = set()
def add(c, n):
    if c.startswith(MOVED):
        of = simple.get(c[len(MOVED):], [])
        if len(of) != 1: return
        c = of[0]
    c = c.replace('.', '/')
    if c.startswith('com/streamlah/'):
        # A file's lambdas and small classes are numbered anew with each change: known by the method they are in.
        outer, _, inner = c.partition('$')
        n = inner.split('$')[0] if inner and not inner[0].isdigit() and outer.endswith('Kt') else n.split('$')[0].split('-')[0]
        if n in ('<init>', '<clinit>') or not n: rules.add(f'HSPL{outer};->{n or "*"}(**)**'); return
        rules.add(f'HSPL{outer};->{n}*(**)**')
        if outer.endswith('Kt'): rules.add(f'HSPL{outer}${n}**->**(**)**')
        elif inner: rules.add(f'HSPL{c};->**(**)**')
    else: rules.add(f'HSPL{c};->{n}(**)**')
orig = obf = None; ends = {}
def flush():
    if obf in seen:
        known.add(obf); classes.add('L' + orig.replace('.', '/') + ';')
        for n in seen[obf]:
            for full in ends.get(n, {n: None}):
                c, _, name = full.rpartition('.'); add(c or orig, name)
line = re.compile(r'    (?:(\d+):(\d+):)?\S+ ([^\s(]+)\([^)]*\)(?::\d+(?::\d+)?)? -> (\S+)$')
last = None
for l in open(sys.argv[2], encoding='utf-8'):
    if l.startswith('#') or not l.strip(): continue
    if not l[0].isspace():
        if obf: flush()
        orig, obf = (x.strip() for x in l.rstrip(':\n').split(' -> ')); ends = {}; last = None
    elif obf in seen and (m := line.match(l.rstrip('\n'))):
        # Of the lines for one range the last is the method itself, those before were put into it.
        key = (m[1], m[2], m[4]); names = ends.setdefault(m[4], {})
        if last and last[0] == key and m[1]: names.pop(last[1], None)
        names[m[3]] = None; last = (key, m[3])
if obf: flush()
for c in seen.keys() - known:
    classes.add('L' + c.replace('.', '/') + ';')
    for n in seen[c]: add(c, n)
for p in PAGES: rules.add(f'HSPLcom/streamlah/{p}Kt**->**(**)**')
classes = {c for c in classes if not c.startswith('Lcom/streamlah/') or '$' not in c}
print('\n'.join(sorted(rules) + sorted(classes)))
