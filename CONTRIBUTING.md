# Contributing

Pull requests are welcome when they come with evidence they work. This is a
spare-time project, so review speed varies.

## Setup

See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for the toolchain (JDK 21,
Android SDK 35, Node 22), wireless phone debugging, and signing notes.

Short version:

```bash
bash scripts/build-webui.sh        # webui/dist -> app/src/main/assets/www
./gradlew :app:assembleDebug       # Windows: gradlew.bat
```

## Quality gates (blocking in CI)

All of these must pass before a change lands:

```bash
./gradlew :app:testDebugUnitTest   # unit tests
./gradlew :app:lintDebug           # lint errors fail the build
./gradlew :app:assembleDebug       # full build incl. web bundle
```

New pure logic (URL parsing, version comparison, validation and similar)
should ship with unit tests in `app/src/test/`. Behavior changes that touch
the phone UI should include before/after screenshots.

## Ground rules

- Never commit keystores, secrets, APKs, `local.properties`, generated
  `webui/dist` output or generated `app/src/main/assets/www` content.
- Keep the standalone promise: no feature may require a PC or a home server.
- Match the desktop app's API contract (routes, envelopes, messages) unless
  Android genuinely differs; document divergences in code comments.
- Mobile UI changes must keep touch targets usable and layouts even at
  phone widths without zoomed-out desktop squeezing.
- One topic per pull request. Expect review feedback on gates, not taste.

## Releases

Maintainers cut releases by pushing a `vX.Y.Z` tag; see the Release section
in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
