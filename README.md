# Files — com.hizvoice.filemanger

A working starter scaffold for **Files**, an open-source Android file manager
built from scratch by hizvoice. Own build — not a fork, not based on someone
else's app. Copy *features / ideas* only, reimplement them your way.

- **App name:** Files
- **Package:** `com.hizvoice.filemanger` (spelled exactly as given)
- **Language:** Kotlin
- **UI:** Jetpack Compose only — **NO XML layout files**. The only XML files
  in the project are `app/src/main/AndroidManifest.xml` (required by Android)
  and `app/src/main/res/xml/file_paths.xml` (required by FileProvider for Share).
- **Min SDK:** 30 (Android 11+), **Target SDK:** 35, **Compile SDK:** 35
- **UI style:** Material 3 Expressive (dynamic colour on Android 12+)

## Updates (V1.5.35)
- Player: Snapshot icon bigger; Playlist top-right icon hidden (middle swipe opens the list).
- Equalizer presets are pills on the Files dark player background.
- Predictive back gesture everywhere (folders, viewers, player, Settings): screen follows the edge swipe, cancel settles back; player side/middle gestures unchanged.
- Dual pane: bigger proper icons/thumbnails (images/videos show thumbnails), tap opens/plays like Browse, long-press/⋮ opens the full Browse menu.
- Themes: Default | Dark | AMOLED (true black); Dual Pane theme name gone, saved choice migrates to Dark.

## Updates (V1.5.34)
- Player: duplicate Info top icon removed; Fullscreen (before Shuffle) and Snapshot (after Repeat) now on the player, out of the sheet.
- Up next list is pills on the dark sheet, each track its own pill (no white board).
- Gestures: left side swipe = brightness, right side = volume, middle swipe up = Up next list.
- Sleep timer removed (same job as Stop); Stop timer slider visible in the sheet like Aspect/Speed, no tap to reveal; stop-at-end-of-track pill kept.
- Options grid even: fixed 4 columns, same space both sides.
- SD card opens: home is internal only, SD root opens as a folder (+ /storage fallback for ROMs reporting no volume path).
- Settings makeover: clean grouped rows, icon chips, short subtitles, choice pills with check.

## Updates (V1.5.33)
- Status bar readable in the player/photo viewer: black bar area with white icons (was white-on-white over the light theme).
- Aspect ratio slider names every stop (Best fit / Fit / Fill / 16:9 / 4:3 / 16:10 / Original), selected highlighted; Speed slider snaps to named defaults 0.25x-4x (0.5x, 1x, 1.5x...).
- Sleep timer and Stop after each get a time slider (Off-120 min, 5-min steps): Sleep pauses, Stop after fully stops; stop-at-end-of-track kept as its own toggle.

## Updates (V1.5.32)
- Player cleanup: Aspect ratio and Speed sliders replace Volume/Brightness; Info, Share, Playlist and Cast are top-right player icons; remaining options are circle icons with names below; duplicate Playback mode removed from the menu (shuffle/repeat stay on the player); transport pill background fully transparent, buttons only.
- Dual Pane theme is now its white clean UI across the whole app (white background, clean icons, blue active path), not just a black theme.

## Updates (V1.5.31)
- Player makeover: transport raised in a transparent glass dock with a clear gap above Delete (no accidental deletes aiming for pause).
- Player options is a clean dark bottom sheet: icon grid Playlist / Share / Subtitles / Audio track / Cast / Info / Background playback / Floating, Volume + Brightness sliders, Playback mode segmented (Repeat all / Repeat one / Shuffle / Stop after), remaining options as word pills below.
- Compress audit: Recent/Bookmarks Compress was dead, now wired; 7zz level/dict/split/update/header/solid/SFX/test/benchmark + read formats exposed in dialog.
- Settings UI: pill choices like Clean/Dev, compact rows, no radio cards.
- Themes: Liquid Glass/AMOLED/Light/Dark removed; only Default + Dual Pane UI theme, saved old choice migrates to Default.
- Themed icon fixed: proper folder-stack monochrome silhouette in safe zone (was solid brown blob).
- Dual pane polish: theme dark/glass translucent panes, compact rows, no wasted top space.
- Cast: real DLNA casting to smart TVs on the same Wi-Fi (discover, stream current file, Pause/Play/Stop TV). Chromecast not supported. Vault files never cast/share.

