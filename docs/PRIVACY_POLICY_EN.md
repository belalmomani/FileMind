# Privacy Policy — FileMind

**Last updated: 2026-11-25 · Contact: bilalalmomani90@gmail.com**

## In short

- No accounts, no sign-in: **we never ask for your name, email or phone number**.
- **FileMind does not upload your files, file names or file contents** to any server. Indexing, search and analysis all run on your device.
- The only data that leaves your device: (a) advertising data collected by the **Start.io** ad SDK, and (b) crash reports **only if you turn them on** (Firebase Crashlytics).
- **We do not sell your data.**

## What the app does

FileMind is an Arabic-first file manager that runs on your device: browse, move, copy and delete files (to a restorable bin), Arabic search, duplicate and similar-photo detection, WhatsApp and photo cleaning, archive viewing, an encrypted vault, and file transfer to a computer.

## Data that stays on your device

- A cached index of file names, paths, sizes and dates (refreshed on scan, clearable in Settings), your settings, saved filters and tasks, an operations log, and unfinished operations to resume.
- **WhatsApp cleaner:** the app reads the names and paths of media files inside WhatsApp folders only to group them and compute their size. It does not read chats and does not contact WhatsApp.
- **Photo cleaner:** blur and similarity detection analyses a small copy of each photo **on your device only**; nothing is sent anywhere.
- **Storage forecast:** once a day the app records how much storage is used on your device (one number per day, last 90 days) to compute the forecast.
- **Bin:** deleted files move to an in-app bin (or the bin folder inside a granted folder) and are removed permanently after the period you choose; you can restore them or empty the bin.
- **Most-used folders:** a local counter of how often you open each folder, to show the top ones on the home screen.
- All of this is removed by clearing it inside the app, clearing the app data, or uninstalling.

## Private vault

- Files you put in the vault are encrypted inside the app's private storage with **AES-256-GCM**; their names are encrypted too.
- The encryption key is protected by the Android Keystore and never leaves your device.
- The vault opens with your fingerprint, face or screen-lock PIN through the system prompt. **The app never receives biometric data**, only a success/failure result.
- **There is no backup or recovery:** uninstalling the app or clearing its data permanently loses the vault contents.
- The vault screen blocks screenshots, and temporary decrypted previews are deleted when you leave the screen and at every app start.

## Transfer to computer (optional)

- It runs only after you tap "Start". It starts a small web server **on your phone** that you open from your computer's browser over the local network or a USB cable, protected by a 6-digit PIN shown on your screen.
- Files go directly between your phone and your computer, **never through any external server**. It cannot delete or overwrite files and cannot reach Android/data.
- It runs in the background with a permanent notification that has a "Stop" button. The connection is plain HTTP (not encrypted), so do not use it on public networks.

## Ads (Start.io)

- The app shows **a full-screen ad at most 3 times per day**, only at calm moments (when you return to the home screen after using a screen), and never during moving, copying, deleting or organising files.
- The **Start.io** SDK automatically collects, for advertising purposes only: the **advertising ID** (if available), the **IP address** and the approximate location derived from it, device and network information, possibly information about installed apps when an advertising ID is available, and ad-performance and crash diagnostics. **The app does not request the location permission**, so no precise location is collected.
- **The app does not pass any file names or contents to the ad SDK.**
- You can reset or delete your advertising ID in Android Settings → Privacy → Ads. Start.io provides its own consent/disclosure mechanism and lets users exercise their rights; details: [Start.io privacy policy](https://www.start.io/policy/privacy-policy/).

## Crash reports (optional — off by default)

- Nothing is sent until you turn it on in Settings. When enabled, the app uses **Firebase Crashlytics** (Google) to send a report when a crash happens: device model, OS and app version, technical crash log and an install identifier. No file name, path or content is sent on purpose. You can turn it off at any time.
- Details: [Firebase privacy](https://firebase.google.com/support/privacy) and [Google privacy policy](https://policies.google.com/privacy).

## Permissions and why we ask for them

- **Photos, videos and audio** (`READ_MEDIA_*`, and `READ_EXTERNAL_STORAGE` on Android 12 and below): to show, group and clean your files. You can decline and use the in-app Browser to pick folders manually.
- **All files access** (`MANAGE_EXTERNAL_STORAGE`): optional and requested only through a button you press. It is needed because the app is a **file manager** that browses all device storage and moves, deletes and searches folders, documents and archives. Nothing from it is sent anywhere, and you can revoke it at any time.
- **Media location** (`ACCESS_MEDIA_LOCATION`): only for the optional "Photo map" feature; photo coordinates are read on your device and never sent.
- **Internet and network state** (`INTERNET`, `ACCESS_NETWORK_STATE`): for ads, for crash reports if you enable them, and for transfer to a computer over the local network.
- **Foreground service / data sync** (`FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`) and **notifications** (`POST_NOTIFICATIONS`): to finish a large move/copy you started in the background and to run the computer-transfer service, with a notification that has a "Stop" button.
- **Biometrics** (`USE_BIOMETRIC`): to unlock the vault.
- **Advertising ID** (`AD_ID`): used by the ad SDK to show ads.
- **Voice commands:** use your device's speech recognition service; it may process audio (not files) through its provider under its own policy. The app does not request the microphone permission itself.

## Location data in photos (optional feature)

The photo map is off by default. If you turn it on, the app reads GPS coordinates stored inside your photos (EXIF) on your device and plots them on a local grid. **No map service is used, and no location or photo is sent anywhere.** You can turn the feature off and delete the saved locations in Settings at any time.

## Sharing

- We do not sell your data. The only parties that may receive data from you are **Start.io** (ads) and **Google Firebase** (crashes, only if you enable them), as described above.
- Transferring files to your computer or another app happens **at your command**; it is not sharing with a third party.
- We may disclose information if required by law.

## Retention and deletion

- Local data stays on your device until you clear it inside the app, clear the app data or uninstall.
- We have no accounts, so we hold no personal data to delete. To delete data held by Start.io see its policy, or email us and we will help you reach them.

## Security

Your local data is protected with platform tools (app sandbox, Android Keystore, vault encryption) and the app stores no passwords. No security is absolute, so keep a backup of important files.

## Children

The app is not directed to children under 13 (or under the legal age in your country) and does not knowingly collect their data. If you learn that a child used it, email us.

## Your rights

You can remove any added folder, clear the index and log, turn crash reports off, revoke any permission in system settings, and uninstall to remove local data. Depending on your country's law (e.g. GDPR) you may request access to, correction or deletion of your data, or object to its processing; email us below and we will reply within a reasonable time.

## Changes to this policy

We may update this policy when features are added; the last-updated date is at the top and the current version is always available at this link.

## Contact

Questions or requests: bilalalmomani90@gmail.com
