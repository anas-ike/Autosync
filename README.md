# Lights Autosync

A lightweight, original Android clone of the Autosync (MetaCtrl) concept:
automatic two-way file sync & backup between folders on your phone and cloud
storage. Built for the Galaxy S25 Ultra and current Android (target API 37 /
Android 17, runs on Android 8.0+).

No Gradle, no AndroidX, no tracking. Plain Java + Android framework only,
so the APK stays small and fast.

## Features

- **Overview** — sync status, last sync + duration, recent changes
  (upload/download/deleted counts), cloud storage quota per account, Sync button
- **Folder pairs** — pair any local folder (Android folder picker / SAF, no
  broad storage permission) with any remote folder, with a remote folder browser
  and create-folder support
- **7 sync methods** — Two-way, Upload only, Upload then delete, Upload mirror,
  Download only, Download then delete, Download mirror
- **Pair options** — exclude hidden files, exclude subfolders, delete empty
  subfolders, instant upload, select files by name (include/exclude glob
  patterns: `*`, `**`, `?`, `[abc]`, `{a,b}`, `{1..10}`), enable/disable pair
- **Autosync** — background periodic sync (JobScheduler, survives reboot) with
  Wi-Fi-only, charging-only, minimum-battery and max-file-size limits.
  Manual sync ignores those limits, like the original.