## Updates (V1.5.30)
- Status bar no longer overlaps the app title on any screen (Terminal and Dev included): one root status-bar inset for the whole app.
- One name everywhere: Terminal (bottom tab, Dev tile, Terminal here, Settings Terminal / ADB). No CMD label left.
- Every plain Android dialog is now a Files word-pill sheet from the bottom, themed Classic / Liquid Glass.
- Terminal adb pairing from the notification shade (Shevery-style): tap Pair from notification in Settings, open the pairing dialog, type the 6-digit code in the Files notification; pairing port found by mDNS, in-app fields stay as fallback.
- Player ⋮ menu is a grouped word-pill sheet (Playback / Video / Tracks / Tools), same items, no plain beige list; audio and video.
- Extractor choices say exactly what they are: No watermark, Normal (with watermark where that is the stream), Normal quality, Audio only.

## Updates (V1.5.29)
- TikTok/page downloads carry extractor cookies/Referer/User-Agent to the CDN (fixes HTTP 403 after quality choice); robust page fetch variants (fixes HTTP 400), honest errors, resume/retry keep headers.
- Android 17 foreground-service crash fix: every background service (tasks/torrent, downloads, FTP, Wi-Fi share) foregrounds immediately in onCreate.
- Settings: automatic update check toggle + Check now; Recycle Bin retention 7/15/30 days (default 15).

## Updates (V1.5.28)
- Fix extractor \u002F URL decode (host "u002f" DNS fail).

## Updates (V1.5.27)

- Downloader extracts page links (YouTube, TikTok, Facebook, Instagram, X) with quality/audio choice; share a link to Files.
- Downloads always get the correct extension (MIME + magic bytes); finished downloads open in the player/viewer.
- Dual Pane MT-style left/right pages (swipe/tap switch, copy/move between, root-aware start, remembered folders).
- Settings → Tabs: left tab chooser Recent / CMD / Dual Pane / Root (Recent default; CMD-replace setting migrates).
- Torrent/magnet download (libtorrent native), Files Download share target, downloads MediaStore-scanned into Recent; extractor prefers no-watermark stream where exposed.
- HyperOS theme removed (saved choice moves to Files Classic).
- 7-Zip: level 0/1/5/9, dictionary 1-64 MB, split volumes (.001...), update existing, AES-256 content encryption, integrity test + LZMA2 benchmark. Library limits: filenames visible (no header encryption), no solid, no ISO/WIM/CAB/DMG, no SFX.

## Updates (V1.5.26)

- Whole-UI theme system: Files Classic, Liquid Glass Light/Dark (real frosted glass everywhere), AMOLED Black, with preview cards and Reduce effects.

## Updates (V1.5.24)

- CMD keyboard Enter is ↵ (not ✓ Done), cursor sits
  right after the prompt, duplicate shell prompt removed.

## Updates (V1.5.23)

- Trash Cancel safe (metadata per item, partial Undo).
- CMD one prompt line, extra-keys above keyboard,
  session persists across tabs.
- adb hidden in PATH; pairing in Settings → CMD / ADB.

## Updates (V1.5.22)

- Vault cancel safe + faster, circle jobs never stick.
- CMD black-box PTY terminal, bundled adb remembered
  wireless pairing, CMD tab instead of Recent option.

## Updates (V1.5.21)

- Sending files to Vault no longer opens the Vault:
  PIN prompt only, then straight back to where you were
  while encrypting runs in the background on the progress
  circle (cancel there). Vault contents are never shown
  during a send, from Browse, Recent, Bookmarks, player
  or photo viewer.

## Updates (V1.5.20)

- LibVLC is now the official player engine (3.6.5,
  arm64-only, slim packaging): VLC-level format support
  including MKV other players refuse, with wired speed,
  audio/subtitle tracks, external subtitles, equalizer,
  aspect ratio, audio/subtitle delay, sleep timer,
  snapshot and shuffle in the player ⋮ menu.
- Fixed a crash when stopping playback (released player
  was queried during release).
- Aspect ratio modes now set scale + aspect + crop so
  Best fit / Fit / Fill / 16:9 / 4:3 / 16:10 / Original
  visibly change the picture.
- Vault is a compact list: tap opens in the matching
  in-Vault player/viewer, long-press/⋮ has Remove from
  Vault, Extract to Download, Delete and Properties;
  fingerprint/credential options collapsed under
  Vault settings.
- Global progress circle bottom-corner for move / copy /
  delete / restore / extract / zip / Vault send /
  downloads: % ring, tap expands job list with cancel,
  screen stays fully usable, no blocking dialogs.
  Vault send asks PIN once and returns to Browse.
