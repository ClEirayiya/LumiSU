# Release checklist

The manager app reads `https://api.github.com/repos/ClEirayiya/LumiSU/releases/latest`,
so a release is the only thing that has to be published for every installed copy to
see a new version. GitHub Actions cannot sign the APK here (the release keystore is
not a repository secret), so the APK is built locally and uploaded by hand.

## 1. Build

1. Set the version in `claudsu-build.json`: `version_code`, `version_name`, `build`,
   `kernel_version_code`, `manager_version_code`. Keep `version_name` at
   `<major>.<minor>.<patch>-test` — the GitHub tag is derived from it and the app
   folds the same three numbers into its version code.
2. Rebuild **all** kernel modules. `claudsu-build.json` takes part in the source
   hash, and the daemon refuses to package a module whose recorded hash differs:

   ```sh
   python3 scripts/verify_lkm_provenance.py --root . --print-hash
   for kmi in android12-5.10 android13-5.10 android13-5.15 android14-5.15 \
              android14-6.1 android15-6.6 android16-6.12 android17-6.18; do
     JOBS=8 ./scripts/build-one-kmi.sh "$kmi"
     JOBS=8 ./scripts/build-one-kmi-x86.sh "$kmi"
   done
   python3 scripts/check_consistency.py
   ```

3. Build `csuinit` and `libcsud.so` for aarch64 and x86_64, and leave the
   `<so>.build.json` sidecar next to each library.
4. Build the APK with the printed source hash:

   ```sh
   cd manager
   ./gradlew :app:assembleRelease -PcsuSourceHash=<source hash> \
     -PKEYSTORE_FILE=<keystore> -PKEYSTORE_PASSWORD=<password> \
     -PKEY_ALIAS=<alias> -PKEY_PASSWORD=<password>
   ```

5. Verify the signature and note size + SHA-256:

   ```sh
   apksigner verify --print-certs --verbose <apk>
   sha256sum <apk>
   stat -c%s <apk>
   ```

## 2. Publish

1. Create a **normal release** (drafts and prereleases are skipped by
   `/releases/latest`). Tag: `v<version_name>`, e.g. `v1.0.31-test`.
2. Attach the APK as a release asset.
3. Put the machine-readable lines into the release body — the app reads them
   line by line, key before the first colon, case-insensitive:

   ```
   version_code: 1000031
   sha256: 04726daa5186653bae9763462f0e57c4601ffd0e9a969b98abb20d80236cea65
   size: 31091694
   ```

   `version_code` is mandatory (a release body without it falls back to the tag
   numbers). `sha256` and `size` are passed to the download manager so it can
   reject a truncated or tampered file. Add `mandatory: 1` to force the update.
4. Do not upload a file renamed with spaces or non-ASCII characters: the download
   allow-list only accepts
   `https://github.com/<owner>/<repo>/releases/download/<tag>/<file>`.

## 3. Check

```sh
curl -s https://api.github.com/repos/ClEirayiya/LumiSU/releases/latest \
  | python3 -c "import json,sys; d=json.load(sys.stdin); print(d['tag_name'], d['prerelease']); [print(a['name'], a['size'], a['browser_download_url']) for a in d['assets']]"
```

Then open the manager: Home should show the update card with the new version.
A release whose `version_code` is not greater than the installed one is ignored,
so a mistaken re-tag cannot nag users to downgrade.
