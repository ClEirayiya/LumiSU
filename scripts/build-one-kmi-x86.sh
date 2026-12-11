#!/bin/bash
# Repo copy of the ClaudSU per-KMI build driver. CSU_REPO defaults to this checkout
# when run on WSL; override CSU_REPO/CSU_WORK/JOBS from the environment as needed.
# Build claudsu.ko for ONE KMI against its x86_64 GKI tree, then stage into the repo.
# Usage: build-one-kmi-x86.sh <kmi>
# Mirrors build-one-kmi.sh, but: ARCH=x86_64, tree=$HOME/gki-<kmi>-x86_64,
# CONFIG_CSU_X86_PATCH_SYSCALL_DISPATCHER=y, and stage -> userspace/csud/bin/x86_64/
set -uo pipefail

KMI="${1:?usage: build-one-kmi-x86.sh <kmi>}"
REPO="${CSU_REPO:-/mnt/e/ClaudSU/full/ClaudSU}"
WORK="${CSU_WORK:-$HOME/claudsu-build-x86-$KMI}"
JOBS="${JOBS:-8}"
TREE="$HOME/gki-$KMI-x86_64"

export ARCH=x86_64
export HOSTCC=clang HOSTCXX=clang++

if [ -f "$TREE/scripts/Makefile.clang" ]; then
  TC_MODE="llvm"
  export LLVM=1 LLVM_IAS=1
  TC_ARGS=()
else
  TC_MODE="legacy"
  export CROSS_COMPILE=x86_64-linux-gnu-
  TC_ARGS=(CC=clang LD=ld.lld AR=llvm-ar NM=llvm-nm OBJCOPY=llvm-objcopy
           OBJDUMP=llvm-objdump STRIP=llvm-strip READELF=llvm-readelf)
fi

log() { echo "[$KMI/x86_64] $*"; }

[ -f "$TREE/Makefile" ] || { log "MISSING TREE $TREE"; exit 2; }
cd "$TREE" || exit 2
log "tree=$TREE toolchain=$TC_MODE"

# ---- 1. config + prepare -------------------------------------------------
if [ ! -f include/generated/autoconf.h ] || [ ! -f .config ] \
   || ! grep -q '^CONFIG_CC_IS_CLANG=y' .config; then
  log "gki_defconfig + modules_prepare"
  make -s mrproper >/dev/null 2>&1
  make -j"$JOBS" "${TC_ARGS[@]}" gki_defconfig > "prepare-x86-$KMI.log" 2>&1 \
    || { log "defconfig FAILED"; tail -20 "prepare-x86-$KMI.log"; exit 3; }
  # LTO off: the module is built out-of-tree and LTO would need the full vmlinux.
  ./scripts/config -d LTO_CLANG -e LTO_NONE -d LTO_CLANG_THIN -d LTO_CLANG_FULL >/dev/null 2>&1
  if [ "$KMI" = "android16-6.12" ] || [ "$KMI" = "android17-6.18" ]; then
    ./scripts/config -e CFI_ICALL_NORMALIZE_INTEGERS >/dev/null 2>&1
  fi
  make -j"$JOBS" "${TC_ARGS[@]}" olddefconfig >> "prepare-x86-$KMI.log" 2>&1 || true
  make -j"$JOBS" "${TC_ARGS[@]}" modules_prepare >> "prepare-x86-$KMI.log" 2>&1 \
    || { log "modules_prepare FAILED"; grep -E 'error:|Error [0-9]' "prepare-x86-$KMI.log" | head -15; exit 4; }
else
  log "tree already prepared"
fi

# ---- 2. SELinux generated headers ---------------------------------------
rm -f security/selinux/flask.h security/selinux/av_permissions.h
GEN_SRC=""
for cand in security/selinux/genheaders.c scripts/selinux/genheaders/genheaders.c; do
  [ -f "$cand" ] && { GEN_SRC="$cand"; break; }
done
[ -n "$GEN_SRC" ] || { log "no genheaders source found"; exit 5; }
log "compiling genheaders from $GEN_SRC"
clang -O2 -I security/selinux/include -o /tmp/genheaders-x86-"$KMI" "$GEN_SRC" \
  || { log "genheaders compile FAILED"; exit 6; }
