# Contributing

Thanks for your interest in Simple Workout Timers Manager! Bug reports, ideas and pull requests are welcome.

## Reporting bugs and ideas

Open an issue with what you expected, what happened, and your device / Android version. For
crashes, include the output of `adb logcat -d | grep -i workouttimers` if you can.

## Development setup

- JDK 17, Android SDK platform 37.1 and build-tools 36 (Android Studio sets this up for you).
- Build and run all checks:

  ```bash
  ./gradlew lintDebug testDebugUnitTest assembleDebug
  ```

- The debug APK ends up in `app/build/outputs/apk/debug/`.

## Pull requests

1. Fork the repo and create a branch from `main` (`git checkout -b my-change`).
2. Keep each PR focused on one change, with a clear title and the filled-in PR template.
3. Make sure lint, unit tests and the debug build pass; CI runs the same command on every PR that
   touches code. Add or update tests when you change the YAML import/export or the data model.
4. `main` is protected: all changes go through a pull request and are reviewed by the maintainer
   before merging.
5. PRs are merged with **rebase and merge**, so keep your commits tidy and rebase on `main` if it
   moved (`git fetch && git rebase origin/main`).

## Style

- Kotlin, official code style (4-space indent, trailing commas where the file already uses them).
- Jetpack Compose with Material 3; keep UI state in the ViewModel or in `remember` as the
  surrounding code does.
- No new dependencies without discussing them first; the app is intentionally small.

## AI-assisted contributions

This project is itself developed with AI assistance (see the README). AI-assisted pull requests are
welcome under the same rules as any other: you are responsible for what you submit, it must build
and pass the tests, and it must be licensed GPL-3.0-or-later. Please mention it in the PR, and keep
the `Co-Authored-By` trailer on commits an agent wrote.

## License

By contributing you agree that your contributions are licensed under the project's
[GPL-3.0-or-later](LICENSE) license. There is no CLA.
