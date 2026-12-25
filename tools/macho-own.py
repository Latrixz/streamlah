#!/usr/bin/env python3
"""Makes the hidden symbols of a Mach-O object (ld -r -keep_private_externs) its own: each renamed, so nothing else linked into
the app binds to it, except those named in a list (what the other libraries call). Within the object its references are by
symbol index, so it goes on using its own. tools/iphone-shaderc.sh uses it for MPVKit's shaderc.
macho-own.py <object.o> <file of names kept, one a line> [.tbd …: what these give is never kept, as theirs is meant]"""
import re, struct, sys

path, keepfile = sys.argv[1], sys.argv[2]
keep = {l.strip() for l in open(keepfile) if l.strip()}
for tbd in sys.argv[3:]: keep -= set(re.findall(r"_[A-Za-z0-9_$.]+", open(tbd).read()))
b = bytearray(open(path, 'rb').read())
magic, _, _, filetype, ncmds, _, _, _ = struct.unpack_from('<IiiIIIII', b, 0)
assert magic == 0xfeedfacf and filetype == 1, 'a thin 64-bit object'
off = 32; symtab = None
for _ in range(ncmds):
    cmd, size = struct.unpack_from('<II', b, off)
    if cmd == 2: symtab = off
    off += size
symoff, nsyms, stroff, strsize = struct.unpack_from('<IIII', b, symtab + 8)
assert stroff + strsize >= len(b.rstrip(b'\0')) and stroff + strsize <= len(b), 'the strings last in the file'
strings = bytearray(b[stroff:stroff + strsize]); renamed = 0
N_PEXT, N_TYPE, N_SECT = 0x10, 0x0e, 0x0e
for i in range(nsyms):
    o = symoff + i * 16
    strx, ntype = struct.unpack_from('<IB', b, o)
    if not (ntype & N_PEXT) or (ntype & N_TYPE) != N_SECT: continue
    name = bytes(strings[strx:strings.index(b'\0', strx)]).decode()
    if name in keep: continue
    new = len(strings); strings += b'_slown' + name.encode() + b'\0'
    struct.pack_into('<I', b, o, new); renamed += 1
while len(strings) % 8: strings += b'\0'
b = b[:stroff] + strings
struct.pack_into('<I', b, symtab + 20, len(strings))
open(path, 'wb').write(b)
print(f'{renamed} of {nsyms} made its own')
