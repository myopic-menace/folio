# Folio

Ev's e-reader (package `com.ev.folio`, no permissions, fully offline): EPUB, PDF, TXT, Markdown, Word, Excel and PowerPoint; linked folders read in place, shelves and series, highlights, search, footnotes, an EPUB Optimizer (junk pages, contents repair, image shrinking, metadata clean-up) and a full in-file metadata editor.

**Latest release: 1.8.3 (versionCode 18).** Complete source.

Layout: `src/com/ev/folio/` (`LibraryActivity`, `ReaderActivity`, `Store`, `Sync`, `Importer`, `Epub`, Office readers, pure-Java EPUB tools `EpubOptimizer`/`EpubWriter`/`OpfMeta`, `BookEdit`), `assets/` reader JS/CSS, `res/`, `art/`, `test/` (see `test/README.md`). Notes and release history: [`docs/folio-notes.md`](docs/folio-notes.md).

## Build

`tools/setup-toolchain.sh` (GitHub and PyPI only), restore the key to `$T/folio.p12`, then `KEY_PASS=... VC=20 VN=2.1 ./build.sh` (output in `out/`). Sign only with the saved Folio key (certificate pinned in `signing-cert.sha256`); never create a new key, and if the saved one can't be found, stop and ask. No lambdas or method references (dx).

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
