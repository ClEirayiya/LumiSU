#!/usr/bin/env python3
"""Host-side tests; never load a kernel module or touch a device partition."""
from pathlib import Path
import importlib.util
import shutil
import tempfile
import unittest
import struct
from verify_lkm_provenance import ROOT, source_hash, modinfo, verify


class ProvenanceTests(unittest.TestCase):
    def test_real_upstream_module_is_rejected(self):
        upstream = ROOT.parent/'lkm-release/aarch64/android15-6.6_claudsu.ko'
        if not upstream.is_file():
            self.skipTest('upstream negative-test fixture unavailable')
        machine, info = modinfo(upstream)
        self.assertEqual(machine,183)
        self.assertEqual(info['name'],'kernelsu')
        self.assertNotIn('claudsu_source_hash',info)

    def test_non_elf_is_rejected(self):
        with tempfile.TemporaryDirectory() as t:
            p=Path(t)/'fake.ko'; p.write_text('not a module')
            with self.assertRaises(ValueError): modinfo(p)

    def test_hash_tracks_source_but_not_generated_outputs(self):
        with tempfile.TemporaryDirectory() as t:
            r=Path(t)
            required=('claudsu-build.json','Cargo.toml','Cargo.lock','userspace/csud/build.rs','userspace/csud/Cargo.toml','userspace/csuinit/build.rs','userspace/csuinit/Cargo.toml','manager/build.gradle.kts','manager/app/build.gradle.kts','manager/settings.gradle.kts','manager/gradle/libs.versions.toml')
            for n in required:
                p=r/n;p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes((ROOT/n).read_bytes())
            a=r/'kernel/core/test.c';a.parent.mkdir(parents=True);a.write_text('int example;')
            before=source_hash(r)
            (a.parent/'test.o').write_bytes(b'generated')
            (r/'kernel/compile_commands.json').write_text('generated')
            # compile_commands is a generated file; it must never invalidate source.
            self.assertEqual(before,source_hash(r))
            a.write_text('int changed;')
            self.assertNotEqual(before,source_hash(r))


if __name__=='__main__':unittest.main()