# Jellyfin TV — Project Context

Getting Jellyfin to work well on a **TCL Android TV** with a
TV remote. This folder has two parts that work together:

1. **`JellyfinTV/`**: a small custom Android TV app (`dev.wkoller.jellyfintv`)
   that wraps jellyfin-web full-screen in a WebView, tuned for a remote.
2. **`vitrine/`** (historical snapshots in **`marquee/`**): **Vitrine** (formerly Marquee), a custom Apple TV+ Minimal (Cinema Glass) script + CSS that live on the Jellyfin **server** (not in the app). Works automatically on Desktop, Mobile, the official **LG webOS TV app** (no companion app required on LG), and **Jellyfin TV+** on Android TV / Google TV.

Tracked in git (`w-koller/jellyfin-tv`). Version history for Marquee is still
kept as separate files (see below) for easy copy-paste rollback on the server,
so never overwrite an older version in place.

## Network / devices

- Jellyfin server: `http://192.168.68.40:8096` (the app's `DEFAULT_SERVER`;
  Jellyfin Server / Web **12.4.0**; `Themerr Connector` replaces the old `Theme Songs` plugin).
- TCL TV (Android 11, 720p panel): `192.168.68.104:5555` since 27 Dec 2026 (was `.92`), the default in
  `JellyfinTV/build-and-install.sh`.
- Chromecast with Google TV (Android 14, Bluetooth speaker):
  `192.168.68.52`; its adb port changes (wireless debugging), so ask.
  `screencap` leaves out video there (previews, Reels and films look black). The old
  `install-official-wrapper.sh` hardcodes this address: don't run it for the TCL TV.
- Test plays change people's watch history: save each title's UserData first and
  restore from that, never assume it was unwatched.
- First adb connect needs someone at the TV to accept "Allow USB debugging?".

## JellyfinTV app (`JellyfinTV/`)

- Plain Java with AndroidX (`android.useAndroidX=true`) and minimal Media3
  ExoPlayer dependencies (`media3-exoplayer`, `media3-exoplayer-hls`,
  `media3-ui` `1.8.0`) plus Jellyfin's `media3-ffmpeg-decoder` (`1.8.0+1`,
  GPL-3.0; its version must match Media3). Core code is `MainActivity.java`,
  `NativePlayerController.java`, and `assets/nativeshell.js`, with UI built in
  code (no layout XML).
- AGP 8.7.3, Gradle 8.11.1, Java 11 source/target, minSdk 23.
  `compileSdk` comes from `-PtvCompileSdk` (the build script passes the highest
  platform in the SDK; default 35); `targetSdk` is capped at 35.