- Auto floating video (PiP) on Home while a video plays,
  toggle in player ⋮; Vault video never floats.
- One-time fix: a stuck "Apply view to all" flag from
  before V1.5.19 is cleared on upgrade.
- Top ⋮ sheet cleaned up (V1.5.19): the duplicate View options
  (List / Grid / Apply view to all) are removed — the
  List/Grid toggle icon already sits in the top bar, and
  per-context view choices still persist.
- Menu style Pill / Radial quick switch added to the sheet
  (same setting as Settings -> Menu style, in sync both
  ways), with Settings beside it. Sort by and Dev stay.

## Updates (V1.5.18)

- Radial menu shrunk ~30% (smaller circles, tighter ring,
  smaller center) after phone feedback it ate half the screen.
- Selection actions are radial too when Menu style is Radial:
  a compact count button sits bottom-right while selecting
  (files stay tappable, list scrolls); tap it and the ring
  opens around the selected count — Select all, Copy, Cut,
  Vault, Share, Bookmark, Dev, Close, with Delete separate in
  red at the bottom. Tap outside closes the ring only, Close
  exits selection. Pill style keeps the old selection bar.
  Works in Browse, categories, search and Recent.

## Updates (V1.5.17)

- New radial option menu: Settings -> Menu style -> Radial.
  Select, Copy, Move, Share, Rename, More ring around the file
  thumbnail (icon + word), Delete separate in red at the
  bottom, More opens the full options. Works in Browse,
  categories, search, Recent and Bookmarks; Pill stays the
  default. Player untouched.

## Updates (V1.5.16)

- Fix: long-pressing a category tile now lifts it and drag
  rearrange works (V1.5.15 long-press did nothing — the tap
  handler consumed the long-press before the drag could arm).
  Tap still opens, order still persists, reset in Settings.

## Updates (V1.5.15)

- Tabs: Recent | Browse | Clean (app opens on Browse). Folder-only
  predictive swipe-back from the left edge; player untouched.
- Delete / permanent delete / Restore show progress (count, current
  file, size), completion + Undo (move to Trash), named failures.
- Category tiles rearrange by long-press drag; order persists,
  reset in Settings. Update notes render clean, no raw markdown.
- Files is public and releases are published on GitHub Releases.
  Settings → About → **Check for updates** checks the latest release,
  downloads the APK in-app and opens the Android installer.
- Recent hides everything under an `Android` folder (WhatsApp media
  flood) and any file below 1 MB (1 MiB); Browse, Categories and
  Search still find those files.

## Network (V1.2.0)

- **SMB / SFTP / WebDAV clients** — Categories → Network: saved
  connections (credentials AES-256-GCM encrypted with an Android
  Keystore key), browse, download/upload with progress + cancel,
  rename/delete/mkdir. SMB via smbj, SFTP via sshj (password or
  key file, host-key trust-on-first-use), WebDAV own client.
- **HTTP WiFi share** — serve a folder to any browser on the same
  Wi-Fi, optional PIN, QR code for the address, foreground service.
- **FTP folder picker** — the FTP server can serve a chosen folder,
  not only internal storage root.
- **Download manager** — paste a URL, pause/resume (Range),
  cancel, notification progress, SHA-256 computed on completion.

## What works (V1.0)

V1.0 (2026-12-11) — the V1 roadmap build:

- **Recycle Bin (30 days)** — Delete moves items to `.FilesTrash`;
  Clean → Recycle Bin lists them with days left, Restore, Delete
  forever, Empty bin. Entries older than 30 days purge on app start.
- **Real Clean tools** — Junk scan (app caches, temp files, thumbnail
  caches, empty folders, large old files) and a hash-based duplicate
  finder (size → partial hash → SHA-256). Everything cleaned goes to
  the Recycle Bin, never straight to permanent delete.
- **PDF reader** — in-app PdfRenderer viewer with zoom + page count.
- **Media player** — Media3 ExoPlayer for video/audio in-app with a
  real queue: opening a file queues its list, playback auto-advances,
  Next/Previous, Up next list, shuffle and repeat (off/all/one), seek
  bar, fullscreen video, per-file resume positions. Audio keeps
  playing in the background via a MediaSessionService with a media
  notification (artwork + transport controls); video pauses when
  you leave the player (V1.0.2).
- **Category counts** — cached and shown instantly on Browse return;
  refreshed silently in the background (V1.0.1).
- **XAPK/APKS install** — split bundles install through a
  PackageInstaller session; OBB files copy to Android/obb/<package>/.
