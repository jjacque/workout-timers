# Simple Workout Timers Manager

Android app (Kotlin, Jetpack Compose, min SDK 26).

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="18%" alt="Sequences">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="18%" alt="Sequence editor">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="18%" alt="Running a workout">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="18%" alt="Timers">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="18%" alt="Week plan">
</p>

- **Timer**: name, background color, duration (min:sec).
- **Sequence**: ordered list of timers and series.
- **Serie**: a sequence repeated N times (can be nested; loops are blocked).
- **Run**: full-screen colored countdown, beeps last 3 s + at each step end, vibration, screen kept on.
  Controls: previous, pause, next, quit.
  Runs in a foreground service (wake lock + ongoing notification with Pause/Next/Stop), so it keeps
  going with the screen off or the app in the background.

Week tab: Monday-Sunday, each day holds any number of sequences (added with +, removed with ✕).
Each entry can have a label shown in front of the sequence name ("Morning · Workout", "10AM · …"): type it when adding, or tap an entry to change it. ▶ on an entry runs that sequence. Today is highlighted.
The plan is included in YAML export/import and sharing (`week:` section).

History: every run played to the end is logged (sequence, date, duration). The Week tab shows your current and best streak (consecutive days with a finished run), runs this week and the total, and a ✓ next to planned entries already done that day. ⋮ → History lists the runs and can clear them. The log stays on the device (`history.json`): it is not part of YAML export/import.

Editing: timers and sequences open in full-screen editors with a ✕ (discard) and ✓ (save) button.
Each list item has a ⋮ menu: Edit, Duplicate, Delete.

Guide (PDF): ⋮ → Add guide (PDF) stores one PDF describing your training program. A **Guide (PDF)** button then appears in the top bar to read it (double-tap to zoom 2x); in the reader, ⋮ replaces or removes it. It is global (not tied to a sequence, timer or day), stays on the device (`program.pdf`) and is not part of YAML export/import or Android backup. Max 30 MB.

Export / import: ⋮ menu on the home screen -> Export to file (YAML), Import from file
(add to existing or replace everything), Share (sends `workout-timers.yaml` as a file). Format example:

```yaml
version: 1
timers:
  - id: t1
    name: "Work"
    color: "#E53935"
    seconds: 40
sequences:
  - id: s1
    name: "Round"
    items:
      - timer: t1
      - serie: s1   # a serie references another sequence; loops are dropped on import
        times: 3
```

Data stored as JSON in the app's private storage. A sample workout is seeded on first launch.

## Release build

The release build is minified and resource-shrunk with R8. To get a **signed** APK, create a
keystore once (keep it and its passwords safe: losing it means you can never update the installed app):

```bash
keytool -genkeypair -v -keystore ~/workout-timers-release.jks -alias release \
  -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` at the repo root (git-ignored, never commit it):

```properties
storeFile=/home/you/workout-timers-release.jks
storePassword=...
keyAlias=release
keyPassword=...
```

With the default PKCS12 keystore (JDK 9+), keytool asks for only one password: set `keyPassword`
to the same value as `storePassword`.

and build:

```bash
./gradlew assembleRelease   # -> app/build/outputs/apk/release/info.jerli.workouttimers.apk
```

Without `keystore.properties` the same command produces an unsigned `info.jerli.workouttimers.apk`, which cannot
be installed. The application id and the Kotlin package are both `info.jerli.workouttimers`.

### Versioning

`versionName` and `versionCode` come from git tags named `vMAJOR.MINOR.PATCH`. To release:

```bash
git tag v1.2.3 && git push origin v1.2.3
./gradlew assembleRelease
```

`v1.2.3` gives versionName `1.2.3` and versionCode `10203` (`MAJOR*10000 + MINOR*100 + PATCH`, so
minor and patch must stay below 100). Builds after the tag get a name like `1.2.3-4-gabc1234`.
Without git or tags the build falls back to `0.0.0-<hash>` / `1`.

## Xiaomi HyperOS note

HyperOS kills background apps aggressively. For reliable screen-off timing: Settings > Apps >
Workout Timers > Battery saver = **No restrictions**, enable **Autostart**, and lock the app in
the recents screen. Allow notifications.

If the system kills the app during a workout anyway, the run cannot be resumed; the next launch
posts a "Workout interrupted" notification.

## Build

Open this folder in Android Studio (Koala or newer) and Run. Or from CLI with an Android SDK
installed (JDK 17+):

```bash
gradle wrapper --gradle-version 9.9.3
./gradlew assembleDebug
```

## AI assistance

This app was developed with AI assistance. Most of the code, tests, build and CI configuration, and
documentation were written with [Claude Code](https://claude.com/claude-code) (Anthropic's coding
agent), working from the maintainer's instructions. The maintainer directs the design and reviews
every change before it is merged. Commits written by the agent carry a `Co-Authored-By` trailer.

## License

Copyright (C) 2026 Jeremy Jacque

This program is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version. It is distributed in the hope that it will be
useful, but WITHOUT ANY WARRANTY. See [LICENSE](LICENSE) for the full text.

SPDX-License-Identifier: GPL-3.0-or-later

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).