- **v1.2.2 (versionCode 15)** — new folder selector for every cloud service (approved preview): bottom sheet with Choose folder header, provider card with Connected badge and clickable breadcrumb, search, folder rows with real item counts/dates where the provider reports them (Drive/Dropbox counts queried in the selector, OneDrive/Box/pCloud/Yandex inline, date-only elsewhere — never guessed), Create new folder, Current selection card and Select this folder button; loading, empty and plain-language error states with retry. Works for Google Drive, OneDrive, Dropbox, Box, pCloud, Yandex.Disk, Nextcloud/ownCloud/WebDAV, SFTP, FTP/FTPS, LAN/SMB and the Drive system-picker account. All other features unchanged.
- **v1.2.1 (versionCode 14)** — combined scrollable Home (approved preview, A+B+C): greeting/date + account chip, large centre cloud-storage ring with huge % and Used/Free/Total from real quotas, Sync now / Add folder / Scan quick actions, tappable dashboard tiles (folder pairs, accounts, next sync, parallel uploads), storage-by-folder bars from real sync snapshots, storage-by-account bars from real quotas, folder-pair list with liquid toggles, and next-scheduled-sync card with autosync toggle. Recent changes and sync status moved off Home: sync status + recent-changes summary now sit at the top of Activity, and the Folders header shows last-sync status. All other features unchanged.
- **v1.2.0 (versionCode 13)** — Warm Minimal redesign (approved preview): ivory/taupe/sage light theme and warm-charcoal dark theme with System/Light/Dark selector in More → Settings → Appearance, flat cards with thin borders, calm editorial header, original drawn icons, no glass/neon/ambient glow. New **Toggle Squash** liquid switches (thumb stretches/squashes with spring settle, tap or drag) for every toggle, and **Hold to Confirm** for destructive actions (delete pair/account, disconnect, clear history: press-and-hold ~1.2s with progress fill, release cancels). All sync features unchanged.
- **v1.1.3 (versionCode 12)** — sync-loop fix: one tap = exactly one sync (running guard + tap debounce in UI, Scheduler and service; completion never re-triggers), instant/autosync jobs skip while syncing and during a 60s cooldown after a sync, stopped jobs are not rescheduled, trigger source (manual/autosync/instant) logged in Activity, hero % is direct and monotonic (no count-up restart on refresh), stale progress cleared at sync start, single Overview refresh chain with no entrance-animation ghosting, notification permission asked once at launch only. Activity error rows are tappable: plain-language reason, what to do next, file/time, small technical detail, OK + Retry sync; Android .pending-* temp files (recordings still in progress) are excluded from sync by default.
- **v1.1.2 (versionCode 11)** — approved-preview build: calm storage ring (solid #0e9f7a filled arc, pale #33544c track, no glow), Activity filter sheet (type + date, Reset/Show results, active dot) with date-wise accordion history (latest date open), More tab rebuilt to the preview design (Accounts card with connected dot, wired Settings rows/toggles, About + Help), and the in-app user guide now points to our own https://autosync.lightsout.in/guide (new guide page on the website).
- **v1.1.1 (re-release, versionCode 10)** — fixes bottom nav stretching full-screen (MATCH_PARENT indicator inside wrap-content pill); nav is fixed 72dp, content flexes.
- **Swipe UI + storage ring (v1.1.1)** — swipe between Overview / Activity / Folders / More with drag-follow, snap/fling and a sliding bottom-nav indicator (manual Java paging, no AndroidX); Activity rows are uniform height with fixed circular status icons, equal summary chips, sticky Clear history / Show exclusions actions and sticky day headers; cloud storage is an animated ring donut with aligned Used / Available / Quota; custom-drawn icons throughout (no emoji in nav or cards), tabular numbers, human durations (23m 30s).
- **Design system UI (v1.1.0)** — React Bits-style effects recreated natively in Java (no React/WebView): full-bleed ambient-light hero with one key number first (sync % live, files synced otherwise) and count-up, layered glass cards floating over the hero, 8-point spacing grid, 4-step type scale, card entrance stagger, press micro-interactions, glass bottom nav/dialogs. Tokens in `Ui.java`, reusable as the app grows.
- **Fast parallel transfers (v1.0.6)** — cloud uploads/downloads run 4 files at once by default (More → Settings: 1/2/4/6/8), small files upload in a single request, large files use 20 MiB resumable chunks, folder listings are cached during a sync, and Overview/notification show live speed + ETA. Rate limits automatically reduce concurrency.
- **Modern UI (v1.0.5)** — app-themed dialogs, scan preview stat cards with Sync now / Re-upload all files, pair toggle OFF stops uploads immediately, redesigned Activity history, Google Drive connect is one button only.
- **Reliable uploads (v1.0.4)** — one sync at a time (duplicate triggers skipped), existing Drive files are never duplicated, chunked resumable uploads with automatic retry, clean error messages.
- **Scan / preview (v1.0.3)** — before saving a pair or syncing, scan local + cloud:
  folders/files already in cloud, already-synced files that will be **skipped**
  (same path + size is never re-uploaded), to-upload / to-download / to-delete
  counts and sizes. Live progress during sync: files done/total, data done/total,
  remaining size left, current file (Overview + notification)
- **Activity** — full sync history log, hide/show file exclusions
- **Security** — passwords, private keys and OAuth tokens encrypted with
  Android Keystore (AES-GCM); nothing leaves the device except to your provider

## Providers

| Provider | Status |
|---|---|
| Google Drive | ✅ **Direct account connection** — choose your Google account on the device and allow Drive access (v1.0.2+, app registered in Firebase project `lightsoutautosync`). Also: system-picker folder (v1.0.1) and advanced OAuth2 with your own Client ID |
| OneDrive, Dropbox, Box, pCloud, Yandex.Disk | ✅ OAuth2 + PKCE with **your own Client ID** (see below), or paste tokens |
| Nextcloud, ownCloud, WebDAV | ✅ server + username + password/app-password |
| SFTP (ssh/scp) | ✅ password or private-key file |
| FTP / FTPS (explicit + implicit) | ✅ |
| LAN/SMB (SMB2/3) | ✅ host/share + domain/user/password |
| MEGA | ⚠️ account can be saved; sync engine pending (needs MEGA native SDK + E2E crypto) |

### Cloud OAuth setup (one time, per provider)

This app embeds **no** third-party credentials. Create your own OAuth app with
the provider, register redirect URI `lightsautosync://oauth`, then enter the
Client ID (and secret if the provider requires it) in More → Add account.
Alternatively paste an access/refresh token in the Advanced fields.

- **Dropbox**: dropbox.com/developers → scoped app, permissions
  `files.content.write/read`, `files.metadata.read`, `account_info.read`
- **Google Drive**: Google Cloud Console → Drive API → OAuth client.
  Note Google restricts custom-scheme redirects for web clients; if your
  client type blocks it, use the token-paste fields.
- **OneDrive**: Azure app registration → delegated `Files.ReadWrite.All`,
  `offline_access`. Microsoft may require an `msauth://` redirect for native
  apps; token paste is the fallback.
- **Box / pCloud / Yandex**: create an app in their developer consoles and
  add the redirect URI above.

## Build

Requires JDK 17+ and Android SDK (`platforms;android-37`, `build-tools`).

```bash
export ANDROID_HOME=$HOME/Android/Sdk
./build.sh                                    # unsigned APK in dist/
KEYSTORE=release.keystore KS_PASS=... ./build.sh   # signed release APK
```

Create a signing key once (keep it safe — updates must use the same key):

```bash
keytool -genkeypair -keystore release.keystore -alias lights \
  -keyalg RSA -keysize 4096 -validity 10000
```

### GitHub Actions (signed APK on every push)

Muse's GitHub access cannot push workflow files, so add this once in the
GitHub web UI: **Actions → New workflow → set up a workflow yourself**, paste
[`docs/build-workflow.yml`](docs/build-workflow.yml), commit. Then add repo
secrets `KEYSTORE_BASE64`, `KS_PASS`, `KEY_PASS`
(`base64 -w0 release.keystore` gives the first one).

## Notes / differences from MetaCtrl Autosync

- Original code and design; not affiliated with MetaCtrl.
- Local folders use SAF: pick e.g. `DCIM/Camera` in the system picker.
  Android does not allow picking some root folders.
- SFTP host keys are trusted on first connect (no fingerprint prompt yet).
- Two-way conflicts: newer file wins (logged in Activity).
- Upload-only / Download-only remember what was transferred via a per-pair
  snapshot, so cloud-side deletions are not re-uploaded, matching the original.
