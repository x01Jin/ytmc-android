# YTMC Android (standalone mobile version)

This repo is the standalone Android version of YouTube to Music Converter.
The app must run fully on the phone with no PC or home server dependency.
The desktop original lives beside this folder as `..\ytmc\` and acts as the
behavior reference during the port.

## Where things live

- Full plan, recon map, and phase checklists:
  `C:\Users\Alexander\Documents\random-artifacts\ytmc-android\YTMC-STANDALONE-ANDROID-PLAN.md`
  and `C:\Users\Alexander\Documents\random-artifacts\ytmc-android\recon\`
- Toolchain (JDK 21, Android SDK 35, Gradle 8.9). Binaries, never committed:
  `C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\`
- Desktop repo (reference only, do not develop mobile code there):
  `C:\Users\Alexander\Documents\dev\ytmc\`

## Structure

- `spikes\` : time-boxed throwaway proofs (Phase 1). Spike code may be
  deleted or promoted once its verdict is recorded in the plan.
- App modules land here in later phases per the plan (Phase 2 shell plus
  embedded API, Phase 3 service ports).

## Rules carried into this repo

- No commits without explicit owner approval in that turn.
- No JDK, SDK, Gradle distributions, APKs, keystores, or secrets in git.
  The `.gitignore` enforces the mechanical side of this.
- Long or risky steps (new installs, downloads, signing material) need
  explicit owner approval first.
- Non-code artifacts (plans, recon output, screenshots, spike evidence
  notes) go to `C:\Users\Alexander\Documents\random-artifacts\ytmc-android\`,
  not into this repo.

## Status at creation (2026-12-09)

- Repo initialized on branch `main`, zero commits.
- Spike 1 (`spikes\spike1-ytdlp\`) pending move from the artifacts area
  after its first APK build completed there. See plan Phase 1.
- Toolchain verified: Temurin JDK 21.0.13.1, Android SDK platform 35 with
  build-tools 35.0.0 and platform-tools 37.0.3, Gradle 8.9.
