# Development setup: ytmc-android

This repo is the standalone Android version of YouTube to Music Converter.
No server is involved at any point. Read the full plan at
`C:\Users\Alexander\Documents\random-artifacts\ytmc-android\YTMC-STANDALONE-ANDROID-PLAN.md`
if you need the reasoning behind any step here.

## 1. Toolchain on this machine (already installed)

All tools live outside git, under
`C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\`:

| Tool | Folder | Version |
|---|---|---|
| JDK (Temurin) | `tools\jdk-21\` | 21.0.13.1 LTS |
| Android SDK | `tools\android-sdk\` | platform 35, build-tools 35.0.0, platform-tools 37.0.3 |
| Gradle (for wrapper generation only) | `tools\gradle-8.9\` | 8.9 |

Projects use their own Gradle wrapper (`gradlew`), so the loose Gradle
folder is only needed to bootstrap a new project.

### Environment variables (per terminal session)

Git Bash:

```bash
export JAVA_HOME="C:/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/jdk-21"
export ANDROID_SDK_ROOT="C:/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/android-sdk"
export PATH="/c/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/jdk-21/bin:$PATH"
```

PowerShell:

```powershell
$env:JAVA_HOME = "C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\jdk-21"
$env:ANDROID_SDK_ROOT = "C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\android-sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
```

Note the Git Bash PATH lesson learned while installing: bash on this
machine needs `/c/Users/...` style paths in PATH, while `JAVA_HOME` for
Windows `.bat` launchers needs `C:/...` or `C:\...` style. The scripts in
`scripts\` already encode this correctly. Prefer them over hand-typed env.

## 2. Build the spike locally (your verification step)

From the repo root:

```bash
bash scripts/local-ci.sh
```

Expected: `BUILD SUCCESSFUL`, APK at
`spikes\spike1-ytdlp\app\build\outputs\apk\debug\app-debug.apk`.

Equivalent manual commands (Git Bash, repo root):

```bash
export JAVA_HOME="C:/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/jdk-21"
cd spikes/spike1-ytdlp
./gradlew.bat assembleDebug
```

## 3. Run the spike on your phone (your verification steps)

Do these one at a time. Stop and report the exact screen text if any step
differs from what is written here.

1. On the phone: Settings, About phone, tap Build number 7 times until
   "You are now a developer" appears.
2. Settings, System, Developer options, turn on Wireless debugging.
   Phone and PC must be on the same Wi-Fi network. Wireless pairing
   needs Android 11 or newer. On Android 10 or older, use the USB
   fallback at the end of this section instead.
3. In the Wireless debugging screen, tap "Pair device with pairing
   code". Send the agent three values from that screen: the pairing
   IP and port (for example `192.168.1.23:37123`), the 6-digit code,
   and the phone IP address shown at the top of the Wireless
   debugging screen. The code is one-time and expires within minutes,
   and pairing only works from your home network. The agent runs
   `adb pair <ip:port> <code>` followed by `adb connect <phone-ip:port>`
   (the connect port shown on the Wireless debugging screen). Confirm
   any prompt on the phone. USB fallback if wireless is unavailable:
   enable USB debugging in Developer options, connect by cable, and
   accept "Allow USB debugging?" with "Always allow from this
   computer" ticked. All later steps are identical either way.
4. On this PC (Git Bash): confirm the variables from section 1, then run:

   ```bash
   "/c/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/android-sdk/platform-tools/adb.exe" devices
   ```

   Expected: your device listed with state `device`. State `unauthorized`
   means step 3 was not accepted on the phone. State `offline` means
   unplug, replug, and watch the phone screen.
5. Install the spike APK:

   ```bash
   "/c/Users/Alexander/Documents/random-artifacts/ytmc-android/tools/android-sdk/platform-tools/adb.exe" install -r spikes/spike1-ytdlp/app/build/outputs/apk/debug/app-debug.apk
   ```

   Expected: `Success`.
6. Open "Spike1 YtDlp" on the phone. Expected log lines in order:
   `INIT_OK`, then after tapping Test 1: `EXTRACT_START`, `EXTRACT_OK`
   with a real video title. After Test 2: `DOWNLOAD_START`, progress
   lines, `DOWNLOAD_OK`, and a `FILE:` line with a non-zero byte count.
7. Any `EXTRACT_FAIL` or `DOWNLOAD_FAIL` line: screenshot or copy the full
   log text. That text is the spike evidence. It decides whether this
   library stays or the Chaquopy fork (plan Appendix A) becomes Spike 1b.

No accounts, passwords, or keys are needed for any step above.

## 4. GitHub remote and CI/CD activation (owner steps)

CI workflows are committed in `.github\workflows\`. They run only after
this repo exists on GitHub and you push. Pushing stays your job.

Option 1, one command with the GitHub CLI (already logged in):

```powershell
cd C:\Users\Alexander\Documents\dev\ytmc-android
gh repo create ytmc-android --private --source=. --remote=origin --push
```

Option 2, manually: create an empty private repo named `ytmc-android` at
https://github.com/new (do not initialize it with a README), then:

```bash
git remote add origin https://github.com/x01Jin/ytmc-android.git
git push -u origin main
```

Your verification links after the first push:

- Actions runs: https://github.com/x01Jin/ytmc-android/actions
- Latest run detail shows job "Spike 1 debug build" green, with artifact
  `spike1-debug-apk` downloadable from the run summary (retention 14 days).

## 4b. Current pipelines, releases and in-app updates

Public repo: https://github.com/x01Jin/ytmc-android

- `ci.yml` (push to main, pull requests): Node 22 webui build into app
  assets, JDK 21, Android SDK 35, `:app:assembleDebug`, non-blocking
  lint with report artifact, debug APK artifact (14 days).
- `release.yml` (tag `v*.*.*`): same build, versionName from the tag,
  versionCode = major*1000000 + minor*1000 + patch (passed as
  `-PappVersionName` / `-PappVersionCode`), signed release APK named
  `ytmc-<tag>.apk` with a `.sha256` file, published as a GitHub
  Release with generated notes.
- Dependabot (`.github/dependabot.yml`): weekly PRs for GitHub
  Actions, npm (`webui`), and Gradle. Also enable Dependabot alerts
  and code scanning in repo Settings > Advanced Security.

Cutting a release:

```bash
git tag v0.1.0
git push origin v0.1.0
```

The app itself detects updates: an on-launch check throttled to once
per 24 hours plus a manual check in Settings > App Updates reads the
latest GitHub release of this repo, compares versions, shows a
notification when an update exists, and downloads the APK through
the Android DownloadManager into Downloads (tapping the completion
notification opens the installer). Updates only install in place
while releases keep the same signing key, so add the real keystore
secrets in section 5 before distributing beyond testers; without
them CI signs with a generated debug key.

## 5. Release signing secrets (create later, together)

No signing material exists yet and none is committed. When the real app
module wires release signing, create a keystore once and store it under
the artifacts folder (never in this repo), for example:

```powershell
& "C:\Users\Alexander\Documents\random-artifacts\ytmc-android\tools\jdk-21\bin\keytool.exe" -genkeypair -v -keystore "C:\Users\Alexander\Documents\random-artifacts\ytmc-android\release\ytmc-release.jks" -alias ytmc -keyalg RSA -keysize 2048 -validity 10000
```

Then encode it and set four GitHub secrets (Settings, Secrets and variables,
Actions) or with the CLI from Git Bash:

```bash
base64 -w0 ytmc-release.jks | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEY_ALIAS
gh secret set ANDROID_KEYSTORE_PASSWORD
gh secret set ANDROID_KEY_PASSWORD
```

`gh secret set` prompts interactively for the value when no `--body` is
given, so passwords never appear in shell history. Back up the `.jks` file
somewhere safe outside this machine as well: losing it means losing the
ability to update installed release builds. The release workflow already
decodes `ANDROID_KEYSTORE_BASE64` when present; the signingConfigs wiring
in the app module build file is the remaining task at that time.

To cut a release after signing exists: bump version, then
`git tag v0.1.0` and push the tag yourself. The release workflow builds,
and publishes a GitHub release with the APK attached.

## 6. Rules in force for this repo

- No commits requirement is relaxed only by explicit owner turns asking
  for setup or commits. Default: agent prepares changes, owner commits.
- No pushes by the agent, ever, under the standing workspace rule.
- No secrets, keystores, APKs, SDKs, or JDKs in git (see `.gitignore`).
- Non-code artifacts (plans, recon packs, spike evidence, screenshots)
  live in `C:\Users\Alexander\Documents\random-artifacts\ytmc-android\`.
- Long downloads or installs run in background jobs and report exit codes.
  Nothing blocks your prompt waiting on a build.
