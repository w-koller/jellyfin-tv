# Jellyfin TV — Project Context

Getting Jellyfin to work well on the **Kitchen TV** (a TCL Android TV) with a
TV remote. This folder has two parts that work together:

1. **`JellyfinTV/`**: a small custom Android TV app (`dev.wkoller.jellyfintv`)
   that wraps jellyfin-web full-screen in a WebView, tuned for a remote.
2. **`marquee/`**: versioned copies of "Marquee", a custom script + CSS that
   live on the Jellyfin **server** (not in the app). Its TV section restyles
   jellyfin-web's TV layout and fixes remote (D-pad) navigation.

Tracked in git (`w-koller/jellyfin-tv`). Version history for Marquee is still
kept as separate files (see below) for easy copy-paste rollback on the server,
so never overwrite an older version in place.

## Network / devices

- Jellyfin server: `http://192.168.68.40:8096` (the app's `DEFAULT_SERVER`;
  jellyfin-web 10.11).
- Kitchen TV: reached over network adb on port 5555. **The IP is not settled**:
  `JellyfinTV/build-and-install.sh` defaults to `192.168.68.92` (override with
  `TV=...`), while the older `install-kitchen-tv.sh` hardcodes `192.168.68.52`.
  Ask, or check `adb devices`, before assuming one.
- First adb connect needs someone at the TV to accept "Allow USB debugging?".

## JellyfinTV app (`JellyfinTV/`)

- Plain Java, no AndroidX (`android.useAndroidX=false`), no dependencies.
  The entire app is `app/src/main/java/dev/wkoller/jellyfintv/MainActivity.java`,
  with the UI built in code (no layout XML).
- AGP 8.7.3, Gradle 8.11.1, Java 11 source/target, minSdk 23.
  `compileSdk` comes from `-PtvCompileSdk` (the build script passes the highest
  platform in the SDK; default 35); `targetSdk` is capped at 35.
- Build + install: `bash JellyfinTV/build-and-install.sh` (finds the SDK and
  Java 17+, writes `local.properties`, runs `./gradlew assembleDebug`, installs
  the debug APK on the TV, launches it). Build only:
  `cd JellyfinTV && ./gradlew assembleDebug -PtvCompileSdk=35`.
- Bump `versionCode`/`versionName` in `app/build.gradle` when shipping a change.
- Cleartext HTTP is allowed on purpose (home LAN server):
  `usesCleartextTraffic` + `res/xml/network_security_config.xml`.

How it works (all in `MainActivity`):
- Appends `SmartTV` to the user agent and forces `localStorage.layout='tv'`
  so jellyfin-web uses its TV layout.
- Remote Back is intercepted and resolved by `BACK_JS`: `escape` (sends an
  Escape keydown to the page, which jellyfin-web treats as back), `top` (on
  Home, scroll up and focus Marquee's hero Play button), or `exit` (press Back
  twice within 2 s to quit). `BACK_JS` relies on Marquee's class names
  (`.mq-hero`, `.mq-btn--play`, `.mq-nav`), so renaming those in Marquee
  breaks this.
- Menu key opens the setup panel (server address + "Limit video to 1080p").
- 1080p limit (default on): the TV can't decode 4K transcodes, so the app sets
  jellyfin-web's `maxVideoWidth=1920` **and** `limitSupportedVideoResolution=true`
  (both are needed). The `jellyfintv-limit` marker means turning it off only
  undoes the app's own change.
- Keeps the screen awake only while the main video player is playing, via the
  `JellyfinTvHost.setKeepAwake` JS bridge.
- Unreachable server shows the setup panel instead of a WebView error page.

## Other APKs / scripts in the root

- `jellyfin-android-v2.7.3-libre-release.apk` (`org.jellyfin.mobile`) and
  `jellyfin-androidtv-v0.20.2-release.apk` (`org.jellyfin.androidtv`) are the
  official clients, kept for reference/fallback.
- `install-kitchen-tv.sh` is the **earlier approach**: it replaced the native
  TV app with the official web-wrapper app. It's superseded by JellyfinTV;
  `build-and-install.sh` offers to remove `org.jellyfin.mobile` afterwards.

## Marquee (`marquee/`)

Read `marquee/README-TV.md` first: it has the version table, what each version
changed, and the apply/rollback steps.

- Lives on the Jellyfin server, applied by hand: the script goes in
  Dashboard > JavaScript Injector > "Marquee"; the TV CSS is the tail of
  Dashboard > General > Custom CSS, from the line
  `/* ===== Marquee: TV layout` to the end.
- **Live version: v3** (`marquee-v3.js` + `marquee-tv-section-v3.css`);
  **v4** (`marquee-v4.js` + `marquee-tv-section-v4.css`) is ready to apply on the server.
  Rollback copies: `marquee-before-tv.*`, v1 (`marquee.js`,
  `marquee-tv-section.css`), v2, v3. `server-branding-before-v3.json` is the full
  server branding snapshot from just before v3.
- New work = a new version (`marquee-v5.js`, `marquee-tv-section-v5.css`, etc.) plus
  a row and notes in `README-TV.md`. Don't edit the live/rollback files.
- All TV changes must be scoped to Jellyfin's TV layout: `html.layout-tv` in
  CSS, `tv()` in the script. Desktop and phone must stay unchanged.
- Script settings are in the `CFG` object at the top; Marquee keeps its own
  state in `localStorage` under `mq-` keys.
- After applying: on the TV press Back twice to exit the app and reopen it.

## Testing

There are no automated tests. Changes are verified on the actual TV with the
remote: D-pad focus moves, Back behaviour, playback start (especially 4K
titles with the 1080p limit on/off). Say what you couldn't check on the TV.
