# Jellyfin TV+ Benchmark Report

**Build tested:** `Jellyfin TV+ v2.2` (`versionCode 6`, package `dev.wkoller.jellyfintv`, debug APK `app-debug.apk`)  
**Server:** `http://192.168.68.40:8096` (Marquee v5 applied live `2026-12-21 01:02 +10:00`)  
**Measured:** `2026-12-21 00:47–00:53 +10:00` via ADB over LAN

---

## Target Devices

| Property | Kitchen TV | Ann Bedroom TV |
|---|---|---|
| **ADB Target** | `192.168.68.73:5555` | `192.168.68.52:41563` |
| **Model / Board** | TCL Smart TV (`C06_2K_GB` / `C06`) | Chromecast with Google TV (`sabrina`) |
| **Android / SDK** | Android 11 (API 30) | Android 14 (API 34) |
| **CPU ABI** | `armeabi-v7a` | `armeabi-v7a` |
| **Physical Display** | `1280×720` (213 dpi) | `3840×2160` (4K; UI override `1920×1080`, 320 dpi) |
| **Detected UI Profile** | `1080p UI` (`Limit video to 1080p: On`) | `4K UI` (`Limit video to 1080p: Off`) |
| **Total / Avail RAM** | `917.6 MB` total (`329.5 MB` avail) | `1,936.5 MB` total (`842.3 MB` avail) |
| **Install Result** | `Success` (`versionCode=6`, `versionName=2.2`) | `Success` (`versionCode=6`, `versionName=2.2`) |

---

## Launch Performance (`am start -W`)

Three consecutive launches (`am force-stop` followed by `am start -W -n dev.wkoller.jellyfintv/.MainActivity`):

| Run | Kitchen TV (`TotalTime` / `WaitTime`) | Ann Bedroom TV (`TotalTime` / `WaitTime`) |
|---|---|---|
| **Run 1 (Cold)** | `2,819 ms` / `2,845 ms` | `3,099 ms` / `3,114 ms` |
| **Run 2** | `1,671 ms` / `1,683 ms` (Cold) | `1,621 ms` / `1,637 ms` (Warm) |
| **Run 3** | `1,633 ms` / `1,643 ms` (Cold) | `1,443 ms` / `1,480 ms` (Warm) |
| **Median** | **`1,671 ms`** | **`1,621 ms`** |

---

## Memory Footprint (`dumpsys meminfo dev.wkoller.jellyfintv`)

| Metric | Kitchen TV (Post-Launch*) | Kitchen TV (Post-Nav Active) | Ann Bedroom TV (Idle Home) | Ann Bedroom TV (Post-Nav Active) |
|---|---|---|---|---|
| **Total PSS** | `72.0 MB` (`73,735 kB`) | **`168.6 MB`** (`172,630 kB`) | `305.1 MB` (`312,436 kB`) | **`335.5 MB`** (`343,558 kB`) |
| **Total RSS** | `149.2 MB` (`152,800 kB`) | `204.1 MB` (`208,976 kB`) | `397.7 MB` (`407,224 kB`) | `410.6 MB` (`420,496 kB`) |
| **Java Heap** | `7.0 MB` | `4.0 MB` | `5.3 MB` | `7.2 MB` |
| **Native Heap** | `5.2 MB` | `5.6 MB` | `9.6 MB` | `11.5 MB` |
| **Graphics / GL** | `0.2 MB` | `64.6 MB` | `178.6 MB` | `196.8 MB` |
| **Code** | `32.4 MB` | `30.2 MB` | `33.4 MB` | `28.0 MB` |
| **Swap PSS** | `0.2 MB` | `31.5 MB` | `5.2 MB` | `21.6 MB` |
| **WebView Instances** | `1` | `1` | `1` | `1` |

*\*Kitchen TV was initially in its idle screensaver during the post-launch sample and rendered its full WebView GPU textures once woken by D-pad navigation.*

**Takeaways:**
- Native Java + Native Heap for **Jellyfin TV+ v2.2** stays tiny (`~9.6 MB` combined on Kitchen TV, `~18.7 MB` on Ann Bedroom TV) — lazy construction of `NativePlayerController` and `setupPanel` keeps cold overhead minimal.
- Graphics/GL memory scales appropriately with display resolution (`64.6 MB` at 720p/1080p tier on Kitchen TV vs. `196.8 MB` at 4K/1080p UI override on Chromecast).

---

## UI Frame Pacing (`dumpsys gfxinfo` Under 11-Key D-Pad + Menu Stress Script)

Stress sequence: `Down → Right ×3 → Down → Right → Left ×2 → Up ×2 → Menu → Back` (350 ms cadence):

| Metric | Kitchen TV | Ann Bedroom TV |
|---|---|---|
| **Total Frames Rendered** | `292` | `156` |
| **Janky Frames** | `132` (`45.21%`) | `29` (`18.59%`) |
| **50th Percentile Frame Time** | **`14 ms`** | **`26 ms`** |
| **90th Percentile Frame Time** | `93 ms` | `48 ms` |
| **95th Percentile Frame Time** | `200 ms` | `85 ms` |
| **99th Percentile Frame Time** | `500 ms` | `117 ms` |
| **Missed Vsync** | `10` | `3` |
| **Slow UI Thread** | `22` | `12` |
| **Slow Bitmap Uploads** | **`0`** | **`0`** |
| **Slow Issue Draw Commands** | `46` | `27` |

**Takeaways:**
- **0 slow bitmap uploads** on both TVs.
- Kitchen TV's higher 95th/99th tail (`200–500 ms`) occurs on its 918 MB low-RAM TCL SoC when waking from screensaver and loading initial Jellyfin Home WebView tiles; steady-state median frame time is **`14 ms`** (< 16.6 ms 60 fps budget).
- Ann Bedroom TV achieved **`18.59%`** jank across the full D-pad + Menu open/close cycle, with `90th` percentile at `48 ms` and `99th` at `117 ms`.

---

## Stability & Visual Verification

- **Logcat Crash / ANR Check (`FATAL EXCEPTION`, `ANR in`, `JellyfinTvPlayer`):** **0 crashes, 0 ANRs, 0 errors** on both TVs.
- **Redesigned Setup / Menu Panel (`KEYCODE_MENU`):** Verified visually via live `screencap` on both TVs — `Jellyfin TV+ v2.2` header, pill toggles, server input focus outline, and bottom display profile badge (`Display: 1280×720 (1080p UI)` on Kitchen TV; `Display: 3840×2160 (4K UI)` on Ann Bedroom TV) all fit cleanly with zero clipping.
- **Marquee v5 Ambient Backdrops:** Applied live to `http://192.168.68.40:8096/` and verified via live `screencap` on Ann Bedroom TV (`TotalTime: 2,006 ms` cold launch after applying v5; dynamic full-screen dimmed backdrop of focused episode/show renders behind Home rows cleanly with sharp text readability).
- **Not tested automatically (quiet-hours safeguard at 01:05 local time):** Active audio/video ExoPlayer playback (scrubber, Skip Intro, Up Next, track side-panel).