- **payload.bin reader** — parses the OTA header + manifest and lists
  partitions with sizes and SHA-256 hashes. (Extraction is not in
  V1.0: it needs brotli/xz operation decoding.)
- **FTP foreground service** — the FTP server now runs with a
  persistent notification and survives backgrounding.
- **Hidden files** — dot files/folders are hidden by default in
  Browse, Recent, Search and Categories; Settings → "Show hidden
  files" reveals them. Recent ignores files under 1 KB.
- **Selection checkboxes** — multi-select shows a checkbox per row,
  with Select all in the selection bar.

V0.1.6 (2026-12-11): no welcome screen (first launch goes straight to
the All Files Access page), Recent tab, slim tab bar, text-only chips.

## Earlier: V0.1.4

V0.1.4 (2026-12-11, from phone feedback):

- **Top ⋮ menu** — Sort by (Name / Newest / Largest, checkmarked and
  persisted) and **Settings** moved into a top overflow menu; the inline
  sort row is gone.
- **Settings screen** — Theme mode (System / Light / Dark) and a Dynamic
  colour (Material You) toggle, applied immediately and persisted.
- **FTP chip** — FTP left the Share sheet and now lives as a card in the
  Categories grid; tapping it opens the FTP screen (start/stop, shows the
  `ftp://` address and connection status, serves internal storage
  read-only; keep Files open while transferring).
- **Share cleanup** — folders no longer offer Share; file rows show only
  the ⋮ button (Share lives in the file ⋮ menu); the Share sheet is now
  system share chooser (Quick Share when available) + Copy path.

V0.1.3 (2026-12-11, from phone screenshots):

- **File options menu (⋮)** — Open with, Copy, Move, Select, Share, Rename,
  Delete, Properties. Copy/Move use a clipboard: open the destination folder
  and tap **Paste** (progress dialog, cancelable, name collisions become
  "name (1).ext"). Multi-select bar has Copy/Move/Share/Delete.
- **Sizes fixed** — decimal units matching Android Settings (3.4 MB reads
  3.4 MB, storage reads GB not TB).
- **Tab bar** — proper height/insets (no clipped icons); hides while
  scrolling down, returns on scroll up.
- **Back gesture ladder** — back clears selection/search, climbs folders,
  Clean → Browse; only Browse home exits.
- **MediaStore categories** — Images/Videos/Audio/Documents/Downloads/APKs/
  Archives, Recent and Search now use MediaStore, so WhatsApp/Telegram deep
  media counts and shows correctly. Folder browsing stays on the File API.
- **First-launch permissions** (V0.1.2) — All Files Access, Notifications,
  Install unknown apps, requested up front.
- **Clean tab** (V0.1.2) — slim storage summary + compact 2-column tiles.

V0.1.1 was the redesign from the first phone test (2026-12-11):

- **Browse home** — Material 3 SearchBar (live results while typing),
  **storage cards** for Internal storage and removable SD (when present)
  showing remaining space with a usage bar — tap a card to browse that
  storage — and a **2-column category grid** (Images, Videos, Audio,
  Documents, Downloads, APKs, Archives) with file counts; tapping a
  category filters the list. Recent files, sort (Name / Newest / Largest),
  multi-select (long-press), folder navigation, sizes and dates.
- **Per-file Share** — the Share button on any file/folder (or multi-select)
  opens a sheet: **Share via apps** (system share sheet — Quick Share appears
  automatically when the phone supports it; nothing OEM-specific hardcoded),
  **FTP share to PC** (read-only anonymous FTP on port 2121, keep Files open
  while transferring), and **Copy path**.
- **Compact tab bar** — Browse + Clean only (the old Share tab is gone),
  56dp with small icons/labels for easy reach.
- **Built-in text reader** — tap a `.txt` / `.md` file to open it in-app
- **Clean tab** — real storage usage bar (StatFs) plus placeholder cards
  for junk, duplicates, Recycle Bin (30 days), and auto-grouping

## What is NOT implemented yet (TODO stubs in code)

Marked `TODO V1` / `TODO V2` in code comments:

- **Still to come:** payload.bin partition extraction (brotli/xz ops),
  background copying with progress
  notification, auto-grouping with preview (Clean tile), ZIP/7z
  browsing, Safe Folder, favourites.
- **V2 — Office readers** (`office/OfficeReaderStub.kt`): Word, PowerPoint,
  spreadsheets — simplified view, not pixel-perfect

## Root mode (V1.0.3)

