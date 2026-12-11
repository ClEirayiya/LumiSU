fn main() {
    let root =
        std::path::PathBuf::from(std::env::var_os("CARGO_MANIFEST_DIR").unwrap()).join("../..");
    println!("cargo:rerun-if-changed={}", root.display());
    let result = std::process::Command::new("python3")
        .arg(root.join("scripts/verify_lkm_provenance.py"))
        .arg("--print-hash")
        .output()
        .expect("python3 required for source fingerprint");
    assert!(
        result.status.success(),
        "Cannot determine source fingerprint"
    );
    let fingerprint = String::from_utf8(result.stdout).unwrap();
    println!("cargo:rustc-env=CSU_SOURCE_HASH={}", fingerprint.trim());
    // Fix getauxval linking issue for aarch64-unknown-linux-musl
    // The compiler_builtins crate needs getauxval from libc, but due to link order
    // issues, we need to link libc again at the end
    let target = std::env::var("TARGET").unwrap();

    if target == "aarch64-unknown-linux-musl" || target == "x86_64-unknown-linux-musl" {
        // Link libc at the end to resolve symbols from compiler_builtins
        println!("cargo:rustc-link-arg=-lc");
    }
}
