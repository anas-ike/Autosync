# Features

[← Docs](README.md) · [Main README](../README.md)

| Area | What you get |
|---|---|
| **Home** | Scrollable storage-first home: cloud-storage ring (used/free/total), Sync/Add/Scan, dashboard tiles, storage by folder & account, pair toggles, next sync |
| **Folder pairs** | Local folder (Android picker, no broad storage permission) ↔ remote folder; bottom-sheet selector for every provider — search, breadcrumb, create folder, real item counts where reported |
| **Sync methods** | Two-way · Upload only · Upload then delete · Upload mirror · Download only · Download then delete · Download mirror |
| **Scan & preview** | Already in cloud / already synced / to upload-download-delete, counts + sizes. **Re-upload all** updates existing files, no duplicates |
| **Autosync** | Background (survives reboot), instant upload, Wi-Fi/charging only, min battery, max file size, interval from 15 min |
| **Activity** | Sync status + recent changes, type/date filter, date-wise dropdowns, tap error → plain-language reason |
| **Pair options** | Exclude hidden/subfolders, delete empty subfolders, include/exclude globs (`* ** ? [abc] {a,b}`), OFF = nothing uploads |
| **Safety** | Hold-to-confirm deletes, one tap = one sync, per-file retry, resumable uploads, parallel transfers (default 4, up to 8) |
| **Design** | Earthy Minimal: deep green/sage/sand/terracotta on cream light, deep-green dark, System/Light/Dark, liquid squash toggles, swipe tabs |

Screenshots: coming soon — real device shots only, no mockups.


## Gallery (preview branch, 1.1.0-preview)
- Gallery tab: connected clouds, multiple accounts per provider, unified gallery, folder/file browse with counts, search, grid/list, cached thumbnails.
- File ⋮: preview, download, rename, details, hold-to-delete.
- Viewer: swipe next/prev, idle-hiding controls, tap fullscreen, range-streaming video/audio with disk chunk cache.
- Backup pools: one device folder across same-provider accounts (fill → overflow), manifest replicated to every pool account, unified backup gallery, preview survives deleting the local set, download-all restore.
