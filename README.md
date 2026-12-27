<div align="center">

<img src="docs/media/banner.png" alt="Jellyfin TV+ Banner" width="520" />

# Vitrine & Jellyfin TV+

**Bring your customised Jellyfin 12.4 setup—custom CSS, background trailers, ambient backdrops, and theme songs—to the TV you actually watch on.**

[![Jellyfin 12.4](https://img.shields.io/badge/Jellyfin-12.4-AA5CC3?style=flat-square&logo=jellyfin&logoColor=white)](#prerequisites-jellyfin-124)
[![Vitrine Theme](https://img.shields.io/badge/Theme-Vitrine%20(Cinema%20Glass)-white?style=flat-square)](#part-1--install-vitrine-on-your-jellyfin-server-jellyfin-124)
[![Jellyfin TV+](https://img.shields.io/badge/Android%20TV%20%2F%20Google%20TV-Release%20v2.5-00A4DC?style=flat-square&logo=android&logoColor=white)](https://github.com/w-koller/jellyfin-tv/releases/latest)
[![LG webOS](https://img.shields.io/badge/LG%20webOS-Native%20App%20Supported-A50034?style=flat-square)](#which-devices-need-jellyfin-tv)

<br />

<img src="docs/media/vitrine-promo.gif" alt="Vitrine & Jellyfin TV+ Promo Showcase" width="840" />

</div>

---

## Why Vitrine & Jellyfin TV+?

If you spend time customising Jellyfin—adding Custom CSS, JavaScript Injector enhancements, auto-playing background trailers, full-screen ambient backdrops, theme songs, and layout tweaks—you quickly hit a frustrating wall:

> **The official Jellyfin Android TV / Google TV app does not render custom CSS, JavaScript Injector plugins, background trailers, or web UI customisations.**

In practice, that meant you could polish your Jellyfin server to perfection in a desktop browser, **yet you couldn't enjoy any of those customisations on the TV in your living room or kitchen—the device where you actually watch almost all of your content.**

**Vitrine & Jellyfin TV+** solves that end to end:

1. **[`vitrine/`](vitrine/)** — **Vitrine** (formerly *Marquee*), a server-side **Apple TV+ Minimal (*Cinema Glass*)** CSS + JavaScript theme for **Jellyfin 12.4**:
   - **Unified Cinema Glass design language** across Desktop, Mobile, LG webOS, and TV layouts (obsidian `#0c0d10` canvas, crisp square top navbar with icons, pure-white primary pills & progress bars, frosted translucent glass secondary controls, subtle `#73d1ff` active accents).
   - **Full-Screen Ambient Backdrops on TV** that dynamically crossfade behind Home, Libraries, and Details as you browse with a remote.
   - **Featured Hero Banner with Auto-Playing Local Trailers**, ClearLogo art, ratings, and metadata.
   - **Focus / Hover Preview Cards** beside tiles without obscuring surrounding rows, playing the title's trailer.
   - **Reels**: a full-screen feed of trailers for unwatched titles. Scroll, swipe or use the remote, and start a title from there. It learns what each Jellyfin user likes; everything stays on your server. [How Reels works, with a demo](docs/reels.md).
   - **Cinema Glass Web Video Player** with circular frosted-glass transport controls, pure-white capsule scrubber, and a live **`Ends at HH:MM`** finish-time pill.
   - **TV Remote Ergonomics & Stability** — smooth D-pad row/grid/A–Z navigation, 1080p vs. 4K display scaling, and automatic teardown of trailers/backdrops during video playback.

2. **[`JellyfinTV/`](JellyfinTV/)** — **Jellyfin TV+**, a lightweight Android TV / Google TV companion app (`dev.wkoller.jellyfintv`) that loads your customised **Jellyfin 12.4** web UI in TV layout and hands full-screen playback off to a native **Media3 ExoPlayer**:
   - **Native Media3 ExoPlayer Direct Play** for MKV/MP4/H.264/HEVC/VP9/AV1/AC3/EAC3/AAC/Opus + embedded/external SRT/ASS/PGSSUB subtitles (with automatic HLS fallback when needed).
   - **Surround sound on any speaker** — with a Bluetooth speaker, 5.1/7.1 audio is decoded and mixed to stereo in the app (`Sound: Auto / Stereo` in the Menu panel). Uses Jellyfin's FFmpeg decoder for Media3 (GPL-3.0).
   - **0% WebView CPU during playback** — pauses and hides the WebView while rendering directly to a hardware `SurfaceView`, keeping even 918 MB low-RAM TVs smooth.
   - **Cinema Glass Native ExoPlayer OSD** — crisp custom vector icons, pure-white focusable capsule timeline with **Jellyfin 12.4 Trickplay scrubbing preview thumbnails**, coalesced & accelerating seeks (`10s → 30s → 60s → 120s`), chapter dividers, **`Ends at HH:MM`** finish clock, dark glass side-panel (Audio, Subtitles, Chapters, Speed, Aspect Ratio, persisted Subtitle Size, Media Info HUD), **Skip Intro / Credits** (via Jellyfin 12.4 Media Segments), **Up Next** card, and graceful in-player error retry.
   - **Automatic 1080p vs. 4K Detection** — caps 4K transcoding to 1080p automatically on 1080p/720p TVs while leaving 4K TVs unrestricted (overridable per TV via the remote **Menu** button).

---

## Which Devices Need Jellyfin TV+?

> [!IMPORTANT]
> **LG TV (webOS) users do NOT need the Jellyfin TV+ app!**  
> The official Jellyfin app on **LG webOS** loads your server's web client directly, so it automatically picks up the **Vitrine** theme, ambient backdrops, Hero trailers, square navbar, remote navigation fixes, and Cinema Glass Web Player as soon as you install Vitrine on your server.

| Platform | What to Install | Why |
|---|---|---|
| **LG Smart TV (webOS)** | **Vitrine** on server only | Official LG Jellyfin app renders `jellyfin-web` directly and inherits Vitrine automatically. |
| **Desktop & Mobile Web** | **Vitrine** on server only | Browser loads Vitrine Cinema Glass theme + Cinema Glass Web Player automatically. |
| **Android TV / Google TV** *(TCL, Sony, Chromecast, Shield, Onn, etc.)* | **Vitrine** on server **+ Jellyfin TV+ APK** | Official Android TV app ignores custom CSS, JS plugins, and background trailers; **Jellyfin TV+** renders your full customised Vitrine UI with native Media3 ExoPlayer Direct Play. |

---

## Screenshots

### TV Experience (Vitrine + Jellyfin TV+ on Jellyfin 12.4)

| Home Hero, Local Trailers & Square Navbar | Library Grid, Ambient Backdrops & Focus Previews |
|---|---|
| ![TV Home with Vitrine Cinema Glass and Kingdom of the Planet of the Apes Hero](docs/media/tv-home.png) | ![TV Movies Grid with Ambient Backdrop and Focus Preview](docs/media/tv-browse.png) |

| Native Media3 ExoPlayer OSD (Cinema Glass) | Live Jellyfin 12.4 Trickplay Scrubbing Thumbnails |
|---|---|
| ![Live Option A Cinema Glass ExoPlayer OSD playing Utopia](docs/media/tv-exoplayer-osd.png) | ![Live ExoPlayer Trickplay Scrubbing Preview playing Utopia](docs/media/tv-exoplayer-scrub.png) |

| Details View (Full-Bleed Backdrop, 4K Metadata & Theme Songs) | Jellyfin TV+ Setup Menu (Remote `Menu` Key) |
|---|---|
| ![TV Details Page](docs/media/tv-details.png) | ![Jellyfin TV+ Setup Menu](docs/media/tv-menu.png) |

### Reels

A full-screen feed of trailers you can start a title from. [How it works](docs/reels.md) · [Demo video](docs/media/reels-demo.mp4)

![Reels: moving through trailers on a TV, then starting a film](docs/media/reels-demo.gif)

### Web & LG webOS Experience

![Jellyfin Web Home with Vitrine](docs/media/web-home.png)

---

## Prerequisites (Jellyfin 12.4)

To replicate the full experience on **Jellyfin 12.4**—including custom CSS/JS injection, background theme songs, stutter-free local TV trailers, live scrubbing preview frames, and Skip Intro/Credits—set up the following on your server:

1. **Jellyfin Server 12.4**
   - In Jellyfin 12.4, Custom CSS is located under **Dashboard → Branding → Custom CSS** *(moved from General in older versions)*.
2. **[JavaScript Injector](https://github.com/n00bcodr/Jellyfin-JavaScript-Injector)** *(Jellyfin Server Plugin)*
   - Required to inject `vitrine/vitrine.js` into `jellyfin-web`.
   - Add the plugin repository under **Dashboard → Plugins → Catalog → Settings**, install **JavaScript Injector**, and restart Jellyfin.
3. **[Themerr](https://github.com/LizardByte/Themerr-jellyfin)** *(Themerr Connector / Themerr-Jellyfin)*
   - On **Jellyfin 12.4**, use **Themerr Connector** *(replaces the legacy Theme Songs plugin)* alongside Themerr to fetch and serve background theme songs for movies and TV shows.
   - Vitrine automatically enables Jellyfin's per-user **Theme Songs** setting (`enableThemeSongs`) by default and handles autoplay/fade-out cleanly on TV and WebView clients.
4. **[Trailarr](https://github.com/nandyalu/trailarr)** *(Companion Docker Service)*
   - Downloads local trailers into your movie/show folders (`trailers/` or `*-trailer.*`) so Jellyfin indexes them as local trailers (`LocalTrailerCount > 0`).
   - **Why Trailarr matters on TV**: Vitrine disables heavy YouTube iframes on TV layouts (`tvYoutubeTrailers: false`) and plays **local Jellyfin trailers** natively (1 at a time, automatically torn down when scrolling or starting playback) for instant, stutter-free Hero and Details background trailers.
5. **Jellyfin 12.4 Trickplay & Artwork** *(Built-in)*
   - Open **Dashboard → Libraries → Manage Library** for each Movies/Shows library and enable:
     - **Image Fetchers**: **Backdrops** and **Logo** (`ClearLogo`) for Hero banners, Details pages, and Ambient Backdrops.
     - **Enable trickplay image extraction** (and run the **Generate Trickplay Images** scheduled task) so ExoPlayer displays live frame preview thumbnails while scrubbing.
6. **Media Segments (Optional, for Skip Intro / Skip Credits)**
   - Jellyfin TV+ automatically queries Jellyfin 12.4's native **Media Segments** API (`/MediaSegments/{itemId}`). Enable any Jellyfin 12.4 Media Segments provider plugin (e.g. Intro Skipper) to surface the in-player **Skip Intro** / **Skip Credits** pill.

---

## Replication Guide

### Part 1 — Install Vitrine on Your Jellyfin Server (Jellyfin 12.4)

Installing Vitrine takes under 2 minutes and immediately enables the Cinema Glass theme across **Desktop Web**, **Mobile Web**, **LG webOS TVs**, and **Jellyfin TV+**:

1. **Inject the Vitrine Script**:
   - Open your Jellyfin 12.4 Dashboard: `http://YOUR_JELLYFIN_IP:8096/web/#/dashboard`
   - Go to **Dashboard → Plugins → JavaScript Injector**.
   - Click **Add Script**, name it **`Vitrine`**, enable it, and paste the full contents of [`vitrine/vitrine.js`](vitrine/vitrine.js).
   - Click **Save**.
2. **Apply the Vitrine Cinema Glass CSS**:
   - Go to **Dashboard → Branding → Custom CSS**.
   - Paste the full contents of [`vitrine/vitrine.css`](vitrine/vitrine.css) *(includes both the base Cinema Glass theme and TV layout rules)*.
   - Click **Save**.
3. **Refresh your clients**:
   - **Desktop / Mobile Web**: Hard-refresh the browser (`Ctrl+Shift+R` / `Cmd+Shift+R`).
   - **LG webOS TV**: Close and reopen the official Jellyfin app—**you're done!**
   - **Android TV / Google TV**: Proceed to Part 3 below.

#### Optional Configuration (`CFG` in `vitrine/vitrine.js`)
At the top of [`vitrine/vitrine.js`](vitrine/vitrine.js), you can tune TV and Desktop behavior:

```js
var CFG = {
  heroCount: 6,              // Number of featured Hero slides
  heroTrailerDelay: 2500,    // Desktop delay (ms) before Hero trailer starts
  tvHeroTrailerDelay: 3500,  // TV delay (ms) before local Hero trailer starts
  tvPreviewDelay: 1500,      // TV focus dwell (ms) before side preview card opens
  tvYoutubeTrailers: false,  // Keep false on TV (use Trailarr local trailers)
  tvPreviewTrailers: true,   // Trailers in the TV preview card (each TV can turn this off in Settings > Display)
  tvBackdrops: true,         // Enable dynamic ambient backdrops on TV
  tvBackdropsDefault: true,  // Auto-enable Jellyfin's Backdrops setting on TV
  tvBackdropDelay: 220,      // Debounce (ms) for D-pad backdrop crossfades
  themeSongsDefault: true,   // Auto-enable Themerr theme songs
  reels: { personalise: true, wildcard: 0.25, halfLifeDays: 60 /* ... */ }  // Reels: learn tastes, 1 in 4 is a wildcard, old signals fade
};
```

*(Users can also toggle Backdrops or Theme Songs off per device anytime inside Jellyfin **Settings → Display**—Vitrine respects manual toggles.)*

---

### Part 2 — Connect Themerr & Trailarr (Jellyfin 12.4)

- **Themerr Connector**: Install **Themerr Connector** (for Jellyfin 12.4) and **Themerr-Jellyfin** under **Dashboard → Plugins**, run a library scan / scheduled task to populate theme audio, and ensure *Theme Songs* is enabled. Vitrine automatically fades theme music in on details pages and stops it immediately when playback starts.
- **Trailarr**: Point Trailarr at your Radarr/Sonarr/Jellyfin media folders so local trailers are saved alongside your titles, then run a Jellyfin library scan. Once Jellyfin indexes local trailers, Vitrine automatically plays them behind the Hero banner and Details backdrop on both Desktop and TV.
- **Trickplay**: Under **Dashboard → Scheduled Tasks**, run **Generate Trickplay Images** once after enabling Trickplay on your libraries so ExoPlayer scrubbing thumbnails appear immediately.

---

### Part 3 — Install Jellyfin TV+ (Android TV & Google TV Only)

Skip this section if you only use **LG webOS**, **Desktop Web**, or **Mobile Web**.

#### Option 1 — Install the Prebuilt APK *(Recommended / Fastest)*

1. Download **`Jellyfin-TV-Plus-v2.5.apk`** from the [**Latest GitHub Release**](https://github.com/w-koller/jellyfin-tv/releases/latest).
2. Install it on your Android TV / Google TV using either method:
   - **Via ADB from your computer** *(enable **Settings → System → About → Android TV OS build** ×7 → **Developer options → USB/Wireless debugging**)*:
     ```bash
     adb connect 192.168.1.50:5555
     adb -s 192.168.1.50:5555 install -r Jellyfin-TV-Plus-v2.5.apk
     ```
     Accept the **"Allow USB debugging?"** prompt on the TV screen on first connection.
   - **Directly on the TV**: Copy the APK to a USB drive or transfer it via the **Downloader** / **Send Files to TV** app and install it *(allow installs from unknown sources when prompted)*.
3. Open **Jellyfin TV+** from your TV's Apps row.
4. On first launch, press the **`Menu`** button on your TV remote, enter your Jellyfin server URL (e.g. `http://192.168.1.10:8096`), and select **Save & Reload**.

#### Option 2 — Build from Source

Requires **JDK 17+** and the **Android SDK** (`platforms;android-35` and `platform-tools` / `adb`).

- *(Optional)* Set `DEFAULT_SERVER` in [`JellyfinTV/app/src/main/java/dev/wkoller/jellyfintv/MainActivity.java`](JellyfinTV/app/src/main/java/dev/wkoller/jellyfintv/MainActivity.java) if you want your server URL baked in, or leave it as-is and configure it on the TV via the remote **Menu** button.
- Build and install in one command:
  ```bash
  TV=192.168.1.50 bash JellyfinTV/build-and-install.sh
  ```
- Or build manually with Gradle and push via `adb`:
  ```bash
  cd JellyfinTV
  ./gradlew assembleRelease -PtvCompileSdk=35
  adb connect 192.168.1.50:5555
  adb -s 192.168.1.50:5555 install -r app/build/outputs/apk/release/app-release.apk
  ```

---

## Remote Control & ExoPlayer Controls

| Context | Remote Button | Action |
|---|---|---|
| **Anywhere in App** | `Menu` | Open **Jellyfin TV+** setup panel (Server URL, Reload App, Native/WebView Player toggle, 1080p Limit, Display Mode) |
| **Browsing** | `Back` | Close dialog/popup → Navigate back → Jump to top of Home → Press `Back` twice within 2 s to exit |
| **Library Grid** | `Right` at row end | Jump into the **A–Z Letter Picker** (`Up`/`Down` letters, `OK` filter, `Left` back to grid) |
| **ExoPlayer (OSD Hidden)** | `OK` / `Enter` | Toggle Play/Pause & show OSD *(or trigger **Skip Intro** when visible; on the **Up Next** card, `Left`/`Right` choose **Play now** or **Dismiss** and `Back` dismisses it)* |
| **ExoPlayer (OSD Hidden)** | `Left` / `Right` | Coalesced smart seek (`10s → 30s → 60s → 120s` when tapped/held) with live **Trickplay** frame & chapter preview |
| **ExoPlayer (OSD Hidden)** | `Up` / `Down` | Show Cinema Glass OSD |
| **ExoPlayer (OSD Visible)** | `Up` / `Down` | Toggle focus between the capsule timeline (with live **Trickplay** preview) and transport buttons |
| **ExoPlayer (OSD Visible)** | `Options` pill | Cycle Playback Speed (`0.75×–2.0×`), Aspect Ratio (`Fit`/`Zoom`/`Fill`), Subtitle Size (`Small–XL`), and **Media Info HUD** |

---

## Repository Structure & Benchmarks

- [`vitrine/`](vitrine/) — Production **Vitrine** theme files (`vitrine.js`, `vitrine.css`, plus split `vitrine-base.css` and `vitrine-tv.css`).
- [`JellyfinTV/`](JellyfinTV/) — **Jellyfin TV+** Android TV / Google TV project (`MainActivity.java`, `NativePlayerController.java`, `assets/nativeshell.js`, vector-rendered `banner.png` & `ic_launcher.png`, and `build-and-install.sh`).
- [`benchmark_report.md`](benchmark_report.md) — Real-device ADB benchmarks (cold launch latency, PSS/RSS memory, `gfxinfo` frame pacing) measured on a 918 MB TCL Android 11 TV and a 4K Chromecast with Google TV.
- [`marquee/`](marquee/) — Historical version snapshots (`before-tv` through `vitrine-before-v7`) preserved for easy copy-paste rollback on your server (see [`marquee/README-TV.md`](marquee/README-TV.md)).

---

## Credits

Built for fast, frustration-free living-room and kitchen Jellyfin streaming across **LG webOS**, **Android TV**, **Google TV**, and **Web**. Powered by [Jellyfin](https://jellyfin.org/), [AndroidX Media3 ExoPlayer](https://developer.android.com/media/media3), [JavaScript Injector](https://github.com/n00bcodr/Jellyfin-JavaScript-Injector), [Themerr](https://github.com/LizardByte/Themerr-jellyfin), and [Trailarr](https://github.com/nandyalu/trailarr).

---

## License

Vitrine and Jellyfin TV+ are free software under the [GNU General Public License v3.0](LICENSE). The Android app includes Jellyfin's [FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media), also GPL-3.0. Movie and show artwork in the screenshots belongs to its respective owners.
