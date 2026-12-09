# Security Policy

## Supported versions

Only the latest release on the [Releases page](https://github.com/x01Jin/ytmc-android/releases)
receives security fixes. Tester builds between releases are supported on a
best-effort basis from the `main` branch.

## Reporting a vulnerability

Please do not open a public issue for security problems.

Use GitHub's private vulnerability reporting: open the repository's
**Security** tab and choose **Report a vulnerability**. That creates a
private advisory visible only to the maintainer.

Include the affected version, Android version and device, reproduction
steps, and observed impact. Response time is best effort.

Relevant areas: the loopback API boundary and its per-process token, the
update download path, cookie storage, and file access through the picked
folder. Extraction failures inside yt-dlp belong with the upstream
yt-dlp project unless this app's handling causes them.