- Build + install: `bash JellyfinTV/build-and-install.sh` (finds the SDK and
  Java 17+, writes `local.properties`, runs `./gradlew assembleRelease`, installs
  the R8-shrunk release APK (signed with this computer's debug key) on the TV, launches it). Build only:
  `cd JellyfinTV && ./gradlew assembleDebug -PtvCompileSdk=35`.
- Bump `versionCode`/`versionName` in `app/build.gradle` when shipping a change
  (currently `versionCode 9`, `versionName '2.5'`; code reads `BuildConfig.VERSION_NAME`, app name `Jellyfin TV+`).
- Cleartext HTTP is allowed on purpose (home LAN server):
  `usesCleartextTraffic` + `res/xml/network_security_config.xml`.

How it works (`MainActivity` + `NativePlayerController` + `nativeshell.js`):
- Injects `assets/nativeshell.js` via `shouldInterceptRequest` before
  jellyfin-web boots, registering `window.NativeShell` and the
  `JellyfinTvExoPlayer` plugin (priority `-1`).
- Native **Media3 ExoPlayer** playback (default on; toggleable to WebView in the
  Menu panel): Direct Plays MKV/MP4/H.264/HEVC/VP9/AV1/AC3/EAC3/AAC/Opus/SRT/
  ASS/PGSSUB on a hardware `SurfaceView` while pausing & hiding WebView (`0%`
  WebView CPU during playback), with native D-pad OSD, audio/subtitle track
  pickers, MPEG-TS HLS fallback for unsupported codecs (e.g. TrueHD), and
  background Jellyfin `/Sessions/Playing*` progress reporting.
- **Sound output** (`AudioRoute`, `StereoDownmix`): with a Bluetooth speaker, or
  "Sound: Stereo" in the Menu panel, the app decodes everything and mixes it to
  stereo itself. FFmpeg decodes AC3/EAC3 only when the TV can't: the Chromecast has
  no AC3/EAC3 decoder, so v2.4 played those titles silently (confirmed 23 Dec 2026).
  If a TV refuses raw Dolby output (the TCL TV does after quick skips), the app
  decodes instead until it restarts (`decodeOnly`). If no audio track is playable, the server is asked
  for stereo AAC. Options > Media Info HUD shows the real output on its `Output:` line.
- Track choice: jellyfin-web passes stream indexes as strings, and ExoPlayer lists
  tracks by decoder, not file order; `streamIndex()` and `compareTrackIds` handle both.
- Next/previous episode keeps the native player on screen (`beginTransition`); the
  page's `stopped` event fires only when playback really ends.
- Detects physical TV display mode (`Display.getMode()`) and sets `html.tv-4k`
  or `html.tv-1080p` (`window.__jellyfinTvDisplay`) so Marquee scales cleanly
  for both 4K and 1080p displays.
- Appends `SmartTV` to the user agent and forces `localStorage.layout='tv'`
  so jellyfin-web uses its TV layout.
- Remote Back is intercepted and resolved by single-roundtrip `BACK_JS`:
  `escape` (dispatches Escape in the same JS turn), `top` (on Home, jumps to
  top and focuses Marquee's hero Play button), or `exit` (press Back twice
  within 2 s to quit). `BACK_JS` relies on Marquee's class names (`.mq-hero`,
  `.mq-btn--play`, `.mq-nav`), so renaming those in Marquee breaks this.
- Menu key opens the setup panel (server address, Reload app, Video player
  Native/WebView toggle, "Limit video to 1080p", and detected Display mode).
- 1080p limit: defaults **On** on 1080p displays (e.g. TCL TV) and **Off**
  on 4K displays (e.g. 4K Chromecast), overridable per TV in Menu.
- Sets `RENDERER_PRIORITY_IMPORTANT` (API 26+), recovers from WebView
  `onRenderProcessGone`, and trims Blink/Marquee caches on `onTrimMemory()` and
  playback start.
- Unreachable server shows the setup panel instead of a WebView error page.

## Other APKs / scripts in the root

- `jellyfin-android-v2.7.3-libre-release.apk` (`org.jellyfin.mobile`) and
  `jellyfin-androidtv-v0.20.2-release.apk` (`org.jellyfin.androidtv`) are the
  official clients, kept for reference/fallback.
- `install-official-wrapper.sh` is the **earlier approach**: it replaced the native
  TV app with the official web-wrapper app. It's superseded by JellyfinTV;
  `build-and-install.sh` offers to remove `org.jellyfin.mobile` afterwards.

## Vitrine (`vitrine/` & `marquee/` history)

Production files for copy-paste deployment live in `vitrine/` (`vitrine.js` + `vitrine.css`). Historical version snapshots live in `marquee/` (read `marquee/README-TV.md` for version history and rollback steps).

- Lives on the Jellyfin server, applied by hand: the script goes in
  Dashboard > JavaScript Injector > "Vitrine"; the full CSS (`vitrine/vitrine.css`)
  goes in Dashboard > Branding > Custom CSS (moved from General in Jellyfin 12.4).
- **Live version: Vitrine v8** (`vitrine/vitrine.js` + `vitrine/vitrine.css`, applied
  26 Dec 2026; working hover trailers, TV preview trailers, Reels; tested on the TCL TV
  and the Chromecast 27 Dec 2026, see `benchmark_report.md`; not yet on the LG; the repo's
  `vitrine.js` also has a preview card spacing fix that isn't on the server yet); roll back to v7 with
  `marquee/vitrine-before-v8.*`. `vitrine.css` is generated: `vitrine-base.css`, a blank
  line, then `vitrine-tv.css`. Edit those two, not the bundle.
- Jellyfin 12 draws its own header on desktop and phones (`.MuiAppBar-root`); `.skinHeader` / `.mq-nav` only show on TVs.
- Reels relies on a hidden `.dialogContainer` for Back in Jellyfin TV+ (`BACK_JS`). Learned tastes are saved per user in Jellyfin
  display preferences, id `vitrine-reels`.
- Previous version: Vitrine (v6) (`marquee/vitrine-before-v7.js` + `marquee/vitrine-before-v7.css`,
  applied 21 Dec 2026 — Apple TV+ Minimal Cinema Glass theme, ambient TV backdrops,
  & Option A Web Video Player).
  Rollback copies: `marquee/marquee-before-tv.*`, v1–v5.
- Note: LG webOS TV app picks up Vitrine automatically; `Jellyfin TV+` is only
  needed on Android TV and Google TV devices.
- All TV changes must be scoped to Jellyfin's TV layout: `html.layout-tv` in
  CSS, `tv()` in the script. Desktop and phone must stay unchanged.
- Script settings are in the `CFG` object at the top; Marquee keeps its own
  state in `localStorage` under `mq-` keys.
- After applying: on the TV press Back twice to exit the app and reopen it.

## Testing

`node vitrine/taste.test.js` checks the Reels scoring. There are no other automated tests. Changes are verified on the actual TV with the
remote: D-pad focus moves, Back behaviour, playback start (especially 4K
titles with the 1080p limit on/off). Say what you couldn't check on the TV.
