#!/usr/bin/env bash
# Standalone tests only; never runs workspace cargo or Gradle.
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd -P)
repo=$(cd "$here/../.." && pwd -P)
: "${PATCHED_SOURCE:?Set PATCHED_SOURCE to rebuild.sh BUILD_DIR/source}"
: "${TEST_DIR:?Set TEST_DIR to a new external directory}"
case "$(realpath -m "$TEST_DIR")/" in "$repo/"*) echo 'TEST_DIR must be outside repository' >&2; exit 2;; esac
[[ ! -e "$TEST_DIR" ]] || { echo 'TEST_DIR already exists' >&2; exit 2; }
mkdir -p "$TEST_DIR"
rustc --edition 2024 --test "$repo/userspace/csud/src/builtin_zygisk_protocol.rs" -o "$TEST_DIR/protocol-tests"
"$TEST_DIR/protocol-tests"
mkdir -p "$TEST_DIR/root-probe/src"
cat > "$TEST_DIR/root-probe/Cargo.toml" <<'EOF'
[package]
name = "claudsu-zygisk-root-probe-contract"
version = "0.0.0"
edition = "2024"
[dependencies]
libc = "0.2"
EOF
cp "$PATCHED_SOURCE/zygiskd/src/root_impl/kernelsu.rs" "$TEST_DIR/root-probe/src/lib.rs"
cargo test --manifest-path "$TEST_DIR/root-probe/Cargo.toml"
python3 "$here/verify.py" --check-patch
