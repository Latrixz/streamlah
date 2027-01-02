#!/usr/bin/env python3
"""Which of Compose's calls extensions' own screens make, for engine-compose-light (what the iPhone runs them on).

    python3 -I tools/compose-calls.py <folder of .cs3 files>... > engine-compose-light/src/test/resources/calls.txt

Reads each extension's classes.dex, takes those that name ComposeView and haven't a Compose of their own, and prints every
Compose method and field they name: class, tab, name and types. CallsTest then fails on one the stand-ins lack.
"""
import glob, struct, sys, zipfile

OURS = ("Landroidx/compose/", "Landroidx/activity/compose/")
VIEW = "Landroidx/compose/ui/platform/ComposeView;"

def uleb(b, o):
    r = s = 0
    while True:
        c = b[o]; o += 1; r |= (c & 127) << s; s += 7
        if c < 128: return r, o

def dex(b):
    """Its types, the classes it has itself, and the members it names (class, member)."""
    at = lambda o: struct.unpack_from("<I", b, o)[0]
    _, strings, ntypes, types, _, protos, nfields, fields, nmethods, methods, nclasses, classes = struct.unpack_from("<12I", b, 0x38)
    def string(i):
        _, o = uleb(b, at(strings + 4 * i)); return b[o:b.index(b"\0", o)].decode("utf8", "replace")
    T = [string(at(types + 4 * i)) for i in range(ntypes)]
    def proto(i):
        _, r, p = struct.unpack_from("<3I", b, protos + 12 * i)
        return "(" + "".join(T[struct.unpack_from("<H", b, p + 4 + 2 * k)[0]] for k in range(at(p) if p else 0)) + ")" + T[r]
    named = set()
    for i in range(nmethods):
        c, p, n = struct.unpack_from("<HHI", b, methods + 8 * i); named.add((T[c], string(n) + proto(p)))
    for i in range(nfields):
        c, t, n = struct.unpack_from("<HHI", b, fields + 8 * i); named.add((T[c], string(n) + ":" + T[t]))
    return set(T), {T[at(classes + 32 * i)] for i in range(nclasses)}, named

calls, screens, read = set(), [], 0
for f in sorted(f for d in sys.argv[1:] for f in glob.glob(d + "/*.cs3")):
    try:
        z = zipfile.ZipFile(f); parts = [dex(z.read(n)) for n in z.namelist() if n.endswith(".dex")]
    except (zipfile.BadZipFile, struct.error, ValueError, IndexError) as e:
        print(f"{f}: {e}", file=sys.stderr); continue
    read += 1
    types, own, named = (set().union(*(p[i] for p in parts)) for i in range(3))
    if VIEW in types and VIEW not in own:
        screens.append(f); calls |= {(c[1:-1], m) for c, m in named if c.startswith(OURS) and c not in own}
print(f"{read} extensions, {len(screens)} with a screen made with Compose, {len(calls)} calls", file=sys.stderr)
print("\n".join(f"{c}\t{m}" for c, m in sorted(calls)))
