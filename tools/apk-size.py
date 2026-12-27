#!/usr/bin/env python3
"""A release's APKs: each no bigger than it should be, and without the parts taken out of it (people said Streamlah TV was
as big as the whole app). Fails, naming what is wrong; a part that belongs there raises the limit here, on purpose.
  python3 tools/apk-size.py dist/v<version>/streamlah-android-*.apk"""
import os, sys, zipfile
# The most each may be, in MB: Streamlah TV, and the phones' app.
MOST = {True: 54, False: 69}
# Never in either: the torrent engine and the novel's sounds are downloaded (AndroidParts.kt). Nor in Streamlah TV: ML Kit.
NEVER, NOT_TV = ("libgojni", "files/ambience/", "bouncycastle/pqc/crypto/picnic/"), ("mlkit",)
bad = []
for p in sys.argv[1:]:
    tv = "-tv" in os.path.basename(p); mb = os.path.getsize(p) / 1e6
    print(f"{mb:6.1f} MB  {os.path.basename(p)}")
    if mb > MOST[tv]: bad.append(f"{p} is {mb:.1f} MB, more than {MOST[tv]}")
    names = zipfile.ZipFile(p).namelist()
    for w in NEVER + (NOT_TV if tv else ()):
        n = [x for x in names if w in x]
        if n: bad.append(f"{p} has {n[0]}" + (f" and {len(n) - 1} more" if len(n) > 1 else ""))
if bad: sys.exit("\n".join(bad))
