# Files

**Files** is an Android file manager, media player and developer toolkit by
**HIZVOICE** — built from scratch in Kotlin with Jetpack Compose.

Browse and clean storage, play almost any media format, encrypt private files
in a Vault, open and create archives with a real 7-Zip engine, download from
links and torrents, and inspect APKs, DEX files and Android partition images —
all from one app with its own word-and-pill interface.

## Screenshots

| Browse | Clean | Player |
| :---: | :---: | :---: |
| <img src="docs/screenshots/browse.jpg" alt="Files Browse tab with categories" width="240"> | <img src="docs/screenshots/clean.jpg" alt="Files Clean tab" width="240"> | <img src="docs/screenshots/player.jpg" alt="Files media player" width="240"> |
| **Player options** | **Dev** | **APK viewer** |
| <img src="docs/screenshots/player-options.jpg" alt="Files player options" width="240"> | <img src="docs/screenshots/dev.jpg" alt="Files Dev tab" width="240"> | <img src="docs/screenshots/apk-viewer.jpg" alt="Files APK viewer" width="240"> |

## Download

**Latest release: V1.5.47**

- Direct APK: https://github.com/HIZVOICE/Files/releases/download/v1.5.47/Files-V1.5.47.apk
- All releases: https://github.com/HIZVOICE/Files/releases
- SHA-256: see the V1.5.47 release notes
- Package: `com.hizvoice.filemanger`

Download the APK, allow "install unknown apps" for your browser or file
manager when Android asks, then install. Updates install over previous
versions — the official APK is always signed with the same fixed key
(certificate SHA-256
`609d1bb27866abc737fb14de53a3724dd3ed1541591bd420e519d799811c49ec`).

Files also checks GitHub Releases for updates in-app
(Settings → Check for updates; automatic checking can be turned off).

## Requirements

- **Android 11 or newer** (minSdk 30)
- **arm64 device** (arm64-v8a) — 32-bit and x86 devices are not supported
- All-files access is requested on first launch so Files can manage storage;
  notifications are requested only when a feature needs them (downloads,
  FTP, playback)

Root is **optional**. Everything works without it; root only unlocks the
root browser, permission/SELinux editing, remount and the root terminal.

## Features

### File manager

- Browse, Recent and Clean tabs, with a configurable left tab
  (Recent / Terminal / Dual Pane / Root)
- Categories: Images, Videos, Audio, Documents, APKs, Archives, Vault,
  Bookmarks — long-press a tile and drag to rearrange
- Search, sort, list/grid views, hidden-files toggle, storage cards for
  internal storage and SD card
- Copy, move, rename, share, properties, open-with, copy path — with
  progress, cancel and background jobs that don't block the app
- Multi-select with checkboxes and drag-select; pill or radial action menus
- **Dual Pane** (MT Manager style): two panes side by side in portrait,
  full paths, `..` parent row, date/size, copy/move across panes,
  Back/Forward/New/Swap/Up bar
- Bookmarks for files and folders, home-screen shortcuts
- **Recycle Bin** with 7 / 15 / 30-day retention (15 by default) and Undo
- Junk cleaner, duplicate finder and **Smart Cleaner** suggestions
  (big files, duplicates, watched videos, old downloads) — suggestions are
  previewed with reasons and never auto-delete anything
- Group files into Music / Videos / Documents with preview
- Batch rename with preview, split/merge files, MD5/SHA-1/SHA-256 checksums
- App manager: list, back up, uninstall, multi-select
- Predictive back gesture, own pill-style sheets everywhere — no plain
  Android dialogs

### Media player (LibVLC)

- Powered by **LibVLC 3.6.5**, so formats other players refuse — MKV, AC3
  audio and more — play directly
- Queue with auto-advance, next/previous, Up next list, shuffle, repeat
- Background playback with notification and MediaSession controls,
  picture-in-picture (manual and auto on Home), resume position
- Aspect ratio and speed (0.25×–4×) named sliders, equalizer presets,
  audio/subtitle track pickers, load external subtitle file,
  audio/subtitle delay, stop timer, snapshot to Pictures/Files
- Gestures: double-tap ∓10s (accumulates), horizontal swipe to change
  track, left/right side swipe for brightness/volume, middle swipe for
  Up next
- Fullscreen and Snapshot on the player, Delete within thumb reach
  (goes to the Recycle Bin, with Undo), Vault button on the player
- Photo viewer with pinch zoom, swipe between photos and EXIF details

