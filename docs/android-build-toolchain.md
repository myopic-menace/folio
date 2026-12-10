# Android build toolchain (no SDK)

Recipe reconstructed from the Prism, Habits, Folio, Nona and Engram builds. Reuse it instead of rebuilding from scratch. Verify each step in the current sandbox, since hosts and tools can change.

## Network facts
- Blocked: dl.google.com, maven.google.com, services.gradle.org (so no Android SDK, Gradle or Google Maven).
- Reachable: GitHub (clone, raw.githubusercontent.com), PyPI, npm.

## Components
1. **dx.jar and zipalign**: clone `GrapheneOS/platform_prebuilts_build-tools` (sparse: `common/framework/dx.jar`, `linux-x86/bin/zipalign`, `linux-x86/lib64/libc++.so`). zipalign needs that libc++.so on `LD_LIBRARY_PATH`. `chmod +x` zipalign after checkout.
2. **android.jar** (framework stubs to compile against): clone `Reginer/aosp-android-jar` (sparse, `--filter=blob:none`), use `android-{N}/android.jar`.
3. **apksig** (signing): clone `GrapheneOS/platform_tools_apksig` and compile locally, excluding files matching `kms/(gcp|aws)/` (they need unavailable dependencies).
4. **Sign.java**: small wrapper around the compiled apksig classes that both signs and verifies. Keystore is PKCS12, created once with `keytool -genkeypair`. Use a hex password (a password starting with `-` breaks keytool arguments).
5. **aapt2**: `pip download aapt2` from PyPI, then take `aapt2/bin/Linux/aapt2` from the wheel (`chmod +x`). The PyPI aapt2 (2.19) **cannot read the android-35/36 jar's resource table**: link resources with `-I android-34/android.jar` and still set `--target-sdk-version 36`; compile Java against android-36.
6. Earlier apps (Prism, Folio) used custom Python or Java replacements for the resource compiler and dex step. The later apps (Habits, Nona, Engram) use a Gradle-free `build.sh` around the tools above.
7. **org.json for JVM tests**: android.jar's org.json is stubs ("Stub!"). Compile Android's own org.json source, or `stleary/JSON-java` (same API), once and put the classes first on the test classpath.
8. dx: compile Java with `-source 8 -target 8` and avoid lambdas (use anonymous classes).

## Build flow
`build.sh`: compile resources and manifest, compile Java against android.jar, then (Habits 5.0+) run `tools/check_icons.py` (every icon name in the code exists) and the JVM logic tests in `test/` — the build stops if either fails — then dex, package, zipalign, sign with the one keystore, and verify. Engram also validates and zips its built-in course and runs Node logic tests.

## Verification without a device
- `androguard` (`pip install androguard`; call `from loguru import logger; logger.remove()` first to silence logging) to read package info, activities, dex classes and resources.
- `aapt dump badging` to confirm package name and version; `aapt2 dump xmltree --file AndroidManifest.xml` to check components.
- Decompiled-bytecode inspection and JVM unit tests for logic. Keep logic in plain-Java classes (no Android imports) so it's testable.
- Playwright/Chromium for any WebView or HTML UI. Engram's UI is a web app with a preview server (`tools/preview.py`), so whole lessons can be played end to end in Chromium at 412×900.

## Known pitfalls
- Don't call `getInsetsController()` before the window is built (crash on launch, Android 17 / API 37).
- WebView network-permission handling can crash when opening books (Folio 1.0.3).
- Cache bitmaps per widget row, not in a shared cache, or widget rings shift out of line (Habits 3.2.2).
- A view with match_parent height inside a wrap_content FrameLayout stretches the parent to full screen (Habits 3.2 tab bubble).
- Keep a crash-report screen in new apps; it makes the first on-device failure diagnosable.
- targetSdk 36: `onBackPressed` is no longer called (predictive back). Register an `OnBackInvokedCallback` (Engram does).
- WebView `addJavascriptInterface` objects are visible to iframes too; Engram guards its bridge with a per-page-load token only the main frame receives.
- Source and signing keys don't persist between sessions: store them as project docs (Engram: `engram-source`, `engram-signing-key`).
