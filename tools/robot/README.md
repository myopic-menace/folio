# Robot tester

Before a release goes out, a robot installs the real, signed APK on an Android emulator and uses it like a person would. **"Publish release" runs it first and publishes only when it passes** (`.github/workflows/robot.yml`). It takes about 20 minutes. A pull request that brings an APK runs it too, so a problem shows before merging.

What it does:
1. **Tour.** Visits every screen named in `tour.json`, each time from the same fresh start, then tries the buttons it finds there, least-tried first.
2. **Phone changes.** Turns the phone, sets the largest text, switches light and dark, leaves and comes back, and lets Android close the app in the background.
3. **Update.** Installs the version people have now, then this one over it, and opens it.

What counts as a problem: a crash, a freeze, an error in the page, an empty screen, words like `undefined` or `NaN`, a screen it could not reach, and a screen back does not lead out of. Anything that could be the emulator being slow has to happen twice.

## When it fails
Open the run (Actions > Publish release, or Robot tester). The summary lists each problem with the steps before it. The `robot` files at the bottom have pictures, and the words on every screen (`*.txt`). They are in the job's log too: save it with `gh api repos/<owner>/<repo>/actions/jobs/<job id>/logs > log`, then `python3 tools/robot/report.py unpack log <folder>`.
- **The app is wrong:** fix it, build again and merge. The version number was never published, so it can be used again.
- **A screen has a new name or place:** change `tour.json` in the same pull request.
- **The emulator did not start:** run the failed job again.

Don't take the robot out of `release.yml` to get a release through.

## tour.json
A new screen needs a line here: `{ "name", "steps", "see", "explore" }`. `see` is a pattern that has to be on the screen after the steps, and `explore` is how many buttons to try there.

A step is the words on what to tap, found by scrolling if needed (`"Settings"`, a pattern with `"~^Sleep"`, the second one with `"Edit#2"`), or one of: `back`, `maybe:words` (tap it if it is there), `hold:words`, `see:pattern`, `type:text`, `swipe:up`, `play:20` (taps and swipes anywhere, for games), `at:50,80` and `holdat:50,80` (percent of the screen), `wait:500`, `shell:command`.

The rest: `home` (a pattern only the opening screen has), `setup` (steps on a new phone), `avoid` (buttons never to try), `oddWords`, `okErrors`, `errorFiles` (where the app keeps its own list of errors), `minutes`.

`Robot.java`, `run.sh` and `report.py` are the same in Lumen, Prism, Folio, Octave, Engram and Lull. Change one, copy it to the others. Only `tour.json` and `seed.sh` (made-up data to start with) belong to the app.
