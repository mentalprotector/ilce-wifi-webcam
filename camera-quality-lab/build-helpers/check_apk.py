#!/usr/bin/env python3
"""Audit the built DEX for the Android-10 API backport pitfall and fixture leakage.
Full certificate validation remains the responsibility of Android apksigner.
"""
from pathlib import Path
import struct
import sys
import zipfile


def audit(file):
    with zipfile.ZipFile(file) as package:
        members = set(package.namelist())
        assert not package.testzip()
        assert "classes.dex" in members and "AndroidManifest.xml" in members
        assert all(m in {"classes.dex","AndroidManifest.xml","resources.arsc"} or
                   m.startswith("META-INF/") for m in members)
        assert any(p.endswith(".RSA") for p in members)
        data = package.read("classes.dex")
    assert data[:8] == b"dex\n035\0"
    def uint(offset):
        return struct.unpack_from("<I",data,offset)[0]
    def strings_at(offset):
        while data[offset] & 128:
            offset += 1
        offset += 1
        return data[offset:data.index(b"\0", offset)].decode("utf-8","replace")
    names = [strings_at(uint(uint(60)+4*i)) for i in range(uint(56))]
    types = [names[uint(uint(68)+4*i)] for i in range(uint(64))]
    def signature(index):
        off = uint(76)+12*index
        result, args = uint(off+4), uint(off+8)
        return ("(" + "".join(types[struct.unpack_from("<H",data,args+4+j*2)[0]]
                  for j in range(uint(args))) + ")" if args else "()") + types[result]
    methods = set()
    for i in range(uint(88)):
        cls,proto,name=struct.unpack_from("<HHI",data,uint(92)+8*i)
        methods.add(types[cls]+names[name]+signature(proto))
    assert "Ljava/nio/Buffer;clear()Ljava/nio/Buffer;" in methods
    assert "Ljava/nio/Buffer;position(I)Ljava/nio/Buffer;" in methods
    assert not any(m.startswith(("Ljava/nio/ByteBuffer;clear(","Ljava/nio/ByteBuffer;position(I)")) for m in methods)
    assert "Lilce/qualitylab/Probe;" in types
    assert not any(name.startswith(("Lilce/lanprobe/", "Lcom/sony/", "Ljava/awt/")) or
                   "HostProbe" in name or "PipelineTest" in name for name in types)
    assert not any(b in data for b in (b"127.0.0.1", b"host_integration", b"quality-lab-only.p12"))
    print("PASS: DEX 035, legacy Buffer.clear/position descriptors, test doubles absent, signed ZIP structure")


if __name__ == "__main__":
    audit(Path(sys.argv[1]))
