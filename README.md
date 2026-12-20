<div align="center">

<img src="docs/media/banner.png" alt="Jellyfin TV+ Banner" width="520" />

# Vitrine & Jellyfin TV+

**An Apple TV+ Minimal (*Cinema Glass*) theme for Jellyfin paired with a lightweight native Media3 ExoPlayer Android TV / Google TV companion app.**

[![Vitrine Theme](https://img.shields.io/badge/Theme-Vitrine%20(Cinema%20Glass)-white?style=flat-square&logo=jellyfin&logoColor=AA5CC3)](#part-1--install-vitrine-on-your-jellyfin-server)
[![Jellyfin TV+](https://img.shields.io/badge/Android%20TV%20%2F%20Google%20TV-Jellyfin%20TV%2B%20v2.4-00A4DC?style=flat-square&logo=android&logoColor=white)](#part-3--install-jellyfin-tv-android-tv--google-tv-only)
[![LG webOS](https://img.shields.io/badge/LG%20webOS-Native%20App%20Supported-A50034?style=flat-square)](#which-devices-need-jellyfin-tv)

<br />

<img src="docs/media/vitrine-promo.gif" alt="Vitrine & Jellyfin TV+ Promo Showcase" width="840" />

</div>

---

## Overview

This repository has two components that work together to give Jellyfin a cohesive, fast, Apple TV+-inspired **Cinema Glass** experience across every screen:

1. **[`vitrine/`](vitrine/)** — **Vitrine** (formerly *Marquee*), a server-side custom CSS + JavaScript theme installed directly on your Jellyfin server:
   - **Apple TV+ Minimal (Cinema Glass) design language** across Desktop, Mobile, LG webOS, and TV layouts (obsidian `#0c0d10` canvas, pure-white primary pills & progress bars, frosted translucent glass secondary controls, subtle sky-blue `#73d1ff` active indicators).
   - **Full-screen Ambient Backdrops on TV** that dynamically crossfade behind Home, Libraries, and Details as you navigate with a remote.
   - **Featured Hero Banner** with auto-playing local trailers, logo art, ratings, and metadata.
   - **Focus / Hover Preview Cards** beside tiles without obscuring surrounding rows.
   - **Option A Cinema Glass Web Video Player** with circular frosted-glass transport controls, pure-white capsule scrubber, and a live **`Ends at HH:MM`** finish-time pill.
   - **TV Remote Ergonomics & Performance** — fixes D-pad row/grid/A–Z navigation, 1080p vs. 4K display scaling, and automatically pauses trailers/backdrops during video playback.

2. **[`JellyfinTV/`](JellyfinTV/)** — **Jellyfin TV+**, a minimal Android TV / Google TV companion app (`dev.wkoller.jellyfintv`) that wraps `jellyfin-web` in TV layout and hands full-screen playback off to a native **Media3 ExoPlayer**:
   - **Direct Play** for MKV/MP4/H.264/HEVC/VP9/AV1/AC3/EAC3/AAC/Opus + embedded/external SRT/ASS/PGSSUB subtitles (with automatic HLS fallback for unsupported codecs like TrueHD).
   - **0% WebView CPU during playback** — pauses and hides the WebView while rendering directly to a hardware `SurfaceView`.
   - **Cinema Glass Native ExoPlayer OSD** — crisp custom vector icons, pure-white focusable capsule scrubber with **Jellyfin Trickplay scrubbing preview thumbnails**, coalesced & accelerating seeks (`10s → 30s → 60s → 120s`), chapter dividers, **`Ends at HH:MM`** clock, custom dark glass side-panel (Audio, Subtitles, Chapters, Speed, Aspect Ratio, persisted Subtitle Size, Media Info HUD), **Skip Intro / Credits** (via Jellyfin Media Segments), **Up Next** card, and graceful in-player error retry.
   - **Automatic 1080p vs. 4K Detection** — limits 4K transcoding to 1080p automatically on 1080p/720p TVs while leaving 4K TVs unrestricted (overridable per TV via the remote **Menu** button).

---

## Which Devices Need Jellyfin TV+?

> [!IMPORTANT]
> **LG TV (webOS) users do NOT need the Jellyfin TV+ app!**  
> The official Jellyfin app on **LG webOS** loads your server's web client directly, so it automatically picks up the **Vitrine** theme, ambient backdrops, Hero banner, remote navigation fixes, and Cinema Glass Web Player as soon as you install Vitrine on your server.

| Platform | What to Install | Why |
|---|---|---|
| **LG Smart TV (webOS)** | **Vitrine** on server only | Official LG Jellyfin app renders `jellyfin-web` directly and inherits Vitrine automatically. |
| **Desktop & Mobile Web** | **Vitrine** on server only | Browser loads Vitrine Cinema Glass theme + Option A Web Player automatically. |
| **Android TV / Google TV** *(TCL, Sony, Chromecast, Shield, etc.)* | **Vitrine** on server **+ Jellyfin TV+ APK** | Official Android TV app doesn't load custom web CSS/JS; Jellyfin TV+ loads Vitrine in TV layout with native Media3 ExoPlayer Direct Play. |

---

## Screenshots

### TV Experience (Vitrine + Jellyfin TV+)

| Home Hero, Square Navbar & Cinema Glass | Ambient Backdrops & Focus Previews |
|---|---|
| ![TV Home with Vitrine Cinema Glass](docs/media/tv-home.png) | ![TV Ambient Backdrops and Focus Preview](docs/media/tv-browse.png) |

| Native Media3 ExoPlayer OSD (Cinema Glass) | Live Trickplay Scrubbing Thumbnails |
|---|---|
| ![Live Option A Cinema Glass ExoPlayer OSD](docs/media/tv-exoplayer-osd.png) | ![Live ExoPlayer Trickplay Scrubbing Preview](docs/media/tv-exoplayer-scrub.png) |

| Details View (Full-Bleed Backdrop + Theme Songs) | Jellyfin TV+ Setup Menu (Remote `Menu` Key) |
|---|---|
| ![TV Details Page](docs/media/tv-details.png) | ![Jellyfin TV+ Setup Menu](docs/media/tv-menu.png) |

### Web Experience

![Jellyfin Web Home with Vitrine](docs/media/web-home.png)

---

## Prerequisites

To replicate the full experience—including auto-playing theme songs and local Hero/Details trailers without YouTube iframe overhead—set up the following alongside your **Jellyfin Server** (tested on Jellyfin `10.11` / `12.4+`):

1. **[JavaScript Injector](https://github.com/n00bcodr/Jellyfin-JavaScript-Injector)** *(Jellyfin Server Plugin)*
   - Required to inject `vitrine/vitrine.js` into `jellyfin-web`.
   - Add the plugin repository in **Dashboard → Plugins → Catalog → Settings**, install **JavaScript Injector**, and restart Jellyfin.
2. **[Themerr](https://github.com/LizardByte/Themerr-jellyfin)** *(Themerr-Jellyfin / Themerr Connector)*
   - Automatically fetches theme songs for your movies and TV series so details pages play background music seamlessly.
   - Vitrine automatically enables Jellyfin's per-user **Theme Songs** setting (`enableThemeSongs`) by default and handles autoplay cleanly inside WebView/TV environments.
3. **[Trailarr](https://github.com/nandyalu/trailarr)** *(Companion Docker Service)*
   - Downloads local trailers directly into your movie/show folders (`trailers/` / `*-trailer.*`) so Jellyfin indexes them as local trailers (`LocalTrailerCount > 0`).
   - **Why Trailarr matters for TVs**: Vitrine disables heavy YouTube iframes on TV layouts (`tvYoutubeTrailers: false`) and plays **local Jellyfin trailers** natively (1 at a time, automatically destroyed when scrolled off-screen or when playback begins) for instant, stutter-free Hero and Details previews.
4. **Metadata Artwork & Trickplay**: Ensure **Backdrops**, **Logos** (`ClearLogo`), and **Trickplay** image extraction are enabled in your Jellyfin library settings so Hero banners, Details pages, Ambient Backdrops, and ExoPlayer scrubbing preview thumbnails all work automatically.

---

## Replication Guide

### Part 1 — Install Vitrine on Your Jellyfin Server

Installing Vitrine takes under 2 minutes and immediately enables the theme on **Desktop Web**, **Mobile Web**, **LG webOS TVs**, and **Jellyfin TV+**:

1. **Inject the Vitrine Script**:
   - Open your Jellyfin Dashboard: `http://YOUR_JELLYFIN_IP:8096/web/#/dashboard`
   - Go to **Dashboard → Plugins → JavaScript Injector**.
   - Click **Add Script**, name it **`Vitrine`**, enable it, and paste the full contents of [`vitrine/vitrine.js`](vitrine/vitrine.js).
   - Click **Save**.
2. **Apply the Vitrine Cinema Glass CSS**:
   - Go to **Dashboard → Branding → Custom CSS** *(or **Dashboard → General → Custom CSS** on Jellyfin 10.10/10.11)*.
   - Paste the full contents of [`vitrine/vitrine.css`](vitrine/vitrine.css) *(contains both the base Cinema Glass theme + TV layout rules)*.
   - Click **Save**.
3. **Refresh your clients**:
   - **Desktop / Mobile**: Hard-refresh the browser (`Ctrl+Shift+R` / `Cmd+Shift+R`).
   - **LG webOS TV**: Close and reopen the Jellyfin app—**you're done!**
   - **Android TV / Google TV**: Proceed to Part 3 below.

#### Optional Configuration (`CFG` in `vitrine/vitrine.js`)
At the top of [`vitrine/vitrine.js`](vitrine/vitrine.js), you can tune behavior easily:

```js
var CFG = {
  heroCount: 6,              // Number of featured Hero slides
  heroTrailerDelay: 2500,    // Desktop delay (ms) before Hero trailer starts
  tvHeroTrailerDelay: 3500,  // TV delay (ms) before local Hero trailer starts
  tvPreviewDelay: 1500,      // TV focus dwell (ms) before side preview card opens
  tvYoutubeTrailers: false,  // Keep false on TV (use Trailarr local trailers)
  tvPreviewTrailers: false,  // Keep false on TV for low-RAM stability
  tvBackdrops: true,         // Enable dynamic ambient backdrops on TV
  tvBackdropsDefault: true,  // Auto-enable Jellyfin's Backdrops setting on TV
  tvBackdropDelay: 220,      // Debounce (ms) for D-pad backdrop crossfades
  themeSongsDefault: true    // Auto-enable Themerr theme songs
};
```

*(Users can also toggle Backdrops or Theme Songs off per device anytime inside Jellyfin **Settings → Display**—Vitrine respects manual toggles.)*

---

### Part 2 — Connect Themerr & Trailarr

- **Themerr**: Install **Themerr-Jellyfin** (or **Themerr Connector** on Jellyfin 12.4+) in Jellyfin Plugins, run a library scan/scheduled task to populate theme songs, and ensure *Theme Songs* is enabled. Vitrine automatically detects and fades theme audio in/out on details pages and stops it instantly when playback starts.
- **Trailarr**: Point Trailarr at your Radarr/Sonarr/Jellyfin media folders so local trailers are saved alongside your titles, then run a Jellyfin library scan. Once Jellyfin sees local trailers, Vitrine automatically plays them in the Hero banner and Details backdrop on both Desktop and TV.

---

### Part 3 — Install Jellyfin TV+ (Android TV & Google TV Only)

Skip this section if you only use **LG webOS**, **Desktop Web**, or **Mobile Web**.

#### 1. Requirements on Your Computer
- **JDK 17+** (e.g. OpenJDK 17/21 or Android Studio JBR)
- **Android SDK** (platform API 35+ and `platform-tools` / `adb`)

#### 2. Enable ADB Debugging on Your TV
- On Android TV / Google TV: **Settings → System → About → Android TV OS build** (click 7 times to enable Developer Options).
- Open **Settings → System → Developer options → USB debugging** (or **Wireless debugging** on Android 11+/Google TV).
- Note your TV's IP address (and wireless debugging port if applicable).

#### 3. Configure & Build
- *(Optional)* Change `DEFAULT_SERVER` in [`JellyfinTV/app/src/main/java/dev/wkoller/jellyfintv/MainActivity.java`](JellyfinTV/app/src/main/java/dev/wkoller/jellyfintv/MainActivity.java) to your Jellyfin server URL, **or** just build as-is and enter your server URL directly on the TV using the remote **Menu** button on first launch.
- Build and install in one command:
  ```bash
  TV=192.168.1.50 bash JellyfinTV/build-and-install.sh
  ```
- Or build the debug APK manually and push via `adb`:
  ```bash
  cd JellyfinTV
  ./gradlew assembleDebug -PtvCompileSdk=35
  adb connect 192.168.1.50:5555
  adb -s 192.168.1.50:5555 install -r app/build/outputs/apk/debug/app-debug.apk
  ```
- Accept the **"Allow USB debugging?"** prompt on the TV screen on first connection.
- Launch **Jellyfin TV+** from your TV's Apps row!

---

## Remote Control & ExoPlayer Controls

| Context | Remote Button | Action |
|---|---|---|
| **Anywhere in App** | `Menu` | Open **Jellyfin TV+** setup panel (Server URL, Reload App, Native/WebView Player toggle, 1080p Limit, Display Mode) |
| **Browsing** | `Back` | Close dialog/popup → Navigate back → Jump to top of Home → Press `Back` twice within 2 s to exit |
| **Library Grid** | `Right` at row end | Jump into the **A–Z Letter Picker** (`Up`/`Down` letters, `OK` filter, `Left` back to grid) |
| **ExoPlayer (OSD Hidden)** | `OK` / `Enter` | Toggle Play/Pause & show OSD *(or trigger **Skip Intro** / **Play Next** when visible)* |
| **ExoPlayer (OSD Hidden)** | `Left` / `Right` | Coalesced smart seek (`10s → 30s → 60s → 120s` when tapped/held) with live chapter/time preview |
| **ExoPlayer (OSD Hidden)** | `Up` / `Down` | Show Cinema Glass OSD |
| **ExoPlayer (OSD Visible)** | `Up` from buttons | Focus the capsule timeline for direct D-pad scrubbing (`OK` commits immediately) |
| **ExoPlayer (OSD Visible)** | `Options` pill | Cycle Playback Speed (`0.75×–2.0×`), Aspect Ratio (`Fit`/`Zoom`/`Fill`), Subtitle Size (`Small–XL`), and **Media Info HUD** |

---

## Repository Structure & Benchmarks

- [`vitrine/`](vitrine/) — Production **Vitrine** theme files (`vitrine.js`, `vitrine.css`, plus split `vitrine-base.css` and `vitrine-tv.css`).
- [`JellyfinTV/`](JellyfinTV/) — **Jellyfin TV+** Android TV / Google TV project (`MainActivity.java`, `NativePlayerController.java`, `assets/nativeshell.js`, vector-rendered `banner.png` & `ic_launcher.png`, and `build-and-install.sh`).
- [`benchmark_report.md`](benchmark_report.md) — Real-device ADB benchmarks (cold launch latency, PSS/RSS memory, `gfxinfo` frame pacing) measured on a 918 MB TCL Android 11 TV and a 4K Chromecast with Google TV.
- [`marquee/`](marquee/) — Historical version snapshots (`before-tv` through `v6`) preserved for easy copy-paste rollback on your server (see [`marquee/README-TV.md`](marquee/README-TV.md)).

---

## Credits

Built for fast, frustration-free living-room and kitchen Jellyfin streaming across **LG webOS**, **Android TV**, **Google TV**, and **Web**. Powered by [Jellyfin](https://jellyfin.org/), [AndroidX Media3 ExoPlayer](https://developer.android.com/media/media3), [JavaScript Injector](https://github.com/n00bcodr/Jellyfin-JavaScript-Injector), [Themerr](https://github.com/LizardByte/Themerr-jellyfin), and [Trailarr](https://github.com/nandyalu/trailarr).
