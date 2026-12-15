# Changelog

Format follows Keep a Changelog loosely. Versions are date-independent;
the tag on GitHub is the source of truth.

## [Unreleased]

## [0.1.8]

- Library first-load fix: new files are probed in the background
  and upserted as they complete while the library answers
  immediately with a probing flag the UI polls, instead of every
  file being probed before the first response. Saving or resetting
  the library folder and opening the Library tab now refresh the
  list, so songs already in the picked folder appear without an
  app restart.

## [0.1.7]

- Tagging fixes: the library now updates in the same session after a
  tag save (editor seeded from the save response, refresh awaited and
  failures surfaced) instead of showing stale data until restart.
  Artwork URLs are versioned per file change, so updated covers
  replace cached ones immediately.
- Restored WebView file inputs: Add audio, cookie import, and cover
  upload pickers work again via the system document picker.
- Release workflow fails without the permanent keystore secret
  instead of generating a throwaway debug key (the v0.1.0 signing
  path). v0.1.0 is deprecated; uninstall it before upgrading.
- Install guidance: universal APKs work everywhere, arm64-v8a fits
  most modern phones, x86_64 is for emulators and a few tablets.

## [0.1.2]

- In-app updater rework: streaming download with progress, SHA-256
  verification, PackageInstaller session installs. The first release
  with the new updater ships a universal APK on purpose so installs
  still running the old updater migrate safely. ABI split APKs
  follow in the next release (`-PreleaseSplits` in release.yml).

## [0.1.1] - 2026-12-10

Signed with the project's permanent release key for the first time.
Testers on 0.1.0 reinstall once; updates after this version install
in place.

- Self-healing downloads: a YouTube sign-in refusal now updates the
  yt-dlp engine and retries the conversion once. Engine update
  failures retry within an hour instead of hiding for 24 hours.
- Picker-first library folder setting with an active-folder card
  (name, storage, file count, total size) and friendly folder names
  in the status bar.
- Launcher icon from the project artwork, adaptive and round variants.
- Blocking CI gates: unit tests and lint errors fail the build.
- Fixed newer-API calls that would crash on older Android versions,
  and a timestamp parser that counted hours as seconds.
- Repository protections, MIT license, contribution and security
  docs, issue and pull request templates, CodeQL scanning.

## [0.1.0] - 2026-12-09

- First public tester release: conversion, library indexing and
  editing (trim, tags, advanced), session cookies, history, SAF
  folder output, in-app update detection, GitHub Actions CI and
  tag-triggered releases. Signed with a CI-generated key.
