# NELYO — Android app

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

Native Android front-end for the Python `yt.py` script you provided.
It uses **[youtubedl-android](https://github.com/yausername/youtubedl-android)** (`0.18.1`),
which runs **yt-dlp**, **ffmpeg** and **aria2c**.
You do **not** run Python or a terminal — everything is done from the app UI.

## Small APK + first-run setup

The APK no longer bundles the ~50 MB engine. On first launch a setup page downloads
the parts once, with progress and permission/connection checks:

| Component | Size | Source |
|---|---|---|
| Python runtime (CPython) | ~14 MB | Maven Central (`youtubedl-android` AAR) |
| FFmpeg | ~34 MB | Maven Central (`youtubedl-android` AAR) |
| yt-dlp | ~3 MB | GitHub releases (latest stable) |
| aria2c (downloader libraries) | ~4 MB | Maven Central (`youtubedl-android` AAR) |

Total ~56 MB for arm64, ~50 MB for 32-bit ARM. The downloads are stored in the app's
private `no_backup` folder, so no storage permission is required on Android 10+.
On Android 9 and older the setup page offers the storage permission needed later for
saving videos to `Download/`.

Downloads use HTTP range requests, so the app normally fetches only the current ABI's
payload from the Maven AARs instead of the whole all-ABI archive (59 MB / 139 MB).
If a mirror/proxy does not support range requests, the app falls back to downloading
the full archive. After setup the app works offline; the network is only used for
actual video downloads.

Downloads are resilient to bad mobile connections:

- resumable `.part` files, so an interrupted download continues where it stopped;
- up to 5 retries with backoff per file;
- Maven Central mirror fallback (`repo1.maven.org` → `repo.maven.apache.org`);
- GitHub API fallback for yt-dlp if the `latest/download` redirect fails;
- a working yt-dlp from the previous installation is kept if GitHub is temporarily
  unreachable;
- staging + atomic swap, so a failed update never deletes the engine that is
  already working (including aria2c, which is re-extracted automatically).

## APKs

Built and ready to install (debug-signed, installable via `adb install` or side-load).
Version **1.26.12(2)** (`versionCode 2612002`) ships **one universal APK** instead of separate
lite/full builds: the aria2c downloader is now fetched during setup like the Python
runtime, FFmpeg and yt-dlp. Installing over 1.12 adds only the ~4 MB aria2c payload
instead of re-downloading the whole engine; installing 1.26.12(2) over 1.13 needs no engine
download at all. It keeps the 1.12 playlist-archive fix
(`PermissionError` on scoped storage), the warm-paper app-wide design, automatic
first-run setup, audio-mode cleanup, theme/dynamic-colour fixes, cookie profiles, and
adds a universal image gallery (TikTok slideshows, Instagram carousels, Pinterest,
Facebook albums, X multi-photo posts, Reddit galleries and direct image links).
TikTok `/photo/` links that yt-dlp reports as unsupported are read from the mobile
image page; photo posts now offer **Photos** and **Audio only** modes, and the viewer
adds cached previews, swipe navigation and a selectable filmstrip. Any site supported
by yt-dlp works, including age-gated sites once a cookie profile is active. HLS
sites such as XVideos now scan correctly even when their formats omit `vcodec`, so
the quality list appears instead of “No video formats found!”.

| File | ABI | Size |
|---|---|---|
| `apks/NELYO.apk` | arm64-v8a + armeabi-v7a | ~11 MB |
| `apks/NELYO-release.apk` | arm64-v8a + armeabi-v7a | ~8 MB |

Built APK/AAB files are generated locally and ignored by Git; publish them as
GitHub Releases for each version instead of committing binaries.

Package name: `com.nenostudio.nelyo`.

> Important: yt-dlp is written in Python. There is no pure-Java/Kotlin yt-dlp.
> The app downloads and runs the interpreter internally, so the *user* never runs
> Python manually. This is the standard way to ship yt-dlp on Android.

## Interface

Version 1.26.12(2) uses the playlist page's warm-paper design as the app-wide default:
cream `#FFFCF3` background, ink text and olive actions on every screen. Light, Dark
and Android 12+ Material You dynamic colour are supported on every page, and the
optional custom accent palette (Olive, Blue, Violet, Rose, Teal, Amber) is applied
through the same Material 3 theme roles. Two focused screens follow the supplied
references:

- **Playlist picker** — a full-screen warm-paper page with a close icon, a live
  "N selected" counter, an olive *Download* action, a two-line instruction header,
  16:9 thumbnails with channel names, and a persistent *Select all* footer. Downloading
  from the picker immediately starts the queue; closing it leaves the previous
  selection untouched. Photo posts switch the same page to a responsive thumbnail grid
  (2–5 columns depending on screen width) with a format badge, resolution, format and
  file-size line, and the same live counters and *Select all* / *Download* actions. The
  full-screen viewer works like the playlist picker: previous/next buttons and swipe
  gestures navigate, a filmstrip of every photo highlights the current slide, and its
  selection badges toggle *Select* / *Deselect* without leaving the viewer. Previews
  reuse the gallery thumbnail instantly and cache the decoded full-size slide, so
  revisiting or swiping back does not download it again. In dark mode the page switches
  to the warm dark palette.
- **Engine setup** — a large progress ring, large percentage, stage line, segmented
  dot progress, ETA/step text and a single large *Pause / Resume* pill. The palette
  follows the active theme (paper in light, warm dark in dark) instead of being
  hard-locked to one mode. Setup starts automatically on first launch; the pill pauses
  and resumes it. *Details* expands component, network and storage status. Pausing
  stops the install cooperatively and keeps partial `.part` downloads, so resuming
  continues instead of starting over.

The main shell uses the same paper palette:

- **Bottom navigation**: Home, Downloads, Logs, Settings. The app bar title follows the
  active tab.
- **Home** keeps the task flow in cards: paste/fetch, scan result with thumbnail and
  audio languages, format chips, audio quality chips, advanced options and progress.
  Choosing **Audio** hides the video-quality block so only audio targets are offered.
- **Appearance**: light paper is the default. A Settings option switches between
  Light / Dark / System. Material You wallpaper color is an optional Android 12+ toggle
  and is **off by default**, so the paper look is what everyone sees first. A separate
  accent palette applies Olive, Blue, Violet, Rose, Teal or Amber through the Material 3
  roles; accents are ignored while dynamic color is on, and every choice is persisted.
- Quality choices are **filter chips built from the scan** instead of spinners, so only
  real resolutions are shown and "Best quality" names the real maximum.
- **Downloads** is a persistent in-app history/queue with live overall + per-item
  progress, status, quality, Copy link, Pause/Resume, Cancel (active) and Remove
  (finished) actions.
- **Logs** is a dedicated dark console with selectable text, Copy and Clear.
- **Settings** groups appearance (Light/Dark/System, optional dynamic color, custom
  accent), silent download progress notifications (on/off toggle + themed Permissions
  screen), download defaults (playlist detection, metadata, thumbnail, subtitle
  embedding), extra yt-dlp arguments, cookie profiles, engine update and setup/repair.
- Vector icons throughout, 48dp minimum touch targets, and clear disabled states for
  actions that are not available yet.
- Custom adaptive launcher icon (also used as the round icon on supported launchers).

## Features (ported from `yt.py` + Seal-inspired additions)

- **First-run setup page** with the reference ring design, live percentage, stage,
  ETA, segmented progress, per-component status and permission/connection checks
  (internet, network type, free space, optional storage permission on Android 9 and
  older). Setup **starts automatically**; the pill button pauses and resumes it, and
  completed payload bytes are kept. Downloads resume after interruptions, retry
  automatically, try multiple mirrors, and install into a staging directory before
  replacing the engine. The page opens the main app automatically when finished.
- **SCAN / FETCH flow**: paste a link → tap **Fetch** → indeterminate scanning
  progress → **What we found** card with thumbnail, title, platform, duration,
  uploader, number of video formats / max resolution, and every detected audio
  language with bitrate. The scan also fills the audio-language selector.
- Video quality selector is built **from the scanned video**: it lists only the
  resolutions yt-dlp actually reported (for example a 1080p-only video never shows
  1440p/2160p), and **Best quality** shows the real maximum. Changing the link clears
  stale scan data, so quality and audio choices always belong to the current video.
- Audio quality selector is **source-aware**: after a scan it shows the real maximum
  audio bitrate, offers only MP3 targets at or below that bitrate, and **Best quality**
  resolves per selected language track so lower-bitrate tracks are not wastefully
  upsampled. The card also shows “Source audio: up to N kbps”.
- **Audio selection** with three explicit modes:
  - *Auto (best track)* — yt-dlp picks the best/default audio track.
  - *Choose language* — after **Fetch**, pick a language from the spinner, shown
    with a friendly name and code (e.g. **Bangla (bn)**, **English (en)**, **Hindi (hi)**,
    **Tamil (ta)**); that exact format ID is downloaded or muxed with the video.
  - *All audio tracks* — in Audio mode saves one MP3 per language; in Video mode
    muxes every language into one **MKV** with ffmpeg.
- Live track summary shows bitrate/extension of the selected language.
- Merge format mp4 / mkv / webm (yt-dlp uses ffmpeg for merging).
- Subtitles: none / en / bn / en+bn / all (converted to SRT), with optional
  **subtitle embedding** in the video container.
- **YouTube playlist manager** — with "Detect playlists in links" enabled, fetching a
  playlist URL reads its title, thumbnail, total video count and summed duration, and
  lists every entry with a thumbnail and channel. Tap *Select videos* to open the
  full-screen picker: untick individual videos, use *Select all*, and tap *Download*
  to start only the selection. Each selected entry is downloaded sequentially into a
  folder named after the playlist; the progress card shows the overall percentage and
  the Downloads list shows both overall and current-item progress with an "Item N/M"
  label. Audio-only and video options, all quality/format/codec choices,
  metadata/thumbnail/subtitle embedding and custom arguments apply to the whole run.
  Active jobs can be **paused** (partial files kept), **resumed** with yt-dlp's
  `--continue`, or cancelled. Completed/failed items are counted in history, and an
  image batch with failures shows **Retry failed** to re-queue only those photos.
- **Universal image downloader** — links are detected as photo, video or mixed media
  and every image in a post, slideshow, carousel, album, gallery or collection is
  listed. Supported platforms include TikTok photo slideshows, Instagram photo posts
  and carousels, Pinterest pins and boards, Facebook photos and albums, X/Twitter
  multi-photo posts, Reddit image posts and galleries, plus direct `.jpg` / `.png` /
  `.webp` / `.avif` / `.heic` URLs. Images are downloaded over HTTPS at their original
  resolution and kept in their original file format; the gallery shows thumbnail,
  filename, resolution, format, file size and selection state, and offers full-screen
  preview. Duplicate URLs are removed automatically. Photo-only posts use a responsive
  grid in the existing playlist picker and reuse the same selection state, counters,
  progress card, queue and destination folders as videos. Mixed posts keep the row
  layout and list photos next to videos. Photo posts also reuse the YouTube-style
  **Photos / Audio only** switch: *Photos* saves the selected gallery (optionally with
  the **Also save photo audio** switch), while *Audio only* saves just the slideshow's
  original sound (MP3) to the Audio folder. TikTok photo links are read from the
  mobile imagePost payload even when yt-dlp reports the URL as unsupported. Full-size
  previews download each slide in one request instead of two, reuse the cached
  thumbnail immediately and keep a small LRU cache, which removes the TikTok photo
  buffering when opening or swiping the viewer. Failed photos and audio stay in memory
  and a **Retry failed** button re-queues only those items.
- **Any yt-dlp site (including age-gated sites)** — because scanning and downloading
  both go through yt-dlp, every host with a yt-dlp extractor is accepted without a
  hard-coded allowlist. If no dedicated extractor matches, the scanner retries once
  with yt-dlp's generic extractor, which covers standard embedded players and direct
  media. Login walls and age checks (common on adult sites) are handled with the
  active cookie profile: import browser cookies in Settings → Cookie profiles, mark
  the profile active, and the same cookies are used for the scan and every download.
  Each unknown host is saved under its own folder named after the domain instead of a
  shared "Other" folder, and "Detect playlists in links" downloads an entire
  collection sequentially. DRM-protected streams are not supported by yt-dlp and are
  reported as a normal scan failure.
- **Metadata and thumbnail embedding** — optional `--embed-metadata` for audio/video
  and `--embed-thumbnail` cover art for MP3 audio.
- **Custom yt-dlp arguments** — power users can add extra flags (for example
  `--limit-rate 2M --geo-bypass`) from Settings. Tokens support quoted values.
- aria2c downloader is installed during setup and works for direct links (and as a
  faster HTTP downloader). Its shared libraries are fetched like the other engine parts.
- Cookies file picker for login-gated sites (e.g. Instagram). Picked files are
  normalised automatically: browser exports often write `.example.com` with the
  subdomain flag `FALSE`, which CPython's `http.cookiejar` rejects with
  `invalid Netscape format cookies file`. The app fixes the flag and drops junk
  lines, so yt-dlp accepts the file. The log shows how many cookies were loaded.
- **Multiple cookie profiles** in Settings: add a profile manually, import a
  `cookies.txt`, edit, delete, view cookie counts and timestamps, and tap a profile to
  make it active. Profiles live in app-private storage, survive restarts, and the
  active one is used automatically for every scan and download. The home picker imports
  the chosen file as an "Imported cookies" profile and activates it.
- "Update yt-dlp" button — downloads the newest stable yt-dlp directly from GitHub
  releases (with a proper `User-Agent`, redirect handling and clear error messages).
  The upstream library updater could fail with `failed to update youtube-dl` because
  it calls GitHub's rate-limited API without a User-Agent; the app no longer uses it.
- Progress area shows **only the download percentage**; detailed events, warnings and
  errors stream into the dedicated **Logs** tab. Log writes are buffered, progress
  updates are throttled, and all chip/spinner/switch state is snapshotted on the UI
  thread before background work, so downloads stay responsive.
- **Silent download progress notifications** — live progress bar, item counts, pause,
  completion and failure states appear in the Android notification bar with sound and
  vibration disabled (`IMPORTANCE_LOW` silent channel). Toggle them on or off any time
  in **Settings → Notifications**, or open the themed **Permissions** screen (matching
  light, dark, custom accent and Material You palettes) to grant notification and
  legacy storage permissions. Tapping a notification opens the **Downloads** tab.
- **Download history survives restarts**; jobs interrupted by the app being killed are
  marked Failed rather than left stuck at "Downloading".
- Accepts a link pasted into the box or shared from another app.


Files are saved to `Download/NELYO/<Platform>/<Video|Audio|Photo>/`
(with an automatic fallback to app-specific storage if public Downloads is not writable).

## Building from source

Requirements: JDK 17, Android SDK platform 35 + build-tools 35.0.0.

```sh
cd nelyo-android
# set local.properties -> sdk.dir=/path/to/android-sdk
JAVA_HOME=/path/to/jdk-17 ./gradlew assembleDebug   # one universal ARM APK
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

R8/minification is intentionally disabled in this build. The bundled libraries use
reflection and dynamic class loading, and the APK is already small because the heavy
runtime is downloaded on first launch.

### Building on an ARM64 Linux host

Google's `aapt2` is x86-64 only. Use ARM64 build-tools (e.g.
[Commit451/android-arm-build-tools](https://github.com/Commit451/android-arm-build-tools))
and add to `~/.gradle/gradle.properties` (not the project file):

```
android.aapt2FromMavenOverride=/path/to/android-sdk/build-tools/35.0.0/aapt2
```

## License

NELYO is free software: you can redistribute it and/or modify it under the terms
of the GNU General Public License as published by the Free Software Foundation,
either version 3 of the License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY
WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
PARTICULAR PURPOSE. See the [LICENSE](LICENSE) file for the full terms.

Third-party dependencies keep their own licenses; refer to their upstream
repositories for details.

## Notes / limitations

- **First launch needs internet** (about 56 MB on arm64, 50 MB on 32-bit ARM) and about
  320 MB free during installation. If it is interrupted, tap Retry: completed bytes are
  resumed, not re-downloaded. You can also pause setup from the pill button and resume
  later; partial `.part` payloads are kept. The previously installed engine is left
  intact until the new one is fully downloaded and verified. After setup no internet is
  needed until you actually download a video.
- If you install this build over an older APK that already has the engine extracted,
  setup is skipped (it checks for the real files, not just a flag). Upgrading from
  a build without aria2c downloads just that small payload on the next launch.
- Clearing app data removes the engine; the setup page runs again.
- YouTube and some other sites frequently change their anti-bot measures. If a download
  fails, tap **Update yt-dlp** and/or supply a `cookies.txt` from a logged-in browser.
- **Universal image posts** are downloaded from the original image URLs found in
  yt-dlp metadata or the platform page/JSON, so they do not use yt-dlp's video
  pipeline. The original bytes are saved without re-encoding, preserving resolution,
  quality and metadata. Login-gated posts (Instagram, Facebook, private Reddit
  communities, X protected accounts) use the active cookie profile. If an image link
  expires, scan the post again before downloading. Platform HTML/JSON parsers are
  best-effort and may return fewer images when a site serves a login wall without
  cookies.
- Downloading happens while the app is open. If Android kills the app or you swipe it
  away, active jobs are marked Failed on the next launch and their partial files are
  kept. Use **Pause** then **Resume** to continue from the partial file instead.
- YouTube playlist scans use yt-dlp's flat playlist mode for speed, so video formats and
  audio languages are read from the first entry and applied to every selected video.
- Aggressive multi-track muxing uses MKV because MP4 does not reliably hold many audio streams.
- This is a debug build signed with the standard Android debug key; generate your own
  release keystore before publishing.
