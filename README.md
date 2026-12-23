# NELYO

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-55641C.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-55641C.svg)](#building-from-source)
[![Java](https://img.shields.io/badge/Java-17-55641C.svg)](#building-from-source)

A fast, native Android media downloader powered by **yt-dlp**, **FFmpeg**, and **aria2c** via [youtubedl-android](https://github.com/yausername/youtubedl-android). Download videos, audio tracks, playlists, and full-resolution photo carousels from YouTube, TikTok, Instagram, Facebook, X/Twitter, Reddit, Pinterest, and any yt-dlp supported site—directly from a clean Material 3 interface.

---

## Key Features

- **Multi-Platform Video, Audio & Photo Downloads** — Supports YouTube, TikTok (including `/photo/` slideshows + original sound), Instagram (videos, posts, carousels), Facebook, X/Twitter, Reddit, Pinterest, and any yt-dlp extractor (with generic extractor fallback).
- **Fast Long-Video Merging** — Stages downloads and FFmpeg muxing in native internal storage (`ext4`/`f2fs`) to bypass Android FUSE overhead, prefers native container-matched streams (`mp4`/`m4a`, `webm`), and moves the finished file to `Download/NELYO/<Platform>/<Type>/` once.
- **Multi-Platform Download Queue** — Scan new links and queue multiple videos from different platforms while another download is running, or paste multiple URLs at once.
- **Persistent Pause & Resume Across Restarts** — Partial files (`.part` / `.aria2`) are stored in persistent app storage with 1-second `aria2c` control-file flushing and saved job snapshots, so closing or restarting the app lets you resume from the exact byte offset.
- **Source-Aware Quality & Multi-Language Audio** — Quality chips show only resolutions reported by the source. Choose **Auto**, **Choose language** (e.g. Bangla, English, Hindi), or **All audio tracks** (muxed into MKV for video, or separate MP3s for audio).
- **Subtitles, Metadata & Custom Arguments** — Download/embed SRT subtitles, embed metadata and cover art, and pass custom `yt-dlp` flags in Settings.
- **Cookie Profiles** — Import, edit, and switch multiple Netscape `cookies.txt` profiles for login-gated or age-restricted sites, with automatic format normalization.
- **Small APK + First-Run Setup** — Heavy runtimes are downloaded once on first launch instead of bloating the APK, with resumable setup, mirror fallback, and a built-in **Update yt-dlp** button.
- **Silent Notifications & Custom Save Path** — Low-priority silent progress notifications (`IMPORTANCE_LOW`) and a configurable download directory.

---

## First-Run Runtime Setup

On first launch, NELYO downloads its internal engine once into private `no_backup` storage (~56 MB on `arm64-v8a`, ~50 MB on `armeabi-v7a`):

| Component | Approx. Size | Source |
|---|---:|---|
| CPython runtime | ~14 MB | Maven Central (`youtubedl-android`) |
| FFmpeg | ~34 MB | Maven Central (`youtubedl-android`) |
| yt-dlp | ~3 MB | GitHub Releases (latest stable) |
| aria2c libraries | ~4 MB | Maven Central (`youtubedl-android`) |

> **Package ID:** `com.nenostudio.nelyo` · **Default Output:** `Download/NELYO/<Platform>/<Video|Audio|Photo>/`

---

## Project Structure

```text
app/src/main/java/com/nenostudio/nelyo/
├── App.java                     # Theme, dynamic color, accent & global preferences
├── activities/                  # MainActivity, PlaylistActivity, SetupActivity,
│                                # CookieActivity, PermissionActivity, LicensesActivity
├── downloads/                   # DownloadQueueManager, YtdlpRequestBuilder,
│                                # PhotoDownloader, YtdlpUpdater, DownloadStore
├── extractors/                  # LinkScanner, ImageExtractor, ScanErrorFormatter
├── models/                      # DownloadJob, DownloadRecord, DownloadProgressTracker,
│                                # QualityOptions, AudioTrack, PlaylistEntry, ScanResult
├── cookies/                     # CookieStore, CookieNormalizer
├── notifications/               # DownloadNotifier (silent progress channel)
├── playlists/                   # PlaylistSession
├── updates/                     # GitHub release update checker, downloader & installer
├── utils/                       # MediaUrlUtils, LibraryLoader, SafeLaunch
└── views/                       # RingProgressView, SetupDotsView
```

---

## Building from Source

### Requirements
- **JDK 17**
- **Android SDK** Platform 35 (`compileSdk 35`, `minSdk 24`) & Build-Tools `35.0.0`

### Commands
```bash
git clone https://github.com/nenostudio-dev/NELYO.git
cd NELYO

# Point Gradle to your Android SDK (or set ANDROID_HOME)
echo "sdk.dir=/path/to/android-sdk" > local.properties

# Build debug APKs (arm64-v8a, armeabi-v7a, universal)
./gradlew :app:assembleDebug

# Build release APKs
./gradlew :app:assembleRelease
```

> **Building on ARM64 Linux / AndroidIDE:** Google's default `aapt2` is x86-64 only. Override it in `~/.gradle/gradle.properties` (never in the repo's `gradle.properties`):
> ```properties
> android.aapt2FromMavenOverride=/path/to/android-sdk/build-tools/35.0.0/aapt2
> ```

---

## Contributing

Contributions, bug fixes, and pull requests are welcome. To keep the codebase clean and visually consistent, please follow these rules before opening a PR.

### 1. Design & Theme Rules (Mandatory)

NELYO uses a **Warm Paper & Olive** Material 3 design language by default, with a matching **Warm Dark** mode, **6 custom accent palettes**, and opt-in **Material You** (Android 12+).

#### Core Palette Reference

| Role | Light (Warm Paper) | Dark (Warm Dark) | Theme Attribute |
|---|---|---|---|
| **Primary** | `#55641C` (Olive) | `#C9D19B` (Soft Olive) | `?attr/colorPrimary` |
| **On Primary** | `#FFFCF3` | `#2B2F15` | `?attr/colorOnPrimary` |
| **Primary Container** | `#E8EAD2` | `#424A23` | `?attr/colorPrimaryContainer` |
| **Secondary** | `#5A6133` | `#C3C59A` | `?attr/colorSecondary` |
| **Background / Surface** | `#FFFCF3` | `#12130F` | `?attr/colorSurface` |
| **Card Surface** | `#FFFFFF` | `#1A1B16` | `@color/card_bg` |
| **Panel / Surface Variant** | `#EFE9DA` / `#F4EFE1` | `#26271F` / `#202119` | `?attr/colorSurfaceVariant` |
| **Primary Text** | `#24221C` (Ink) | `#E8E6DC` | `?attr/colorOnSurface` |
| **Muted Text** | `#615C50` | `#BDB9AA` | `?attr/colorOnSurfaceVariant` |
| **Outline / Divider** | `#B8B19D` / `#EAE3D2` | `#8E8B7D` / `#2C2D25` | `?attr/colorOutline` |
| **Error** | `#A33A32` | `#FFB4AB` | `?attr/colorError` |
| **Success** | `#4C6A28` | `#B7D48A` | `@color/success` |
| **Warning** | `#7B5B13` | `#E8C879` | `@color/warning` |

#### Supported Custom Accents
Surfaces always stay **Warm Paper** (light) or **Warm Dark** (dark); only accent roles change:
- **Olive (default):** `#55641C` / `#C9D19B`
- **Blue:** `#2E5AAC` / `#B0C6FF`
- **Violet:** `#6750A4` / `#D0BCFF`
- **Rose:** `#9C4055` / `#FFB1C1`
- **Teal:** `#00696E` / `#80D4DA`
- **Amber:** `#7A5900` / `#EBC248`

#### UI Guidelines
- **Never hardcode hex colors in layouts or Java code.** Always use Material 3 theme attributes (`?attr/colorPrimary`, `?attr/colorSurface`, `?attr/colorOnSurface`, etc.) or color resources defined in both `res/values/colors.xml` and `res/values-night/colors.xml`.
- **Every `Activity` must initialize theming properly:** call `App.applyTheme(this)` *before* `super.onCreate(savedInstanceState)` and `App.applyDynamicColor(this)` immediately after.
- **Test all visual modes** for any UI change: Light (Warm Paper), Dark (Warm Dark), at least one custom accent, and Material You (if on Android 12+).
- Use **vector drawables** (`VectorDrawable`) and maintain at least **48dp** touch targets for interactive controls.

### 2. Code & Architecture Rules

- **Keep `MainActivity` lean:** Do not add heavy parsing, networking, or business logic directly to `MainActivity`. Place new code in the matching package (`downloads/`, `extractors/`, `models/`, `utils/`, `cookies/`, `updates/`).
- **Thread safety:** Snapshot UI state on the main thread before starting background work, and never touch Android `View`s from worker threads.
- **License header:** Include the SPDX header at the top of every new source file:
  ```java
  // SPDX-License-Identifier: GPL-3.0-or-later
  // Copyright (C) 2026 nenostudio-dev
  ```
- **No binaries or secrets:** Never commit `.apk`/`.aab` builds, keystores, personal tokens, or `local.properties`.
- **Keep R8 disabled** unless reflection/dynamic loading rules for `youtubedl-android` are verified end-to-end.

### 3. Pull Request Workflow

1. **Fork** the repository and create a descriptive branch (`git checkout -b fix/merge-progress` or `feat/new-extractor`).
2. Keep commits **focused and atomic** with clear commit messages.
3. Verify the project compiles cleanly before pushing:
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. Open a **Pull Request** against `main` with a brief summary of what changed, why, and **before/after screenshots** (Light + Dark mode) for any UI updates.

---

## License

NELYO is free software licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**. See [LICENSE](LICENSE) for full terms.

Third-party components (**yt-dlp**, **FFmpeg**, **aria2c**, **CPython**, **youtubedl-android**, **AndroidX**, **Material Components**) remain under their respective licenses.
