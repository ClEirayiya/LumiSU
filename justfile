alias bk := build_csud
alias bm := build_manager

build_csud:
    cross build --target aarch64-linux-android --release

build_manager: build_csud
    cp target/aarch64-linux-android/release/csud manager/app/src/main/jniLibs/arm64-v8a/libcsud.so
    cd manager && ./gradlew aDebug

clippy:
    cargo fmt
    cross clippy --target aarch64-linux-android --release
