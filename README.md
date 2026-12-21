# Folio

Ev's e-reader (package `com.ev.folio`, no permissions, fully offline): EPUB, PDF, TXT, Markdown, Word, Excel and PowerPoint; linked folders read in place, shelves and series, highlights, search, footnotes, an EPUB Optimizer (junk pages, contents repair, image shrinking, metadata clean-up) and a full in-file metadata editor.

**Latest release: 3.0.1 (versionCode 35).** Complete source.

Layout: `src/com/ev/folio/` (`LibraryActivity`, `ReaderActivity`, `Store`, `Sync`, `Importer`, `Epub`, Office readers, pure-Java EPUB tools `EpubOptimizer`/`EpubWriter`/`OpfMeta`, `BookEdit`), `assets/` reader JS/CSS, `res/`, `art/`, `test/` (see `test/README.md`). Notes and release history: [`docs/folio-notes.md`](docs/folio-notes.md).

## Build

`TC=/home/claude/tc tools/toolchain.sh` (pinned downloads from GitHub and PyPI; the older `tools/setup-toolchain.sh` also works), restore the key, then `TC=... KEY=folio.p12 KEY_PASS=... VC=21 VN=2.2 ./build.sh` (output in `out/`). Sign only with the saved Folio key (certificate pinned in `signing-cert.sha256`); never create a new key, and if the saved one can't be found, stop and ask. No lambdas or method references (dx).

## Signing key

Not in this repository, on purpose. Every release must be signed with the same key to install over the previous one and keep data. The key and its password are kept in the Apps project files on claude.ai (knowledge/claude/: `folio-signing-key.md`). Build scripts read the password from a file or `KEY_PASS`; none is stored here.

## Building

Gradle-free, no Android SDK. Set up the toolchain described in [`docs/android-build-toolchain.md`](docs/android-build-toolchain.md) (dx, zipalign, android.jar, aapt2, apksig, all from GitHub/PyPI), restore the key, then run the build script as shown above. Conventions shared by all of Ev's apps (target device, versioning, look) are in [`docs/app-conventions.md`](docs/app-conventions.md); the default palette is in [`docs/noctilucent-zen-palette.md`](docs/noctilucent-zen-palette.md).

Target: Pixel 10 on GrapheneOS, sideloaded APK.

## Releasing (Obtainium)

Installs and updates come from this repo's GitHub Releases, which Obtainium watches (add the app in Obtainium with this repo's URL).

1. Bump the version in `AndroidManifest.xml` (`versionCode` must go up).
2. Build and sign with the same key as every earlier release (see Signing key). A different key can't install over the old app.
3. Commit the APK as `releases/Folio-<version>.apk`, with optional notes in `releases/notes-<version>.md`, along with the source changes. Move the previous APK to `archive/` or delete it.
4. Push to `main`. `.github/workflows/release.yml` creates release `v<version>` with the APK attached, and Obtainium offers the update.

### Releasing from GitHub (no key on your computer)

GitHub can build and sign a release itself, so any assistant (Claude, ChatGPT/Codex) or a person can ship from the repository alone:

1. Bump `android:versionCode` and `android:versionName` in `AndroidManifest.xml`, add `releases/notes-<version>.md`, and push to `main`.
2. Run **Actions > Build and sign release > Run workflow** on `main`. It sets up the toolchain (`tools/toolchain.sh`, pinned downloads), restores the key from the repository secrets `FOLIO_KEYSTORE_B64` and `FOLIO_KEYSTORE_PASSWORD`, runs `build.sh` (which refuses any key but the pinned one), commits `releases/Folio-<version>.apk` in place of the previous APK, and starts the publish workflow.
3. Tick **dry run** to only build and sign, with nothing committed or published.

The secrets hold the same saved key as above. If they are missing the workflow stops; never replace them with a new key.
