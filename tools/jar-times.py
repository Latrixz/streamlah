#!/usr/bin/env python3
"""Gives every file in an app's jars one and the same time (1 February 1980, as Gradle's own), in place.

The Mac app's jars are packed again at each build with the hour of it, so each differed from the last release's though
nothing in it had changed, and the app's update (UpdateFetch.kt) took them all again. Before the app is signed.
  python3 -I tools/jar-times.py <StreamLah.app>
"""
import pathlib, struct, sys

TIME = struct.pack("<HH", 0, (0 << 9) | (2 << 5) | 1)


def still(path):
    b = bytearray(path.read_bytes())
    e = b.rfind(b"PK\x05\x06")
    if e < 0:
        raise SystemExit(f"{path} isn't a zip")
    n, at = struct.unpack_from("<H", b, e + 10)[0], struct.unpack_from("<I", b, e + 16)[0]
    for _ in range(n):
        if b[at:at + 4] != b"PK\x01\x02":
            raise SystemExit(f"{path}: its list isn't readable")
        name, extra, note = struct.unpack_from("<HHH", b, at + 28)
        head = struct.unpack_from("<I", b, at + 42)[0]
        if b[head:head + 4] != b"PK\x03\x04":
            raise SystemExit(f"{path}: a file isn't where its list says")
        b[at + 12:at + 16] = TIME
        b[head + 10:head + 14] = TIME
        at += 46 + name + extra + note
    path.write_bytes(b)


jars = [p for p in pathlib.Path(sys.argv[1]).rglob("*") if p.suffix in (".jar", ".part") and p.is_file() and not p.name.startswith("._")]
if not jars:
    raise SystemExit("no jars there")
for p in jars:
    still(p)
print(f"{len(jars)} jars")
