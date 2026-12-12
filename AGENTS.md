# AGENTS.md

Guidance for AI coding agents (and humans) working on this repo. See also
[CONTRIBUTING.md](CONTRIBUTING.md) and [README.md](README.md).

## What this is

Small Android app (Kotlin, Jetpack Compose, Material 3) for workout timers: build **timers**,
group them into **sequences**, repeat things as **series**, run them with sound/vibration in a
foreground service, plan sequences per weekday, and export/import/share everything as YAML.
Package and application id `info.jerli.workouttimers`, min SDK 26, compileSdk 37.1, targetSdk 36, license GPL-3.0-or-later.

## Build, test, lint

JDK 17 is required (the machine default may be Java 8). The Android SDK path goes in
`local.properties` (`sdk.dir=...`, git-ignored; never commit it).

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew lintDebug testDebugUnitTest assembleDebug   # same as CI
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n info.jerli.workouttimers/.MainActivity
```

Android lint **errors** fail the build; warnings do not. Unit tests live in `app/src/test`
(JVM only, no Android runtime): keep new logic testable there.

## Code map (`app/src/main/java/info/jerli/workouttimers/`)

| File | Role |
|---|---|
| `Model.kt` | Data types, `flatten()` (expands series into steps), cycle checks, helpers |
| `Store.kt` | JSON persistence in `filesDir/data.json` (`org.json`), first-run seed data |
| `AppViewModel.kt` | UI state (`mutableStateOf`); every mutation goes through `update {}` which saves |
| `Yaml.kt` | YAML export, `parseExport` import, and `MiniYaml` (tiny block-style reader) |
| `WorkoutService.kt` | `RunState` singleton + foreground service: ticking, beeps, vibration, notification |
| `MainActivity.kt` | Entry point and screen switching (`Screen` sealed interface, no nav library) |
| `HomeScreen.kt` | Tabs: Sequences, Timers, Week; item menus; export / import / share |
| `SequenceEditor.kt`, `TimerEditor.kt` | Full-screen editors working on a draft, saved by the tick |
| `History.kt` | `History` run log (`filesDir/history.json`, written by the service) and pure streak helpers |
| `ProgramPdf.kt` | Global program PDF (`filesDir/program.pdf`, not in YAML) and its `PdfRenderer` reader screen |
| `RunScreen.kt` | Display of `RunState`; sends commands to the service |

## Domain model

- `TimerDef` (name, ARGB color, seconds). `WorkoutSequence` holds an ordered `List<Item>`.
- `Item` is sealed: `TimerItem`, `TimerSerieItem` (one timer x N), `SerieItem` (another sequence x N).
- `AppData.week` is 7 lists (index 0 = Monday) of `WeekEntry(sequenceId, label)`.
- Sequences reference timers and other sequences **by id**; deleting something removes its
  references (see `AppViewModel`). Series must never form a loop (`dependsOn`, `eligibleSeries`).

## Conventions and gotchas

- **No extra dependencies** (JSON via `org.json`, YAML hand-written). Discuss before adding any.
- Adding or changing an `Item` type means updating every exhaustive `when` in `Model.kt`,
  `Store.kt`, `Yaml.kt`, `SequenceEditor.kt` and `AppViewModel.kt`. The compiler will point at them.
- **Keep saved data backward compatible.** `Store.parse` already accepts the older bare-string
  week format; do the same for any new field (use `opt*`, default values).
- YAML ids are file-local (`t1`, `s1`...); fresh UUIDs are generated on import. Old exports without
  newer sections (`week:`, labels) must keep importing. Extend `YamlTest` when touching this.
- Editors work on a local draft; nothing persists until the tick button. Cancel/back discards.
- The run lives in `WorkoutService`, not in Compose state, so it survives the screen turning off.
  The UI only reads `RunState` and sends intents.
- Tab order is Sequences, Timers, Week (chosen by the maintainer); keep it.
- GitHub Actions in `.github/workflows` are pinned to full commit SHAs with a same-line version comment
  (`uses: actions/checkout@<sha> # v7.0.1`). Keep that format for new actions; Dependabot then updates
  both the SHA and the comment.
- Gradle dependency verification is on (`gradle/verification-metadata.xml`) and the wrapper has a
  `distributionSha256Sum`. After changing a dependency or the Gradle version, regenerate with
  `./gradlew --write-verification-metadata sha256 --refresh-dependencies lintDebug testDebugUnitTest assembleDebug assembleRelease`
  and update the wrapper sum (published at `<distributionUrl>.sha256`).
- Target device is a Xiaomi on HyperOS, which kills background apps aggressively; see the README note.

## Git workflow

- `main` is protected: work on a branch and open a PR; never push to `main`.
- PRs are merged with **rebase and merge** only; branches are deleted after merge.
- Fill in `.github/PULL_REQUEST_TEMPLATE.md`. CI (lint, tests, debug build) needs the maintainer's
  approval to run and is skipped for docs/metadata-only changes.
- Add `Co-Authored-By` trailers to commits an agent wrote, as the tooling instructs.
