# نصوص تصاريح الأذونات الحساسة (انسخها كما هي إلى Play Console)

كل نص بالإنجليزية لأن المراجعين يقرؤون بها. تُرسل من: **App content ← (اسم التصريح)**. اربط بكل تصريح فيديو العرض المذكور في `DEMO_VIDEOS.md`.

---
## 1) All files access — `MANAGE_EXTERNAL_STORAGE` (Permissions declaration form)
*(سياسة Google: يُسمح لمديري الملفات والبحث على الجهاز وتشفير الملفات ونقل الملفات بين الأجهزة، بشرط أن تكون وظيفة أساسية لا يمكن تحقيقها بـ SAF/MediaStore، وأن لا تُستخدم لغرض غير مُعلَن.)*

**Core functionality that requires the permission:**
> FileMind is a general-purpose FILE MANAGER. Its core purpose is to let the user browse, search, copy, move, rename, compress/extract and delete (to a recoverable bin) files and folders anywhere on internal and removable storage, to encrypt files in a private vault, and to transfer files between the phone and a computer. All of these are the primary, user-facing features of the app (see the video).

**Why the alternatives are not sufficient:**
> (1) MediaStore only exposes images, video and audio, not documents, archives, APKs, e-books or arbitrary files, and not other apps' media folders such as WhatsApp media. (2) The Storage Access Framework requires the user to grant each folder one by one, cannot grant the root of storage or the Downloads folder on Android 11+, and cannot be used for recursive search, bulk move/organise and cleaning across the whole storage, which is what a file manager does. (3) The Photo Picker is a one-time selection tool and cannot browse a file system.

**How the data is used:**
> File names, sizes and dates are read on the device only to display, search, group and organise files. Nothing is uploaded; the permission is never used for advertising, analytics or any undisclosed purpose; the app passes no file names or contents to the ad SDK. The permission is optional: without it the app still works with MediaStore and folders granted through SAF, with reduced functionality.

**Where it is requested:**
> Only when the user taps "Memory" or "Transfer to computer", or deletes a file type that Android does not let apps delete otherwise; first an in-app screen explains why, then the user opens the system settings screen themselves.

---
## 2) Photo and video permissions — `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` (Photo and Video Permissions declaration)
**Core functionality:**
> Photo and video management is a core part of the file manager: browsing all photos/videos by folder and by date (timeline, photo wall), detecting exact duplicates and similar shots, finding old screenshots and blurry photos, WhatsApp media cleaning, an optional on-device photo map, and an in-app image/video viewer.

**Why the Android Photo Picker is not enough:**
> The Photo Picker returns a one-time selection of a few items. These features must analyse and list the user's whole library persistently (thousands of items, sorted by size/date/folder) to find duplicates, similar and blurry photos and large videos, then let the user review and delete them. That requires broad, ongoing read access to the media library.

**User choice:**
> The permission is requested at runtime with an explanation. If the user declines, the app remains functional through the in-app Browser (folders granted via the system folder picker) and no feature is blocked.

**Data handling:** Analysis (hashes, sharpness) is done on the device. No photo or video leaves the device.

---
## 3) Foreground service permissions — type `dataSync` (Foreground service declaration)
**Which tasks use the foreground service (both are started by a user tap):**
> (a) "Run in background" for large file move/copy operations: the app continues a user-started, resumable bulk transfer of files while the user leaves the app. (b) "Transfer to computer": a user-started local web server through which the user moves files between the phone and a computer (Wi-Fi or USB tethering); a permanent notification shows the status and has a Stop button.

**Is the task user-initiated and perceptible?** Yes: it starts only after the user taps the button, shows an ongoing notification with a Stop action, and stops when the operation finishes, the user taps Stop, or the system's data-sync timeout is reached (the service handles `onTimeout` and shuts down cleanly).

**User impact if the task is deferred or interrupted:**
> A large move/copy would stop halfway (the app journals progress and can resume it later), and an active computer transfer would disconnect, failing the user's current upload/download.

**Can the task be deferred by the system?** No — the user is waiting for it to complete.

**Declared FGS type:** Data sync (`FOREGROUND_SERVICE_DATA_SYNC`). *(إن عرض النموذج خياراً أدق مثل «file transfer between devices» فاختره؛ وإلا اختر Data sync.)*

---
## 4) Advertising ID declaration
**Does your app use the advertising ID?** Yes. **Purpose:** Advertising (the Start.io ad SDK). The app declares `com.google.android.gms.permission.AD_ID`. The app is not directed to children.

## 5) أذونات لا تحتاج نموذجاً لكن اشرحها عند السؤال
- `USE_BIOMETRIC`: فتح الخزنة. · `POST_NOTIFICATIONS`: إشعار الخدمة الخلفية. · `ACCESS_MEDIA_LOCATION`: ميزة «خريطة الصور» الاختيارية (على الجهاز فقط). · `READ_MEDIA_AUDIO`: عرض ملفات الصوت في مدير الملفات.
