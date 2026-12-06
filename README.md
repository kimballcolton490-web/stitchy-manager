# Stitchy Manager

Gold-themed dual-pane file manager for Meta Quest (and any Android 10+ device). Runs as a normal 2D panel app in
the headset. No adb, no Shizuku, no root, zero third-party libraries.

## Build the APK (pick one)

**A. GitHub Actions (no install needed)**
1. Create a GitHub repo, push this whole folder to `main`.
2. Open the Actions tab, run "Build Stitchy Manager APK" (it also runs on every push).
3. Download the `StitchyManager-debug-apk` artifact, unzip, you get `app-debug.apk`.

**B. Android Studio**
Open this folder, let Gradle sync (needs JDK 17 and Android SDK 34), Build > Build APK(s).

**C. Command line** (JDK 17, Android SDK 34, Gradle 8.7+ installed)
`gradle assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`

Sideload to the headset: `adb install app-debug.apk`, or copy it onto the headset and open it from the Files app.
Stitchy appears under Unknown Sources in the library.

## First launch
1. It opens the "All files access" settings screen. Turn it on for Stitchy.
2. Tap Roots > Android/obb or Android/data. If the system blocks plain access, Stitchy opens Android's own folder
   picker pointed at that folder. Tap "Use this folder" / "Allow". The grant is remembered.
3. Tap Diagnostics any time to see exactly what this system allows (copy it and send it to me if something is blocked).

## Features
Dual pane, long-press multi-select, copy/move to other pane (with progress + cancel), delete, rename, batch rename
(`{name}`, `{n}`, `{n3}`), new file/folder, zip create, zip/jar/obb/apk extract (zip-slip safe), archive listing,
text editor with find (UTF-8, up to 2 MB), hex viewer with goto, image viewer, MD5/SHA-1/SHA-256/CRC32,
properties, recursive search, space analyzer, bookmarks, hidden files toggle, sort by name/size/date,
installed-apps manager (extract APK incl. splits, jump to the app's obb/data folder, launch, settings, uninstall),
APK info (package, version, SDKs, permissions, signer SHA-256) and APK install, access diagnostics.

## Not included
MT Manager's dex/arsc/smali editors, APK re-signing and 7z/rar/tar support. Those need large extra libraries
and were not built. Installing split bundles (.apks/.xapk) is not supported; extract them and install the base APK.

## Status (honest)
- Not compiled and not run by me: the workspace that wrote this has no Android SDK. Treat the first CI build as the
  first compile; if it errors, paste the log and I'll fix it.
- Unknown until tested on your headset: whether Horizon OS exposes the "All files access" screen, whether its folder
  picker allows selecting Android/data or Android/obb, and which Android version your headset build is based on.
  Stitchy never assumes; it tries plain access, then the picker, and Diagnostics reports what happened.
- Build-dependent values: none are hardcoded. Paths come from `Environment.getExternalStorageDirectory()`.
- Debug-signed APK (fine for sideloading). Meta Store release would need your own signing key.