- **Settings → Root access** (off by default): enabling runs a `su`
  grant check (approve in FinaSU/Magisk); the toggle only sticks when
  root answers uid=0.
- With root on, Browse gains a **Root chip** (opens `/`), a ROOT
  badge, quick-jumps (pstore, /data/adb, /, Internal) and a
  go-to-path field. Protected folders list through a persistent
  `su` shell (`root/RootShell.kt`, paths single-quoted).
- Copy/Move/Delete/Rename/Properties work on protected paths;
  copies to user storage get readable permissions (644/755), so
  e.g. `/sys/fs/pstore` records copy cleanly to Download. Deletes
  try the Recycle Bin first; items that cannot move (e.g. /sys)
  need an explicit "Delete permanently (root path)" confirmation.
- Opening/sharing a protected file copies it to the app cache with
  root first, then opens/shares the copy.
- Mount/remount operations are out of scope. Shizuku support is a
  possible later addition; V1.0.3 uses `su` only.

## How to open and build in Android Studio

1. Install **Android Studio** (Ladybug or newer) with **JDK 17**
   (bundled with Android Studio).
2. Open Android Studio → **Open** → select the `files-app` folder.
3. Let Gradle sync finish. It downloads Gradle 8.11.1, AGP 8.5.2,
   Kotlin 2.0.21, and Compose BOM 2024.09.00 on first sync — you need
   internet for the first sync.
4. If prompted, install SDK Platform 35 and accept the licences
   (SDK Manager → SDK Platforms → Android 15, API 35).
5. Run: select a device (emulator API 30+ or a real Android 11+ phone)
   → press **Run ▶** (or `./gradlew installDebug` from a terminal).

> On a real phone, grant **All Files Access** when Browse asks for it,
> or the file list will be empty. That is expected Android 11+ behaviour.

## Build on GitHub — no PC needed

If you don't have a PC, build the APK in the cloud with GitHub Actions
(workflow: `.github/workflows/android.yml`):

1. Create a new repo on GitHub (on your phone, in the GitHub app or browser),
   e.g. `Files`.
2. Upload this whole `files-app` folder to that repo.
3. Go to the repo → **Actions** tab → run **Build Files APK**
   (it also runs automatically on every push to `main`).
4. When it finishes, open the run → **Artifacts** → download
   `Files-debug-apk` → unzip it on your phone → install
   `app-debug.apk`.

No Android Studio, no JDK, no SDK needed on your side — GitHub does the build.

## Project layout

```
files-app/
  settings.gradle.kts / build.gradle.kts / gradle.properties
  gradlew / gradlew.bat / gradle/wrapper/
  app/
    build.gradle.kts
    src/main/AndroidManifest.xml        # the ONLY XML file
    src/main/java/com/hizvoice/filemanger/
      MainActivity.kt
      ui/theme/Theme.kt                 # Material 3 Expressive, Kotlin only
      ui/FilesApp.kt                    # Browse / Clean tabs (compact bar)
      ui/browse/BrowseScreen.kt         # SearchBar, storage cards, category grid
      ui/clean/CleanScreen.kt
      ui/share/ShareSheet.kt            # per-file Share sheet
      share/FtpServer.kt                # read-only FTP server
      ui/reader/TextReaderScreen.kt
      data/FileRepository.kt            # clean-room file backend
      data/Permissions.kt               # All Files Access flow
      media/VlcPlayerStub.kt            # TODO V1
      rom/PayloadBinStub.kt             # TODO V1
      root/RootShell.kt                 # V1.0.3 su shell
      root/RootFiles.kt                 # V1.0.3 root file ops
      office/OfficeReaderStub.kt        # TODO V2
```

## Licences

This starter is your own code. Do not paste GPL code from other file
managers into it — copy the *idea*, write your own code. Reuse only
permissive libraries (Apache-2.0 / MIT) and keep their licence notices.
If you later decide to fork a GPL app instead, that app must stay GPL-3.0
and you must ship its source. This starter, as written, is yours to
licence as you choose.

## Roadmap

- **V1:** Clean cards, Categories/Recent, Trash 30-day, ZIP/7z, light
  viewers, Safe Folder, favourites,
  Material 3 Expressive, payload.bin reader, APK/XAPK install, VLC player
  (FTP share + system share sheet done in V0.1.1; FTP foreground service next)
- **V2:** Dual-pane, duplicates + Disk Map, batch rename, cloud/NAS,
  app manager, Shizuku, semantic search, scanner, gestures
