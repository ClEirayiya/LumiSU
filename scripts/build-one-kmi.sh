#!/bin/bash
# Repo copy of the ClaudSU per-KMI build driver. CSU_REPO defaults to this checkout
# when run on WSL; override CSU_REPO/CSU_WORK/JOBS from the environment as needed.
# Build claudsu.ko for ONE KMI against its GKI tree, then stage it into the repo.
# Usage: build-one-kmi.sh <kmi>   e.g. build-one-kmi.sh android14-6.1
#
# Per-tree differences handled here:
#   - tree path: android15-6.6 lives at ~/gki-common, the rest at ~/gki-<kmi>
#   - toolchain: 5.10 predates scripts/Makefile.clang, so LLVM=1 is ignored there
#     and clang would compile for the x86_64 host (asm x0/x1 unknown). Those trees
#     use the legacy path: CROSS_COMPILE + explicit LLVM binutils, which is what
#     makes kbuild pass --target=aarch64-linux-gnu to clang.
#   - genheaders: compiled by hand from whichever source layout the tree has
#     (scripts/selinux/genheaders/genheaders.c <=6.12, security/selinux/genheaders.c
#     on 6.18). kbuild's hostprog target is unreliable for external-module use.
#   - 6.18 uses MO= instead of src= for the external module build
set -uo pipefail

KMI="${1:?usage: build-one-kmi.sh <kmi>}"
REPO="${CSU_REPO:-/mnt/e/ClaudSU/full/ClaudSU}"
WORK="${CSU_WORK:-$HOME/claudsu-build-$KMI}"
JOBS="${JOBS:-6}"

if [ "$KMI" = "android15-6.6" ]; then
  TREE="$HOME/gki-common"
else
  TREE="$HOME/gki-$KMI"
fi

export ARCH=arm64
export HOSTCC=clang HOSTCXX=clang++

# Toolchain selection: modern trees understand LLVM=1; 5.10 does not.
if [ -f "$TREE/scripts/Makefile.clang" ]; then
  TC_MODE="llvm"
  export LLVM=1 LLVM_IAS=1
  TC_ARGS=()
else
  TC_MODE="legacy"
  export CROSS_COMPILE=aarch64-linux-gnu-
  TC_ARGS=(CC=clang LD=ld.lld AR=llvm-ar NM=llvm-nm OBJCOPY=llvm-objcopy
           OBJDUMP=llvm-objdump STRIP=llvm-strip READELF=llvm-readelf)
fi

log() { echo "[$KMI] $*"; }

[ -f "$TREE/Makefile" ] || { log "MISSING TREE $TREE"; exit 2; }
cd "$TREE" || exit 2
log "tree=$TREE toolchain=$TC_MODE"

# ---- 1. config + prepare -------------------------------------------------
if [ ! -f include/generated/autoconf.h ] || [ ! -f .config ] \
   || ! grep -q '^CONFIG_CC_IS_CLANG=y' .config; then
  log "gki_defconfig + modules_prepare"
  make -s mrproper >/dev/null 2>&1
  make -j"$JOBS" "${TC_ARGS[@]}" gki_defconfig > "prepare-$KMI.log" 2>&1 \
    || { log "defconfig FAILED"; tail -20 "prepare-$KMI.log"; exit 3; }
  make -j"$JOBS" "${TC_ARGS[@]}" modules_prepare >> "prepare-$KMI.log" 2>&1 \
    || { log "modules_prepare FAILED"; grep -E 'error:|Error [0-9]' "prepare-$KMI.log" | head -15; exit 4; }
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
clang -O2 -I security/selinux/include -o /tmp/genheaders-"$KMI" "$GEN_SRC" \
  || { log "genheaders compile FAILED"; exit 6; }
/tmp/genheaders-"$KMI" security/selinux/flask.h security/selinux/av_permissions.h \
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
  "${TC_ARGS[@]}" CONFIG_CSU=m CSU_VERSION="$VC" CSU_SOURCE_HASH="$FP" CSU_KMI="$KMI" \
  CSU_PACKAGE_NAME="$PKG" CSU_EXPECTED_SIZE="$SZ" CSU_EXPECTED_HASH="$SIG" \
  KBUILD_MODPOST_WARN=1 -j"$JOBS" > "module-$KMI.log" 2>&1
rc=$?
MOD="$WORK/kernel/claudsu.ko"
if [ $rc -ne 0 ] || [ ! -f "$MOD" ]; then
  log "BUILD FAILED rc=$rc"
  grep -E 'error:|Error [0-9]|fatal' "module-$KMI.log" | head -20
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

# ---- 4b. fatal: the module must not carry undefined csu_ symbols --------
# KBUILD_MODPOST_WARN=1 is needed (no vmlinux in these trees), but it turns
# undefined references into warnings.  A claudsu.ko that references a csu_*
# symbol nobody defines builds fine and only fails at insmod on the device,
# which is silent userspace-wise but leaves the phone without root.
UNDEF=$(llvm-nm -u "$MOD" | grep -E 'csu_' || true)
if [ -n "$UNDEF" ]; then
  log "UNDEFINED SYMBOLS in claudsu.ko (would fail at insmod):"
  printf '%s\n' "$UNDEF" | head -20
  exit 13
fi

# ---- 5. stage ------------------------------------------------------------
cp -f "$MOD" "$REPO/userspace/csud/bin/aarch64/${KMI}_claudsu.ko"
log "staged -> userspace/csud/bin/aarch64/${KMI}_claudsu.ko"

# ---- 6. NoMount (a second module, built from the same tree) --------------
# NoMount is vendored verbatim (GPL-3.0, same licence as this repo) and is a
# module of its own: it imports the GKI VFS namespaces and is not part of
# claudsu.ko. It is built out of $WORK so the repo stays clean, and a failure
# here is reported but does not lose the claudsu.ko we just built.
NM_SRC="$WORK/nomount"
rm -rf "$NM_SRC"; mkdir -p "$NM_SRC"
cp -a "$REPO/userspace/nomount/src/." "$NM_SRC/"
# 6.18 split kbuild external-module args: M= is the source dir and MO= the
# output dir. Passing MO= alone leaves KBUILD_EXTMOD unset and kbuild then
# builds the in-tree kernel instead of our module.
NMARGS=("M=$NM_SRC")
[ "$KMI" = "android17-6.18" ] && NMARGS+=("MO=$NM_SRC")
log "building nomount.ko"
make -C "$TREE" "${NMARGS[@]}" CONFIG_NOMOUNT=m KBUILD_MODPOST_WARN=1 \
  "${TC_ARGS[@]}" modules -j"$JOBS" > "nomount-$KMI.log" 2>&1
if [ -f "$NM_SRC/nomount.ko" ]; then
  llvm-strip -d "$NM_SRC/nomount.ko"
  mkdir -p "$REPO/userspace/csud/bin/aarch64/nomount"
  cp -f "$NM_SRC/nomount.ko" "$REPO/userspace/csud/bin/aarch64/nomount/nomount-$KMI.ko"
  log "staged -> userspace/csud/bin/aarch64/nomount/nomount-$KMI.ko ($(stat -c%s "$NM_SRC/nomount.ko") bytes)"
else
  log "NOMOUNT BUILD FAILED"
  grep -E 'error:|Error [0-9]|fatal' "nomount-$KMI.log" | head -12
fi
exit 0
