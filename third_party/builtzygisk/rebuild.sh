#!/usr/bin/env bash
# Run in Linux/WSL. All generated sources, targets and outputs stay outside the repository.
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd -P)
repo=$(cd "$here/../.." && pwd -P)
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to Android NDK r27c}"
: "${BUILD_DIR:?Set BUILD_DIR to a new directory outside the repository}"
case "$(realpath -m "$BUILD_DIR")/" in "$repo/"*) echo 'BUILD_DIR must be outside the repository' >&2; exit 2;; esac
if [[ -e "$BUILD_DIR" ]]; then echo 'BUILD_DIR already exists; choose a new directory' >&2; exit 2; fi
python3 "$here/verify.py" --inputs-only
mkdir -p "$BUILD_DIR/source" "$BUILD_DIR/output"
BUILD_DIR=$(cd "$BUILD_DIR" && pwd -P)
src=$BUILD_DIR/source
input=$here/source-inputs
tar -xzf "$input/NyaZygisk-v2.7.tar.gz" -C "$src" --strip-components=1
for item in bhook:bhook-4e0559b lsplt:lsplt-a89012e yukiplt:yukiplt-192e931 dobby:dobby-c1da031 rv64hook:rv64hook-de3f6df; do
 name=${item%%:*}; archive=${item#*:}
 mkdir -p "$src/loader/src/external/$name"
 tar -xzf "$input/$archive.tar.gz" -C "$src/loader/src/external/$name" --strip-components=1
done
mkdir -p "$src/zygiskd/vendor/rustix"
tar -xzf "$input/rustix-ad62ff0.tar.gz" -C "$src/zygiskd/vendor/rustix" --strip-components=1
git -C "$src" init -q
git -C "$src" apply --check "$here/claudsu.patch"
git -C "$src" apply "$here/claudsu.patch"
cp "$input/zygiskd-Cargo.lock" "$src/zygiskd/Cargo.lock"
export ZKSU_VERSION=v2.7-1bb0d70-claudsu
export MIN_APATCH_VERSION=11107 MIN_KSU_VERSION=10940 MAX_KSU_VERSION=999999 MIN_MAGISK_VERSION=26402
export CARGO_TARGET_DIR=$BUILD_DIR/cargo-target
export RUSTFLAGS='-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--hash-style=both'
tools=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
for spec in arm64-v8a:aarch64-linux-android x86_64:x86_64-linux-android; do
 abi=${spec%%:*}; target=${spec#*:}
 cmake -S "$src/loader/src" -B "$BUILD_DIR/cmake-$abi" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DZKSU_VERSION="$ZKSU_VERSION" \
  '-DCMAKE_C_FLAGS=-Oz -flto -fvisibility=hidden -fno-stack-protector -fomit-frame-pointer -D__FILE__=__FILE_NAME__ -DWORK_DIRECTORY=/data/system/app_cache' \
  '-DCMAKE_CXX_FLAGS=-Oz -flto -fvisibility=hidden -fno-rtti -fno-exceptions -fno-stack-protector -fomit-frame-pointer -D__FILE__=__FILE_NAME__ -DWORK_DIRECTORY=/data/system/app_cache' \
  '-DCMAKE_SHARED_LINKER_FLAGS=-Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,--icf=safe -Wl,--strip-all -Wl,--pack-dyn-relocs=android' \
  '-DCMAKE_EXE_LINKER_FLAGS=-Wl,--exclude-libs,ALL -Wl,--gc-sections -Wl,--icf=safe -Wl,--strip-all -Wl,--pack-dyn-relocs=android'
 cmake --build "$BUILD_DIR/cmake-$abi" --target zygisk sys_bridge libzygisk_ptrace.so --parallel "${JOBS:-8}"
 linker_var=CARGO_TARGET_$(echo "$target" | tr '[:lower:]-' '[:upper:]_')_LINKER
 export "$linker_var=$tools/${target}29-clang"
 cargo build --manifest-path "$src/zygiskd/Cargo.toml" --release --locked --target "$target"
 mkdir -p "$BUILD_DIR/output/$abi"
 cp "$BUILD_DIR/cmake-$abi/libandroid_runtime_ext.so" "$BUILD_DIR/output/$abi/"
 cp "$BUILD_DIR/cmake-$abi/libsys_bridge.so" "$BUILD_DIR/output/$abi/"
 cp "$BUILD_DIR/cmake-$abi/libzygisk_ptrace.so" "$BUILD_DIR/output/$abi/zygisk-ptrace64"
 cp "$CARGO_TARGET_DIR/$target/release/zygiskd" "$BUILD_DIR/output/$abi/zygiskd64"
done
python3 "$here/verify.py" --built-output "$BUILD_DIR/output"
