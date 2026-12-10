# Files — com.hizvoice.filemanger

A working starter scaffold for **Files**, an open-source Android file manager
built from scratch by hizvoice. Own build — not a fork, not based on someone
else's app. Copy *features / ideas* only, reimplement them your way.

- **App name:** Files
- **Package:** `com.hizvoice.filemanger` (spelled exactly as given)
- **Language:** Kotlin
- **UI:** Jetpack Compose only — **NO XML layout files**. The only XML file
  in the project is `app/src/main/AndroidManifest.xml`, which Android requires.
- **Min SDK:** 30 (Android 11+), **Target SDK:** 35, **Compile SDK:** 35
- **UI style:** Material 3 Expressive (dynamic colour on Android 12+)

## What works in this starter (V0.1)

- **Browse tab** — file list from internal storage, with All Files Access
  permission flow (asked in Browse, in context), categories
  (Images, Videos, Audio, Documents, Downloads, APKs, Archives),
  Recent files, search, sort (Name / Newest / Largest), multi-select
  (long-press), folder navigation, sizes and dates
- **Built-in text reader** — tap a `.txt` / `.md` file to open it in-app
- **Clean tab** — real storage usage bar (StatFs) plus placeholder cards
  for junk, duplicates, Recycle Bin (30 days), and auto-grouping
- **Share tab** — universal sharing placeholders: Quick Share, system share
  sheet, FTP / web-share to PC. No Mi Drop / Xiaomi Share, no FileDash.

## What is NOT implemented yet (TODO stubs in code)

Marked `TODO V1` / `TODO V2` in code comments:

- **V1 — VLC player** (`media/VlcPlayerStub.kt`): libVLC / Media3,
  resume + background play, media notification, Dynamic Island where supported
- **V1 — payload.bin reader** (`rom/PayloadBinStub.kt`): AOSP ROM
  `payload.bin` partition list + extract; hex view for other `.bin` files.
  Delta payloads need source partitions.
- **V1 — APK / XAPK install** via the normal system installer, asking for
  Install Unknown Apps permission first
- **V1 — PDF reader** (androidx.pdf), background copying with a foreground
  service + progress notification, real junk / duplicate scan, real
  30-day Recycle Bin, Quick Share / FTP wiring
- **V2 — Office readers** (`office/OfficeReaderStub.kt`): Word, PowerPoint,
  spreadsheets — simplified view, not pixel-perfect
- **V2 — Root** (`root/RootStub.kt`): off by default, toggle in Settings,
  for copying `pstore` files and debugging. Prefer Shizuku before `su`.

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
      ui/FilesApp.kt                    # Clean / Browse / Share tabs
      ui/browse/BrowseScreen.kt
      ui/clean/CleanScreen.kt
      ui/share/ShareScreen.kt
      ui/reader/TextReaderScreen.kt
      data/FileRepository.kt            # clean-room file backend
      data/Permissions.kt               # All Files Access flow
      media/VlcPlayerStub.kt            # TODO V1
      rom/PayloadBinStub.kt             # TODO V1
      root/RootStub.kt                  # TODO V2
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
  viewers, Safe Folder, FTP/web-share + Quick Share, favourites,
  Material 3 Expressive, payload.bin reader, APK/XAPK install, VLC player
- **V2:** Dual-pane, duplicates + Disk Map, batch rename, cloud/NAS,
  app manager, Shizuku, semantic search, scanner, gestures