/tmp/genheaders-x86-"$KMI" security/selinux/flask.h security/selinux/av_permissions.h \
  || { log "genheaders run FAILED"; exit 7; }
[ -s security/selinux/flask.h ] || { log "flask.h empty"; exit 8; }
log "flask.h $(grep -c '#define SECCLASS_' security/selinux/flask.h) classes"

# ---- 3. module build -----------------------------------------------------
FP=$(python3 "$REPO/scripts/verify_lkm_provenance.py" --root "$REPO" --print-hash) || exit 9
VC=$(python3 -c "import json;print(json.load(open('$REPO/claudsu-build.json'))['version_code'])")
PKG=$(python3 -c "import json;print(json.load(open('$REPO/claudsu-build.json'))['manager_package'])")
SIG=$(python3 -c "import json;print(json.load(open('$REPO/claudsu-build.json'))['manager_certificate_sha256'])")
SZ=$(python3 -c "import json;print(json.load(open('$REPO/claudsu-build.json'))['manager_certificate_size'])")

rm -rf "$WORK"; mkdir -p "$WORK"
cp -a "$REPO/kernel" "$WORK/kernel"
cp -a "$REPO/uapi" "$WORK/uapi"

SRCARG="src=$WORK/kernel"
[ "$KMI" = "android17-6.18" ] && SRCARG="MO=$WORK/kernel"

log "building module (fp=${FP:0:12}…)"
make -C "$TREE" M="$WORK/kernel" "$SRCARG" modules \
  "${TC_ARGS[@]}" CONFIG_CSU=m CONFIG_CSU_X86_PATCH_SYSCALL_DISPATCHER=y \
  CSU_VERSION="$VC" CSU_SOURCE_HASH="$FP" CSU_KMI="$KMI" \
  CSU_PACKAGE_NAME="$PKG" CSU_EXPECTED_SIZE="$SZ" CSU_EXPECTED_HASH="$SIG" \
  KBUILD_MODPOST_WARN=1 -j"$JOBS" > "module-x86-$KMI.log" 2>&1
rc=$?
MOD="$WORK/kernel/claudsu.ko"
if [ $rc -ne 0 ] || [ ! -f "$MOD" ]; then
  log "BUILD FAILED rc=$rc"
  grep -E 'error:|Error [0-9]|fatal' "module-x86-$KMI.log" | head -20
  exit 10
fi

log "built $(stat -c%s "$MOD") bytes; stripping"
llvm-strip -d "$MOD" || exit 11

# ---- 4. verify modinfo ---------------------------------------------------
python3 - "$MOD" "$KMI" "$FP" "$REPO/scripts" <<'PY'
import sys
sys.path.insert(0, sys.argv[4])
from verify_lkm_provenance import modinfo
from pathlib import Path
p, kmi, fp = sys.argv[1], sys.argv[2], sys.argv[3]
machine, info = modinfo(Path(p))
ok = True
for key, want in (("name","claudsu"),("claudsu_source_hash",fp),("claudsu_kmi",kmi)):
    got = info.get(key)
    if got != want:
        print(f"  MISMATCH {key}: got={got!r} want={want!r}"); ok = False
vm = info.get("vermagic","")
if not vm.startswith(kmi.split("-",1)[1] + "."):
    print(f"  BAD VERMAGIC {vm!r}"); ok = False
print(f"  machine={machine} vermagic={vm}")
print(f"  size={Path(p).stat().st_size}")
sys.exit(0 if ok else 1)
PY
[ $? -ne 0 ] && { log "MODINFO CHECK FAILED"; exit 12; }

# ---- 4b. fatal: no undefined csu_ symbols -------------------------------
UNDEF=$(llvm-nm -u "$MOD" | grep -E 'csu_' || true)
if [ -n "$UNDEF" ]; then
  log "UNDEFINED SYMBOLS in claudsu.ko (would fail at insmod):"
  printf '%s\n' "$UNDEF" | head -20
  exit 13
fi

# ---- 5. stage ------------------------------------------------------------
mkdir -p "$REPO/userspace/csud/bin/x86_64"
cp -f "$MOD" "$REPO/userspace/csud/bin/x86_64/${KMI}_claudsu.ko"
log "staged -> userspace/csud/bin/x86_64/${KMI}_claudsu.ko"
exit 0