### Vault

- PIN-protected encrypted private folder (optional fingerprint unlock)
- Send to Vault from Browse, Recent, Bookmarks, player or photo viewer:
  PIN prompt only, encryption runs in the background, you return to where
  you were instantly — the Vault list never opens during a send
- Discreet generic notification that doesn't reveal Vault activity
- Tap an item to open it inside the Vault with the matching player/viewer;
  remove-from-Vault lives in the item menu

### Archives (real 7-Zip)

- Built-in **7zz** binary from the official 7-Zip source — not a library
  shortcut
- Open, list, extract and test: ZIP, 7z, TAR, GZIP, XZ, BZIP2, RAR,
  ISO, WIM, CAB, DMG and more, including split/multi-volume archives
- Create ZIP and 7z with compression level, dictionary size, solid mode,
  split volumes, update-existing, AES-256 content encryption and
  header/filename encryption, self-extracting (SFX) archives
- Browse inside archives without extracting first

### Downloads

- Link extractor for public posts and pages — YouTube, TikTok, Facebook,
  Instagram, X and direct links — with **No watermark | Normal |
  Audio only** choice where the site exposes those streams
- Quality/audio selection, title-based filenames, pause/resume,
  segmented downloads, share-menu "Download with Files" target
- Torrent and magnet downloads (libtorrent)
- Downloads live under the Dev tab and appear in Recent when finished

### Root and developer tools

- Root browser starting at `/`, root copy/move/delete, pstore quick-jump
- Permission, owner and SELinux context editor; per-partition remount
  read/write with honest refusal on EROFS/verity/shared-block partitions
- **Terminal**: native PTY shell with persistent session, history,
  completion, extra-keys row and root toggle — "Terminal here" from any
  folder
- Bundled **adb** with wireless pairing (pair once, remembered,
  auto-reconnect; pairing from the notification shade)
- APK viewer/editor/signer, DEX viewer, binary XML viewer, code and hex
  editors, JSON/XML viewer, diff, SQLite viewer
- Android image tools: boot, vendor_boot, dtbo, vbmeta, super, sparse,
  ext4/EROFS and payload.bin inspection and extraction
- **Dev Kitchen** (V1.5.43): unpack, edit and repack ROM images on the
  phone — boot, vendor_boot, dtbo, super, sparse, ext4, EROFS,
  payload.bin and logo. Projects live in `FilesKitchen/Projects/` and outputs in
  `FilesKitchen/Out/<image>/` (internal storage, not Download; old
  Download/FilesKitchen projects still listed, untouched; outputs
  never silently overwrite) with
  `parts/` or `tree/` folders plus `fs_config.txt` and
  `file_contexts.txt` (real plat/vendor SELinux contexts are saved
  from the image on unpack when present); repack uses arm64 native
  tools built/fetched in CI from upstream sources (mkfs.erofs,
  extract.erofs, mke2fs, e2fsck, e2fsdroid, dtc, magiskboot, lpmake,
  lpunpack, fastboot). ext4 repack is mke2fs + e2fsdroid applying fs_config +
  SELinux contexts; EROFS repack passes --file-contexts and
  --fs-config-file to mkfs.erofs; boot repack re-signs AVB with
  Files' own Kotlin avbtool subset and the public AOSP test key
  (only boots with vbmeta verification disabled, flags 3, or an
  unlocked bootloader); vbmeta repack patches flags to 3. Workflow
  inspired by MIO-KITCHEN by ColdWindScholar; Files' Kitchen is its
  own implementation. Long-press or ⋮ on an image file also offers
  Kitchen actions by detected type (magic bytes) — unpack, repack
  with contexts, boot repack + AVB test-key sign, vbmeta disable
  verification, payload extract, sparse ↔ raw — acting on that file
  directly. Honest limits are shown in-app (payload repack, vbmeta
  descriptor editing and flash-to-partition not wired yet).
  V1.5.47 Kitchen safety: projects keyed by full source identity
  (canonical path+size+mtime, no stale same-name reuse, re-unpack
  cleans instead of merging), boot/vendor_boot/dtbo AVB footer at
  the confirmed/captured partition size or a warned explicit
  default (never silently file size) with descriptor name from
  image type, super geometry captured at unpack and preserved at
  repack (invented geometry warned plainly), ext4/EROFS
  uid/gid/modes/symlinks saved and fs_config entries generated
  for files added after unpack with real-vs-generated contexts
  labelled in every result, unique outputs written
  temp-then-rename (no partial final file on failure/cancel),
  boot Repack+AVB sign uses edited project parts, dtbo entry
  id/rev/custom preserved, sparse conversion verifies size+CRC32,
  and the Recent selection Dev pill works
