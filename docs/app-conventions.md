# App conventions

Rules that apply to every app in this project.

## Target and delivery
- Device: Pixel 10 running the latest GrapheneOS.
- Deliver a directly downloadable signed APK. No GitHub or other accounts for him to set up.
- Every release is signed with the same key so it installs over the previous one and keeps data. Never ship the keystore in a source zip.
- Send source code as a zip only when he asks.
- Test as far as possible without a device (decompiled-bytecode checks, JVM tests, Playwright). Say plainly when something could not be run on a phone.

## Look and feel
- Default palette: Noctilucent Zen (`noctilucent-zen-palette`), glassy: translucent surfaces, soft light borders, teal-to-plum gradient top to bottom.
- Exceptions are named per app (Nona uses Aurora Alloy).
- Bundled fonts are fine (Ev, Dec 15 2026). Moonglass (2.8) bundles Bai Jamjuree 400/500/600 (OFL) in `assets/fonts`; Skyglass's Sora and Inter are gone.
- No auto-generated matching wallpapers or time-of-day color shifts (Prism).

## Working style
- Give suggestions as a numbered list so he can reply with numbers.
- He often approves several ideas per round.
- Keep replies short. After a build: version, how it installs, what changed.
- He reports bugs briefly ("it crashed", "not lined up"); diagnose the root cause without a clarifying round.

## Versioning
- Semantic-ish: major for redesigns or big feature sets, minor for features, patch for fixes.
- A release should install over the previous one and keep progress and data.
