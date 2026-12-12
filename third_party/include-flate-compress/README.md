# include-flate-compress (vendored patch)

Vendored copy of `include-flate-compress` 0.3.4 (Apache-2.0, https://github.com/SOF3/include-flate).

Only change: `FlateEncoder::new` now creates the zstd encoder at level 19 instead of level 0.
The upstream level 0 is the zstd default (~3), which made the `zstd` option of `rust-embed`
compress worse than deflate. Level 19 shrinks `userspace/csud`'s embedded binaries by about
0.7 MB per architecture without changing the runtime decoder.

It is wired in through `[patch.crates-io]` in the workspace `Cargo.toml`.