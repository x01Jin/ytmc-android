<p align="center">
  <img src="webui/public/icon.png" alt="YTMC Android app icon" width="160" />
</p>

<h1 align="center">YT Music Converter for Android</h1>

<p align="center">
  <strong>Convert YouTube to music, entirely on your phone. No server, no PC, no account.</strong><br/>
  MP3, M4A, Opus, FLAC and WAV with trimming, tagging, artwork and a real library, in one standalone app.
</p>

<p align="center">
  <a href="https://github.com/x01Jin/ytmc-android/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/x01Jin/ytmc-android/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/x01Jin/ytmc-android/releases"><img alt="Latest release" src="https://img.shields.io/github/v/release/x01Jin/ytmc-android" /></a>
  <img alt="Platform Android" src="https://img.shields.io/badge/platform-Android%208%2B-green" />
  <img alt="No server" src="https://img.shields.io/badge/server-none-blue" />
</p>

This is the standalone Android version of the desktop YouTube to Music Converter. Everything runs inside the app process on the phone: a small built-in server on the loopback address serves both the interface and the API, downloads run through a foreground service so conversions survive backgrounding and screen lock, and finished tracks land in a folder you pick yourself with the Android folder picker.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/library.png" width="200" alt="Library list with artwork and labeled actions" /><br/><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/trimmer.png" width="200" alt="Trimmer with preview player and selection readout" /><br/><sub>Trimmer</sub></td>
    <td align="center"><img src="docs/screenshots/tagger.png" width="200" alt="Tagger with matching tags from music databases" /><br/><sub>Tagger</sub></td>
    <td align="center"><img src="docs/screenshots/settings.png" width="200" alt="Settings with active folder card and app updates" /><br/><sub>Settings and updates</sub></td>
  </tr>
</table>

## Features

- Paste a link or video ID, inspect it, and convert with your choice of MP3, M4A, Opus, FLAC or WAV, bitrate, volume gain, trim range and embedded cover art
- Search YouTube inside the app and convert any result in two taps
- Real download progress with cancel support, running in a foreground service with a wake lock
- Library that indexes the audio already in your picked folder, reads each file's tags and embedded artwork, and shows counts and total size
- Full-screen editor per track: trim with a preview player and live selection readout, apply tags from iTunes, Deezer and MusicBrainz matches (or your own values and cover image) with automatic file renaming, and advanced edits for format, bitrate, gain, title and artist
- Playback preview, history, and per-file operations: open, delete, trim, retag
- YouTube session cookies when a track needs them: import, auto-fetch a guest session, or test the current session from Settings
- Pick any folder on the phone with the system picker (SD card or internal storage). The Settings screen always shows which folder is active; changing it never moves already finished files
- Automatic yt-dlp engine updates inside the app, throttled to once a day
- App update detection: the app checks GitHub releases on launch (throttled) and on demand in Settings, notifies you when a new version exists, and downloads the APK through the Android download manager so the system installer takes over

## Install

1. Download the APK from the [latest release](https://github.com/x01Jin/ytmc-android/releases/latest).
2. Allow installs from your browser or file manager when Android asks.
3. Open the app, go to Settings, and choose the folder finished tracks should save to.
4. Paste a YouTube link on the Convert tab and tap Inspect.

In-app updates (Settings, App Updates) download future releases into your Downloads folder; tap the completion notification to install. Note on signing: current tester releases are signed with a CI-generated key. Android only updates an installed app in place when the signing key stays the same, so the first release signed with the project's permanent keystore will require one clean reinstall (your music files in the picked folder are not touched). The permanent keystore setup is documented in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Build from source

Prerequisites: JDK 21, Android SDK platform 35 with build-tools 35.0.0, and Node 22.

```bash
git clone https://github.com/x01Jin/ytmc-android.git
cd ytmc-android

# Web interface into Android assets (Git Bash, WSL, macOS or Linux)
bash scripts/build-webui.sh

# Debug APK (on Windows use gradlew.bat)
./gradlew :app:assembleDebug
```

On Windows without Git Bash, the webui steps from the script are: run `npm ci` and `npm run build` inside `webui/`, then copy `webui/dist` to `app/src/main/assets/www/`.

Quality gates (these are blocking in CI):

```bash
./gradlew :app:testDebugUnitTest   # unit tests for URL parsing, update versions, folder rules
./gradlew :app:lintDebug           # lint errors fail the build
```

For wireless debugging against a physical phone, toolchain paths on the development machine, and signing secrets, see [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## How it works

- The WebView frontend and the embedded API share one origin on `127.0.0.1` with a random per-process port. Mutating API calls require a per-process loopback token, mirroring the desktop app's security shape. Cleartext is permitted to the loopback host only.
- yt-dlp (Android library build, updated in-app) resolves and downloads the native audio stream. There is no ffmpeg executable for yt-dlp postprocessors on Android, so FFmpegKit handles transcoding, trimming, gain, tagging and probing instead.
- Output goes to your picked folder through the Storage Access Framework, or to app-private storage when no folder is picked. File operations on picked folders use the persisted permission grant, no broad storage permission is needed.
- Conversions run in a foreground service of type media-processing with a partial wake lock, and progress is pollable exactly like the desktop contract.
- The desktop app in the sibling `ytmc` project remains the behavior reference. Routes, envelopes and messages were ported faithfully, with documented Android divergences where the platform differs (for example, reveal opens the file with Android intents instead of a desktop file explorer).

## CI, releases and updates

- CI (`.github/workflows/ci.yml`): web build, debug APK, blocking unit tests and lint on every push to main and pull request; lint and test reports kept as artifacts.
- Release (`.github/workflows/release.yml`): pushing a tag such as `v0.2.0` builds a signed release APK named with the version, attaches a SHA-256 checksum, and publishes a GitHub Release with generated notes. Version name comes from the tag; version code is derived monotonically from it.
- Dependabot opens weekly update pull requests for GitHub Actions, npm and Gradle dependencies. Green checks mean the build passes; merging production-affecting majors (Android Gradle Plugin, Kotlin runtime) still deserves a quick phone smoke test.
- The app's own update check reads the latest GitHub release (throttled to once a day because the unauthenticated API is rate-limited per network).

## Repository layout

| Path | What it is |
| --- | --- |
| `app/` | Android app: Java services, embedded loopback server, foreground conversion service, launcher icon |
| `webui/` | React and TypeScript frontend served inside the WebView (mobile-first, desktop layout preserved) |
| `spikes/` | Phase 1 proof-of-concept apps (yt-dlp, ffmpeg, strict extraction verdicts) |
| `scripts/` | Local build helpers (`build-webui.sh`, `local-ci.sh`) |
| `docs/` | Development setup, signing and workflow documentation, plus README screenshots |
| `.github/` | CI, release and Dependabot configuration |

## Status

Current release: see the badge above. The app is in active tester development: core conversion, library editing and update detection are verified daily on a physical phone, while the permanent signing keystore, broader automated tests, and two pending major dependency migrations (Android Gradle Plugin and lucide-react) are tracked in the open pull requests and the development doc.

## License

No license file yet; all rights reserved by the author until one is added.
