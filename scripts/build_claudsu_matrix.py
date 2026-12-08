#!/usr/bin/env python3
"""Rebuild KMI modules from source, stage only after full matrix succeeds.

Requires prepared DDK source/kdir and matching Android LLVM under DDK_ROOT.
No release/prebuilt .ko downloads. Host emulation adapters, if needed, belong to
DDK only. Never modify a precompiled module to add matching provenance strings.
"""
from pathlib import Path
import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
from verify_lkm_provenance import ROOT, config, source_hash, modinfo

TOOLCHAINS = dict(zip(config()["kmis"], ("r416183b", "r450784e", "r450784e", "r487747c", "r487747c", "r510928", "r536225", "r584948c")))


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--ddk", type=Path, default=Path('/opt/ddk'))
    ap.add_argument("--output", type=Path, default=ROOT.parent/'rebuilt-lkm')
    ap.add_argument("--arch", choices=('aarch64','x86_64'), default='aarch64')
    ap.add_argument("--kmi", action='append', choices=tuple(TOOLCHAINS))
    ap.add_argument("--jobs", type=int, default=2)
    args = ap.parse_args()
    c = config()
    fingerprint = source_hash()
    targets = args.kmi or c['kmis']
    args.output.mkdir(parents=True, exist_ok=True)
    for kmi in targets:
        out = args.output/args.arch/kmi
        out.mkdir(parents=True, exist_ok=True)
        work = out/'source'
        if work.exists():
            shutil.rmtree(work)
        for name in ('kernel','uapi'):
            shutil.copytree(ROOT/name, work/name, symlinks=True)
        kdir = args.ddk/('kdir' if args.arch=='aarch64' else 'kdir-x64')/kmi
        if not (kdir/'include/generated/autoconf.h').exists():
            raise RuntimeError(f'Missing prepared KMI tree: {kdir}. Install matching DDK source/kdir; no fallback.')
        llvm = args.ddk/'clang'/('clang-'+TOOLCHAINS[kmi])/'bin'
        env = os.environ.copy()
        env.update(ARCH='arm64' if args.arch=='aarch64' else 'x86_64', LLVM='1', LLVM_IAS='1',
                   PATH=str(llvm)+':'+os.environ['PATH'], HOSTCC='/usr/bin/clang', HOSTCXX='/usr/bin/clang++')
        cmd = ['make','-C',str(kdir),'M='+str(work/'kernel')]
        if kmi=='android17-6.18':cmd += ['MO='+str(work/'kernel')]
        else:cmd += ['src='+str(work/'kernel')]
        cmd += ['modules','CONFIG_CSU=m','CSU_VERSION='+str(c['version_code']),
                'CSU_SOURCE_HASH='+fingerprint,'CSU_KMI='+kmi,'CSU_PACKAGE_NAME='+c['manager_package'],
                'CSU_EXPECTED_SIZE='+str(c['manager_certificate_size']),
                'CSU_EXPECTED_HASH='+c['manager_certificate_sha256'], '-j'+str(args.jobs)]
        if args.arch=='x86_64':cmd += ['CONFIG_CSU_X86_PATCH_SYSCALL_DISPATCHER=y']
        print('Building',args.arch,kmi,flush=True)
        (out/'command.json').write_text(json.dumps(cmd,indent=2))
        with (out/'build.log').open('w') as log:
            subprocess.run(cmd, env=env, stdout=log, stderr=subprocess.STDOUT, check=True)
        module = work/'kernel/claudsu.ko'
        # Check symbols against the actual target vmlinux, not the device kernel.
        if (kdir/'vmlinux').exists():
            checker=out/'check_symbol'
            subprocess.run(['/usr/bin/clang',str(ROOT/'kernel/tools/check_symbol.c'),'-o',str(checker)],check=True)
            with (out/'symbols.log').open('w') as log:
                subprocess.run([str(checker),str(module),str(kdir/'vmlinux')],stdout=log,stderr=subprocess.STDOUT,check=True)
        subprocess.run([str(llvm/'llvm-strip'),'-d',str(module)],check=True)
        machine, info = modinfo(module)
        assert info['name']=='claudsu' and info['claudsu_source_hash']==fingerprint
        assert info['claudsu_kmi']==kmi and info['claudsu_certificate']==c['manager_certificate_sha256']
        assert machine=={'aarch64':183,'x86_64':62}[args.arch]
        dest = out/(kmi+'_claudsu.ko')
        shutil.copyfile(module,dest)
        (out/'result.json').write_text(json.dumps({'source':fingerprint,'sha256':hashlib.sha256(dest.read_bytes()).hexdigest(),'modinfo':info},indent=2))
        if source_hash()!=fingerprint:
            raise RuntimeError('Source changed during build. Discard results and rebuild the whole matrix.')
        print('Built',args.arch,kmi,dest.stat().st_size,flush=True)
    print('Requested matrix complete. Stage only after verifying every required KMI.',flush=True)


if __name__=='__main__':
    try:
        main()
    except (RuntimeError,OSError,ValueError,subprocess.CalledProcessError) as e:
        print('BUILD BLOCKED:',e,file=sys.stderr)
        raise SystemExit(1)
