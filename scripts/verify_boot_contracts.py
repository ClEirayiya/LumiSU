#!/usr/bin/env python3
"""Source-level boot contracts shared by the module, csud, init and JNI.
No device changes. Runtime module compatibility still needs target testing.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]

def text(name): return (ROOT / name).read_text()

def verify():
    checks = []
    for name in ('uapi/supercall.h','manager/app/src/main/cpp/uapi/supercall.h'):
        value = re.search(r'KERNEL_SU_UAPI_VERSION\s*=\s*(\d+)',text(name))[1]
        checks.append(('UAPI '+name,value))
    assert len({v for _,v in checks})==1,'JNI/kernel UAPI drift'
    assert '#include "uapi/' in text('userspace/csud/src/csu_uapi.h'),'daemon must bind shared UAPI'
    assert '/data/adb/csud' in text('kernel/runtime/csud.h')
    assert 'concatcp!(ADB_DIR, "csud")' in text('userspace/csud/src/defs.rs')
    assert '"csu_file"' in text('kernel/selinux/selinux.h')
    assert 'u:object_r:csu_file:s0' in text('userspace/csud/src/restorecon.rs')
    assert '"csu"' in text('kernel/include/util.h') or '"csu"' in text('kernel/selinux/selinux.h')
    init=text('userspace/csuinit/src/init.rs')
    assert '"/claudsu.ko"' in init and '"/csu_config"' in init
    assert 'CString::from_vec_unchecked' not in init
    main=text('userspace/csuinit/src/main.rs')
    assert 'Ok(()) => unsafe' in main and 'execve(cstr!("/init"), argv, envp)' in main
    assert 'point_to_android_init(name)' in main
    assert 'strcmp(current->comm, "init")' in text('kernel/runtime/csud_integration.c')
    patcher=text('userspace/csud/src/boot_patch.rs')
    assert 'claudsu_boot_compat::prepare(' in patcher
    assert patcher.index('userspace preparation failed; boot partition was NOT written') < patcher.index('flash_partition(&bootdevice, &new_boot_bytes)')
    runtime=text('kernel/runtime/csud_integration.c')
    for stage, variant in (('post-fs-data','PostFsData'),('services','Services'),('boot-completed','BootCompleted')):
        assert stage in runtime and variant in text('userspace/csud/src/cli.rs')
    header=text('uapi/feature.h');kernel=text('kernel/policy/feature.c');daemon=text('userspace/csud/src/feature_id.rs')
    names=('SU_COMPAT','KERNEL_UMOUNT','SULOG','ADB_ROOT','SELINUX_HIDE','SHELL_SU_ADB_ONLY')
    for name,value in zip(names,(0,1,2,3,4,6)):
        assert re.search(r'CSU_FEATURE_'+name+r'\s*=\s*'+str(value)+r'\b',header)
        assert name.lower() in kernel and name.lower() in daemon
    print('BOOT_CONTRACTS_OK: shared UAPI, feature IDs, daemon path, SELinux type, init/module/config, boot stages, pre-flash userspace')

if __name__=='__main__':verify()