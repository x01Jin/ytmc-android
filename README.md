<p align="center">
  <img src="webui/public/icon.png" alt="YTMC Android app icon" width="160" />
</p>

<h1 align="center">YT Music Converter for Android</h1>

<p align="center">Android app that converts YouTube videos to audio files on the phone. It needs no computer and no server.</p>

<p align="center">
  <a href="https://github.com/x01Jin/ytmc-android/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/x01Jin/ytmc-android/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/x01Jin/ytmc-android/releases"><img alt="Latest release" src="https://img.shields.io/github/v/release/x01Jin/ytmc-android" /></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue" /></a>
  <img alt="Minimum Android 8" src="https://img.shields.io/badge/Android-8%2B-green" />
</p>

The desktop original lives in a separate repository and served as the behavior reference for this port. Routes, response envelopes and user-facing messages were ported from it where Android allows. Where Android differs, the code comments say so.

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/convert.png" width="200" alt="Convert tab with a YouTube link inspected, showing the Rick Astley video metadata and format choices" /><br/><sub>Convert</sub></td>
    <td align="center"><img src="docs/screenshots/library.png" width="200" alt="Library list with artwork and labeled actions" /><br/><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/tagger.png" width="200" alt="Tagger with matching tags from music databases" /><br/><sub>Tagger</sub></td>
    <td align="center"><img src="docs/screenshots/settings.png" width="200" alt="Settings with active folder card and app updates" /><br/><sub>Settings and updates</sub></td>
  </tr>
</table>

## Features

- Convert a pasted link or video ID to MP3, M4A, Opus, FLAC or WAV, with bitrate, volume gain, trim range and embedded cover options. Search results from inside the app convert the same way.
- Downloads run in a foreground service and report progress. Cancel works. The screen can lock and the work continues.
- The library indexes audio files already present in the picked folder, reads tags and embedded artwork with ffprobe, and shows file count and total size.
- Per-track editor: trim with preview playback and a live readout of the selected range; apply tags and cover art from iTunes, Deezer or MusicBrainz matches or by hand, with automatic renaming; or change format, bitrate, gain, title and artist in the advanced pane.
- Preview playback, playback-only streaming for finished jobs, history, and cookie import, guest-session auto-fetch and session testing for tracks that need a YouTube session.
- Output folder chosen with the Android folder picker. Settings shows which folder is active. Nothing is typed by hand on Android.
- Settings checks GitHub releases for app updates (on launch, throttled to once a day, and on demand). Downloads go through the Android download manager into Downloads; tapping the completion notification opens the installer.
- The bundled yt-dlp core updates itself in the background, also throttled to once a day because GitHub rate-limits unauthenticated API calls per network.

## Install

1. Download the APK from the [latest release](https://github.com/x01Jin/ytmc-android/releases/latest).
2. Allow installs from your browser or file manager when Android asks.
3. If Play Protect warns that the app is not verified, confirm the download matches `checksums.txt` in the release first, then choose the install anyway option in the scan prompt. The warning appears because the APK is sideloaded from GitHub under a new signing identity, not because the release signer changed.
4. Open the app, go to Settings, and choose the folder finished tracks should save to.
5. Paste a YouTube link on the Convert tab and tap Inspect.

Signing note, stated plainly: releases are signed in CI with the project's permanent keystore secret (signer `CN=YTMC, O=x01Jin, C=PH`), so they update in place over earlier signed releases. A local `assembleRelease` without that secret falls back to the debug signing key; never share those builds, because they cannot update a release install and draw stronger warnings. Music files in the picked folder are not touched by uninstalling; app settings are.

## Build from source

Prerequisites: JDK 21, Android SDK platform 35 with build-tools 35.0.0, Node 22.

Git Bash, WSL, macOS or Linux:

```bash
git clone https://github.com/x01Jin/ytmc-android.git
cd ytmc-android
bash scripts/build-webui.sh
./gradlew :app:assembleDebug
```

Windows without Git Bash: in `webui/` run `npm ci` and `npm run build`, copy `webui/dist` to `app/src/main/assets/www/`, then run `gradlew.bat :app:assembleDebug` from the repo root.

Gates, all blocking in CI:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

Wireless adb setup, release signing and workflow details: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## How it works

`MainActivity` hosts a WebView and starts a small HTTP server on `127.0.0.1` with a random port. The same server serves the frontend assets and the `/api` routes, so the app has one origin and no external dependency. Mutating calls need the per-process `x-loopback-token` header. The network security config permits cleartext to `127.0.0.1` only.

yt-dlp resolves the video and downloads the native audio stream. FFmpegKit then does the work yt-dlp postprocessors would do on a desktop: transcode, trim, gain, tag embedding and probing. Output goes through the Storage Access Framework to the picked folder, or to app-private storage when no folder is picked. No broad storage permission is declared.

## Releases and automation

Pushing a tag such as `v0.2.0` runs `.github/workflows/release.yml`: web build, signed release APK, SHA-256 file, GitHub Release with generated notes. Version name comes from the tag. Version code is major times 1000000 plus minor times 1000 plus patch, so codes increase with every tag.

`.github/workflows/ci.yml` builds, tests and lints on pushes to main and on pull requests. Lint errors and test failures fail the build. Warnings do not.

Dependabot opens one pull request per outdated dependency on a weekly schedule for GitHub Actions, npm and Gradle. Green CI on those pull requests proves the build, not device behavior. Merge them one at a time and smoke-test on a phone, especially Kotlin runtime and Android Gradle Plugin majors. CodeQL scans Java and TypeScript weekly and on pushes to main; see `.github/workflows/codeql.yml`.

`main` is protected: force pushes and deletion are disallowed, and the CI build check is required for merges.

## Repository layout

| Path | Contents |
| --- | --- |
| `app/` | Android app. Java services, embedded server, conversion foreground service, launcher icon |
| `webui/` | React and TypeScript frontend. Mobile layout first, desktop reflow at the `sm` breakpoint |
| `spikes/` | Phase 1 proof apps for yt-dlp, ffmpeg and strict extraction, kept as records |
| `scripts/` | `build-webui.sh`, `local-ci.sh` |
| `docs/` | Development documentation and the screenshots used above |
| `.github/` | CI, release, CodeQL, Dependabot and templates |

## Current state

Version 0.1.0 is a tester build. Conversion, library editing and update detection were exercised on one physical phone (TECNO LI9, Android 15) during development. Automated coverage today is 17 unit tests over URL parsing, version comparison and folder validation, plus lint. There are no instrumented UI tests yet. Two Dependabot majors are open and red by design, Android Gradle Plugin 9.5.3 and lucide-react 1.88, pending migration work. The permanent signing keystore is not set up yet; see the signing note under Install.

## License

MIT for this project's own code. See [LICENSE](LICENSE). Third-party components keep their own licenses.