- **.sh flashing runner** (V1.5.46): tap a ROM `flash-all.sh` (or ⋮ →
  Run script) for a command preview with flashing/destructive lines
  highlighted and a fastboot/adb device check, then confirm to run
  it like Linux — bundled fastboot/adb + Kitchen tools in PATH,
  working folder = the script's folder, live terminal log, stops on
  first error, Stop button, log saved to `FilesKitchen/Out/<script>/`. ROM extraction (payload, super, ext4/EROFS, boot, ROM zips) lands in `FilesKitchen/Out/<rom-or-image>/` too.
  The target phone connects by USB OTG in
  fastboot/adb mode; Files cannot flash the phone it runs on
- Kernel module viewer/creator, XAPK/APKS/APKM install with OBB copy

### Network

- FTP server (read-only option, QR code for the address), Wi-Fi share
- SMB, SFTP and WebDAV clients for NAS and PC shares

### Viewers and editors

- Text/code editor with wrapping and large-file handling, PDF reader,
  office document readers, image tools, JSON/XML and hex viewers

### Themes and updates

- Themes: **Default | Dark | AMOLED** (true black), dynamic colour on
  Android 12+
- In-app update checker via GitHub Releases with clean release notes —
  each version lists only its own new changes

## Build from source

You need JDK 17, the Android SDK (compile/target SDK 35) and
NDK 26.3.11579264.

```bash
git clone https://github.com/HIZVOICE/Files.git
cd Files
./gradlew assembleDebug      # debug APK
./gradlew assembleRelease    # R8-shrunk release APK
```

The APK is written to `app/build/outputs/apk/`.

Local builds are signed with your debug key. Official releases are signed
with HIZVOICE's fixed key, provided to CI through the
`FILES_KEYSTORE_PATH` / `FILES_KEYSTORE_PASSWORD` environment variables —
a locally built APK therefore will not install over the official one
(uninstall first, or sign with your own key consistently).

## Honest limits

- **arm64 + Android 11+ only.** Older or 32-bit phones cannot install Files.
- The link extractor works on **public** posts/pages. Private, login-walled
  or DRM-protected content is not supported, "no watermark" depends on what
  the site exposes, and sites can change or block extraction at any time.
- Root features need a rooted device; remount read/write will still refuse
  on read-only-by-design partitions (EROFS, dm-verity, ext4 shared blocks).
- Vault files are encrypted with your PIN — if you forget the PIN, the
  Vault contents cannot be recovered.
- The SFX archive module is an arm64 ELF for Android/Linux, not a Windows
  `.exe`.
- Files is distributed through GitHub Releases, not the Play Store, so
  Android will ask you to allow installs from your browser/file manager.

## Credits

Files is HIZVOICE's own app — not a fork. It builds on open-source work
by others, credited here and in the app's About screen:

- **LibVLC** by the VideoLAN team (LGPL-2.1) — media playback engine
- **7-Zip** by Igor Pavlov (LGPL-2.1 + unRAR restriction) — archive engine
- **libtorrent** (jlibtorrent) — torrent/magnet downloads
- **junrar** — RAR extraction
- **smbj / sshj** by hierynomus (Apache-2.0) — SMB and SFTP
- **MIO-KITCHEN** by ColdWindScholar — Kitchen workflow reference
- **erofs-tools** by sekaiacg (GPL-2.0), **e2fsprogs** (GPL-2.0),
  **dtc** (GPL-2.0), **MagiskBoot** by topjohnwu (GPL-3.0),
  **lpmake/lpunpack** from AOSP partition_tools (Apache-2.0),
  **e2fsdroid** and **fastboot** from AOSP (static arm64 builds by
  lzhiyong/android-sdk-tools, Apache-2.0) — Kitchen native repack
  tools, built/fetched in CI (`scripts/build-kitchen.sh`); AVB
  signing is Files' own Kotlin avbtool subset using the public AOSP
  test key (external/avb, Apache-2.0)
- Apache Commons Compress, XZ for Java, Coil, ZXing, AndroidX/Media3
  (Apache-2.0 and similar permissive licences)

## Licence

No licence file is published yet. The source is public to read and build
for personal use; bundled components keep their own licences as credited
above.
