<p align="right"><a href="README.md">简体中文</a> · English</p>

<img src="design/readme/logo.svg" alt="AirPords icon" width="150" align="left" hspace="20">

<img src="design/readme/title.svg" alt="AirPords" height="56"><br>
**Manage your AirPods on Android. Check battery levels, switch noise control modes, adjust the equalizer and customize gestures.**<br>
Free, open source, no ads, no root<br>
[![Release](https://img.shields.io/github/v/release/yinvoke/airpords?label=release&color=blue)](https://github.com/yinvoke/airpords/releases/latest)
[![GitHub Stars](https://img.shields.io/github/stars/yinvoke/airpords?label=stars&color=e3a008)](https://github.com/yinvoke/airpords)
[![APK downloads on GitHub and Lanzou](design/readme/downloads.svg)](docs/downloads.md)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![Android 17+](https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&logoColor=white)](#tested-devices)

<br clear="left">

| Download | Link | Notes |
|---|---|---|
| GitHub | **[⬇️ Download the latest APK](https://github.com/yinvoke/airpords/releases/latest)** | Under Assets at the bottom of the page |
| Lanzou | [Mirror for mainland China](https://wwbou.lanzouq.com/b00oeeydyf) | Password `4z4x`, for when GitHub is unreachable |

> **Full features require Android 17 or later.** Earlier versions cannot open the AirPods control channel, so the app only shows the battery level the system can read. Listening modes and AirPods settings are unavailable.

<table>
  <tr>
    <td align="center" width="25%"><img src="design/readme/screenshots/en/main.jpg" alt="Home screen"><br>Home</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/en/audio.jpg" alt="Audio settings"><br>Audio</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/en/gestures.jpg" alt="Controls and gestures"><br>Controls &amp; Gestures</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/en/popup.jpg" alt="Connection popup"><br>Connection popup</td>
  </tr>
</table>

## Features

- Battery levels and the current noise control mode in the notification shade
- Low battery alerts
- Noise control modes
- Equalizer and call gesture settings
- Find your AirPods by playing a sound
- Connection popup
- Home screen widgets: battery in three sizes plus Noise Control in 2×1 and 3×1, so you can switch modes from the home screen. Solid and glass styles
- Battery Optimization (experimental): reduces background battery use. On by default. If anything looks wrong, turn it off in **More**
- Device information
- English and Chinese. Choose **English**, **中文** or **System Default** in **More → Language**.
- Feedback through GitHub Issues or the in-app form

### Not supported

- Spatial audio and head tracking
- Earbud firmware updates
- Locating the earbuds on a map through Apple's Find My network

## Install

1. Open the [latest release page](https://github.com/yinvoke/airpords/releases/latest) in your phone's browser
2. Under **Assets**, tap `AirPords-x.x.x.apk` to download it
3. Open the downloaded file. If Android says installing unknown apps is blocked, follow the prompt to allow it for your browser

If GitHub is slow or unreachable, use the [Lanzou mirror](https://wwbou.lanzouq.com/b00oeeydyf) (password `4z4x`) and pick the `AirPords-x.x.x.apk` with the highest version number. Both places host the same file.

AirPords checks for updates automatically when you open it. If an update is available, you’ll see a notice next to **More** on the home screen. To check manually, go to **More → Check for Updates**.

### First launch

1. Pair and connect your AirPods in your phone’s Bluetooth settings.
2. Open AirPords and grant the **Nearby devices** permission.
3. For the connection popup and persistent battery notification, open **Popup & Notifications**. Allow **Display Over Other Apps** and **Autostart**, then remove battery restrictions for AirPords. On Xiaomi phones, look for **Battery Saver**. If the popup or battery still doesn’t appear, turn on **Linked Start** on the same page.
4. To see the battery or switch noise control modes from your home screen, open **More → Home screen widgets** and tap the widget you want. With compatible headphones connected, choose two modes on the same page for all 2×2 widgets paired with those headphones. The default is ANC and Transparency. Off is available when enabled on the headphones.

## Tested devices

| Phone | System | Earbuds | Result |
|---|---|---|---|
| Xiaomi 14 | HyperOS 4 (Android 17) | AirPods 5 (A3441, firmware 9B47) | All features above work |

Phones on Android 12 to 16 can install the app, but most of them only show battery levels. See the note at the top of this page. We haven’t tested other phones or AirPods models yet. Let us know how yours work.

## Feedback

Open **More → Send Feedback**. You can also report a problem from the permission screen, the disconnected card or an unconfirmed mode change.

- **[Open a GitHub issue](https://github.com/yinvoke/airpords/issues/new)** for faster handling and progress updates. Include phone, OS, AirPods model, app version and steps to reproduce. Issues are public. Keep raw logs, serial numbers and personal information private.
- **In-app feedback** works without signing in. You can attach up to three images, choose whether to include device information and diagnostic logs, and preview the report. An optional email address lets us follow up or notify you of a fix. It’s left out when you copy the report text. Hide personal details in images before sending.

When you tap **Send feedback**, the forwarding service emails your report to the developer and keeps the text for 30 days. If you include logs, they appear in the email body or, when you attach images, as a TXT file in the same email.

## FAQ

For more answers, go to **More → FAQ**.

- **The app keeps showing “Not connected”.** Pair and connect the earbuds in the system Bluetooth settings. Then open the case lid or put them in, and pull down to refresh on the home screen.
- **The earbuds don't connect to the phone automatically.** If they have also been used with a Mac, iPhone or iPad, a nearby Apple device usually takes them first. Tap **Connect** on the home screen, or tap the earbuds in the phone's Bluetooth list.
- **The earbuds won't connect automatically on a Xiaomi phone.** Try turning off Xiaomi's quick connect feature. On your phone, go to **Settings → Bluetooth → Additional settings** and turn off **Pair compatible devices**.
- **Nothing happens when I switch noise control modes.** Only one app can control the earbuds at a time. After you use your phone's own earbud controls or another AirPods app, that app takes over. Tap **Retry** on the home screen, or pull down to refresh, to control them in AirPords again.
- **There is no popup when I put my AirPods in, or the battery notification disappeared.** Most likely the system didn’t let AirPords start in the background, or it killed the app. Follow step 3 under First launch. To keep them working after you swipe AirPords away from Recents, turn on **Linked Start**.
- **The case battery shows "—".** The case reports its battery through the earbuds, so it is only available while the lid is open and at least one earbud is inside.
- **The phone warns that unknown AirPods are travelling with me.** Earbuds linked to an Apple account join the Find My network, and Android treats them as an unknown tracker. Check that the alert refers to your own AirPods before dismissing it.

## How it works

AirPods talk to Apple devices over a private protocol (AAP) on a classic Bluetooth L2CAP channel (PSM 0x1001). AirPords opens that channel through a hidden system API and exchanges protocol packets over it.

- The packet layout follows the community's reverse-engineering notes ([LibrePods](https://github.com/kavishdevar/librepods)). The code is an independent implementation
- The equalizer (opcode `0x63`) and the firmware build number decoding (for example `9503472` → `9B47`) were worked out in this project. See `aap/AapProtocol.kt`
- Automatic network requests check Apple’s firmware catalog and this repository’s releases. The feedback form only sends a report when you submit it. Diagnostic events exclude Bluetooth addresses, device names, serial numbers and raw packets. They stay on your phone until you send a report, and recent ones are kept after the app restarts. Opening GitHub does not share the form.

## Star history

If AirPords helps you, [give the project a star on GitHub](https://github.com/yinvoke/airpords).

[![Star History Chart](https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date)](https://www.star-history.com/#yinvoke/airpords&Date)

## License

This project is released under [GPL-3.0](LICENSE) with one additional attribution term (see [NOTICE](NOTICE)):

- You may use, modify and distribute it freely, including commercially
- If you publish a modified version, you must release its full source under GPL-3.0 as well
- When distributing this project or a modified version, you must state in a prominent place (such as the app's About screen, documentation or release page) that it is "based on AirPords (https://github.com/yinvoke/airpords)"
