#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""List the dynamic symbols of a 32-bit little-endian ELF using only its program
headers (QNX image-filesystem libraries such as /proc/boot/libc.so.3 have no
section headers, so nm/readelf show nothing).

  elfsyms.py exports LIB            defined dynamic symbols, one per line
  elfsyms.py imports LIB            undefined dynamic symbols
  elfsyms.py check OBJ LIB [LIB..]  every import of OBJ must be exported by a LIB
"""
import struct
import sys

PT_LOAD, PT_DYNAMIC = 1, 2
DT_NULL, DT_HASH, DT_STRTAB, DT_SYMTAB = 0, 4, 5, 6


def _dyn_symbols(path):
    d = open(path, "rb").read()
    if d[:4] != b"\x7fELF" or d[4] != 1 or d[5] != 1:
        raise SystemExit("%s: not a 32-bit little-endian ELF" % path)
    phoff = struct.unpack_from("<I", d, 0x1C)[0]
    phnum = struct.unpack_from("<H", d, 0x2C)[0]
    phs = [struct.unpack_from("<8I", d, phoff + i * 32) for i in range(phnum)]

    def off(vaddr):
        for t, o, va, _pa, fsz, _msz, _fl, _al in phs:
            if t == PT_LOAD and va <= vaddr < va + fsz:
                return o + vaddr - va
        raise SystemExit("%s: address %#x not in a PT_LOAD" % (path, vaddr))

    dyn = [p for p in phs if p[0] == PT_DYNAMIC]
    if not dyn:
        raise SystemExit("%s: no PT_DYNAMIC" % path)
    tags, o = {}, dyn[0][1]
    while True:
        tag, val = struct.unpack_from("<iI", d, o)
        o += 8
        if tag == DT_NULL:
            break
        tags.setdefault(tag, val)
    nsyms = struct.unpack_from("<I", d, off(tags[DT_HASH]) + 4)[0]
    symtab, strtab = off(tags[DT_SYMTAB]), off(tags[DT_STRTAB])
    out = []
    for i in range(1, nsyms):
        name, _value, _size, info, _other, shndx = struct.unpack_from("<IIIBBH", d, symtab + i * 16)
        end = d.index(b"\0", strtab + name)
        nm = d[strtab + name:end].decode("latin1")
        bind = info >> 4
        if nm and bind in (1, 2):  # GLOBAL, WEAK
            out.append((nm, shndx != 0))
    return out


def exports(path):
    return sorted({n for n, defined in _dyn_symbols(path) if defined})


def imports(path):
    return sorted({n for n, defined in _dyn_symbols(path) if not defined})


def main(argv):
    if len(argv) >= 3 and argv[1] == "exports":
        print("\n".join(exports(argv[2])))
    elif len(argv) >= 3 and argv[1] == "imports":
        print("\n".join(imports(argv[2])))
    elif len(argv) >= 4 and argv[1] == "check":
        have = set()
        for lib in argv[3:]:
            have.update(exports(lib))
        missing = [s for s in imports(argv[2]) if s not in have]
        for s in missing:
            print("unresolved:", s)
        print("%d imports, %d unresolved" % (len(imports(argv[2])), len(missing)))
        return 1 if missing else 0
    else:
        print(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
