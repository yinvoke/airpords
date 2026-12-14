<p align="right"><a href="README.md">简体中文</a> · English</p>

<img src="docs/logo.svg" alt="AirPords icon" width="150" align="left" hspace="20">

<img src="docs/title.svg" alt="AirPords" height="56"><br>
**Manage AirPods on Android the way an iPhone does: battery, noise control, equalizer, gestures**<br>
Free, open source, no ads, no root<br>
[![Release](https://img.shields.io/github/v/release/yinvoke/airpords?label=release&color=blue)](https://github.com/yinvoke/airpords/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/yinvoke/airpords/total?label=downloads&color=brightgreen)](https://github.com/yinvoke/airpords/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![Android 17+](https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&logoColor=white)](#tested-devices)

<br clear="left">

| Download | Link | Notes |
|---|---|---|
| GitHub | **[⬇️ Download the latest APK](https://github.com/yinvoke/airpords/releases/latest)** | Under Assets at the bottom of the page |
| Lanzou | [Mirror for mainland China](https://wwbou.lanzouq.com/b00oeeydyf) | Password `4z4x`, for when GitHub is unreachable |

> **Requires Android 17 or later.** Earlier versions do not let a regular app open the AirPods control channel. The app will start, but it will never connect.

> **The app's interface is in Chinese only for now.** The screenshots below show what it looks like.

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/main.jpg" alt="Home screen"><br>Home</td>
    <td align="center" width="25%"><img src="docs/screenshots/audio.jpg" alt="Audio settings"><br>Audio</td>
    <td align="center" width="25%"><img src="docs/screenshots/gestures.jpg" alt="Controls and gestures"><br>Gestures</td>
    <td align="center" width="25%"><img src="docs/screenshots/popup.jpg" alt="Connection popup"><br>Connection popup</td>
  </tr>
</table>

## Features

- Battery level in the notification shade
- Low battery alerts
- Noise control modes
- The earbuds' own settings, including the custom equalizer
- Find the earbuds by playing a sound
- Connection popup
- Device information

### Not supported

- Spatial audio and head tracking
- Earbud firmware updates
- Locating the earbuds on a map through Apple's Find My network

## Install

1. Open the [latest release page](https://github.com/yinvoke/airpords/releases/latest) in your phone's browser
2. Under **Assets**, tap `AirPords-x.x.x.apk` to download it
3. Open the downloaded file. If Android says installing unknown apps is blocked, follow the prompt to allow it for your browser

If GitHub is slow or unreachable, use the [Lanzou mirror](https://wwbou.lanzouq.com/b00oeeydyf) (password `4z4x`) and pick the `AirPords-x.x.x.apk` with the highest version number. Both places host the same file.

The app tells you when a new version is out, under 其他 → 检查更新 (Other → Check for updates).

On first launch:

1. Pair and connect your AirPods in the system Bluetooth settings first
2. Open AirPords and allow the "Nearby devices" permission
3. For the connection popup and the persistent battery notification, open 弹窗与通知 (Popup & notifications), then allow the overlay permission and autostart, and remove battery restrictions for the app

## Tested devices

| Phone | System | Earbuds | Result |
|---|---|---|---|
| Xiaomi 14 | HyperOS 4 (Android 17) | AirPods 5 (A3441, firmware 9B47) | All features above work |

Other phones and AirPods models have not been tested yet.

## Feedback

Open **More → Send Feedback**. You can also report a problem from the permission screen, the disconnected card or an unconfirmed mode change.

- **[Open a GitHub issue](https://github.com/yinvoke/airpords/issues/new)** for faster handling and progress updates. Include phone, OS, AirPods model, app version and steps to reproduce. Issues are public. Keep raw logs, serial numbers and personal information private.
- **Send feedback in the app** without signing in. The [forwarding service](feedback/README.md) emails your report to the developer and keeps the text for 30 days. You can leave an email address for follow-up. Copying the report omits the contact email. Attach up to three images. If you include diagnostics, they appear in the email body for text-only reports or as a TXT file alongside your images in the same email. Hide personal information before sharing. Without a form or endpoint, debug builds use the local inbox and release builds let you copy the report.

## FAQ

The app has a fuller list under 其他 → 常见问题 (Other → FAQ). The most common ones:

- **It keeps showing "not connected".** Connect the earbuds in the system Bluetooth settings, then pull down to refresh on the home screen. If an iPhone or Mac is using the earbuds, they may be connected there. Tap them in your phone's Bluetooth list to switch back.
- **The earbuds don't connect to the phone when I put them on.** If they have also been used with a Mac, iPhone or iPad, a nearby Apple device usually takes them first. Tap 立即连接 (Connect now) on the home screen, or tap the earbuds in the phone's Bluetooth list.
- **The case battery shows "—".** The case reports its battery through the earbuds, so it is only available while the lid is open and at least one earbud is inside.
- **The phone warns that unknown AirPods are travelling with me.** Earbuds linked to an Apple account join the Find My network, and Android treats them as an unknown tracker. They are your own earbuds, so you can dismiss the warning.

## How it works

AirPods talk to Apple devices over a private protocol (AAP) on a classic Bluetooth L2CAP channel (PSM 0x1001). AirPords opens that channel through a hidden system API and exchanges protocol packets over it.

- The packet layout follows the community's reverse-engineering notes ([LibrePods](https://github.com/kavishdevar/librepods)). The code is an independent implementation
- The equalizer (opcode `0x63`) and the firmware build number decoding (for example `9503472` → `9B47`) were worked out in this project. See `aap/AapProtocol.kt`
- Automatic network requests check Apple’s firmware catalog and this repository’s releases. The feedback form only sends a report when you submit it. Diagnostic events exclude Bluetooth addresses, device names, serial numbers and raw packets. Opening GitHub does not share the form.

## Build from source

You need JDK 17 and the Android SDK.

Everyday development needs no release key:

```bash
./gradlew testDebugUnitTest assembleDebug
```

This produces the test build: it is named AirPords Dev, uses the package name `com.yin.podsdroid.alpha`, and its version ends in `-alpha`.
It installs next to the release build without replacing it. Running both at once makes them fight over the earbuds' control channel, so stop the release build while testing.

### Publishing a release

Releases are signed with a dedicated PKCS#12 keystore (alias `airpords`). Every release must use the same certificate, or users cannot update in place.
The keystore and its password stay on the maintainer's machine. Do not commit them.

Steps:

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts`, commit, and push to `main`
2. Write the release notes to `dist/release-notes-<version>.md`
3. Run `scripts/release.sh`

The script runs the unit tests and builds the signed APK, checks the signing certificate and version, tags and creates the GitHub release, then uploads the APK to Lanzou.
It stops before publishing if the certificate is wrong, the version does not match, or the working tree has uncommitted changes.
`scripts/release.sh --dry-run` builds and checks without publishing anything.

What the machine needs:

- The keystore, by default at `~/.config/airpords/airpords-release.p12`, or wherever `AIRPORDS_KEYSTORE` points
- Its password, in the macOS Keychain item "AirPords Release Signing" or in `AIRPORDS_KEYSTORE_PASSWORD`
- A logged-in `gh`
- Lanzou (optional): how to set up the login and folder is described at the top of `scripts/lanzou-upload.py`. Without it, only GitHub is published

To build by hand instead, set the two environment variables above and run `./gradlew assembleRelease`.
The APK is written to `app/build/outputs/apk/release/app-release.apk`. Without the signing configuration the build fails rather than falling back to the debug certificate.

Moving from v0.5.0 or earlier (debug-signed) to a release-signed version requires uninstalling the old one first, which clears the app's local settings.

Code layout:

- `aap/` protocol definitions, the L2CAP connection, sending and receiving
- `ble/` parsing the earbuds' Bluetooth advertisements
- `notify/` persistent notification, low battery alerts, connection popup, wake-up on connect
- `firmware/` `update/` checks for earbud firmware and app versions
- `ui/` the interface (Jetpack Compose). Design rules live in `ui/Theme.kt`

## Support the author

If you find it useful, a Star ⭐ is welcome. You can also buy the author a coffee with the WeChat tipping code below.

<img src="docs/reward.jpg" alt="WeChat tipping code" width="320">

### Star history

[![Star History Chart](https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date)](https://www.star-history.com/#yinvoke/airpords&Date)

## License

This project is released under [GPL-3.0](LICENSE) with one additional attribution term (see [NOTICE](NOTICE)):

- You may use, modify and distribute it freely, including commercially
- If you publish a modified version, you must release its full source under GPL-3.0 as well
- When distributing this project or a modified version, you must state in a prominent place (such as the app's About screen, documentation or release page) that it is "based on AirPords (https://github.com/yinvoke/airpords)"
