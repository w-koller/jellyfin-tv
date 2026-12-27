# Marquee TV section (19 Dec 2026)

Added to Marquee on the Jellyfin server so the Jellyfin TV app matches the desktop look.
Everything new only applies in Jellyfin's TV layout (`html.layout-tv`); desktop and phone are unchanged.

## Versions

| Version | Script (JavaScript Injector > "Marquee") | CSS (end of Dashboard > Branding > Custom CSS) | Status |
|---|---|---|---|
| before TV | marquee-before-tv.js | marquee-before-tv.css (whole Custom CSS) | rollback |
| v1 | marquee.js | marquee-tv-section.css | replaced |
| v2 | marquee-v2.js | marquee-tv-section-v2.css | replaced |
| v3 | marquee-v3.js | marquee-tv-section-v3.css | replaced |
| v4 | marquee-v4.js | marquee-tv-section-v4.css | rollback (applied 20 Dec 2026) |
| v5 | marquee-v5.js | marquee-tv-section-v5.css | rollback (applied 21 Dec 2026) |
| v6 (Vitrine) | `vitrine-before-v7.js` | `vitrine-before-v7.css` (whole Custom CSS) | rollback (applied 21 Dec 2026) |
| v7 (Vitrine) | `../vitrine/vitrine.js` | `../vitrine/vitrine.css` (whole Custom CSS) | **live** (applied 23 Dec 2026) |

server-branding-before-v3.json is the server's full branding settings (all Custom CSS) just before v3 was applied.

v1: focus previews, 1920px banner images, details-page backdrop, banner dots skipped by the remote.
v2: slower preview (1.5 s), preview placed above/below the row.
v3 (remote-navigation fixes):
- Home opens with the banner's Play button selected; Down from the top menu goes to Play; Left/Right stay on the banner buttons.
- Up/Down between rows keep the same column, and a one-tile row (Continue Watching) is no longer skipped.
- Selected tile: one even white frame on the picture (Jellyfin's blue border is hidden), and the first tile in a row is no longer cut off.
- Preview opens beside the selected tile, so the row's title and the rows above stay visible.
- Details pages: the tag, director, writer and studio links are skipped, so Cast is 3 presses from Play (Genres are kept).
- Libraries: the A-Z picker fits on screen; it's reached by pressing Right at the end of a row (lands on the letter of that title);
  Up/Down move letter by letter, Left goes back to the grid; picking a letter jumps to the first title, and the active letter stays lit.
- Libraries: the toolbar (pages, play all, shuffle, view, sort, filter) is reached with Down from any tab or Up from the first row.
- Home and details pages (movie, series, season, episode) open at the top: Jellyfin used to scroll them 70-130px down,
  cutting off the banner or the title logo.
- Rows: Left/Right at either end stay put (they used to jump into another row, e.g. last season -> Cast).
  Left from a row's first tile goes to the row's title link when it has one (e.g. a genre's "see all").
- Genre rows (Shows > Genres) and the Seasons row keep the column on Up/Down like the home rows, without stopping
  on each genre's title link; Down from a tab with no toolbar goes to the first tile.
- Season pages: Left/Right on an episode stay put (they used to jump down to Cast & Crew).
- A-Z picker drawn above the header (the header hid #, A and B on Shows); row title and genre links use the white highlight.
- Note: a letter picked in a library stays applied when you come back later (Jellyfin remembers it); the red letter shows it.
v4 (TV performance optimisations):
- Disables YouTube iframe trailers on TV (`tvYoutubeTrailers: false`) and preview popup trailers (`tvPreviewTrailers: false`);
  allows local Jellyfin trailers only, strictly 1 at a time, destroyed when scrolled off-screen so decoders are freed.
- Immediately tears down active Hero/Details/Pop trailers and Theme audio as soon as Play is triggered or `.videoPlayerContainer`
  starts playing, pauses the Marquee background watchdog interval completely during media playback, and hides Marquee layers
  (`.mq-video-playing`) while video is playing.
- Eliminates D-pad layout thrashing in `TvNav` (local row scans instead of measuring every card in the grid multiple times per keypress,
  skips unnecessary toolbar checks, instant scrolling instead of smooth scrolling, dirty-checked `route()`/`tidy()`, rAF-throttled scroll).
- Cuts TV image decode/GPU load: 1280px quality-80 backdrops (down from 1920px quality-90), 600px logos, bounded caches (60 entries),
  `window.__marqueeTrim()` hook for Android `onTrimMemory()`, TV system fonts, no `drop-shadow` filters, no 12s Hero Ken Burns zoom,
  crisp solid focus borders instead of large blurred glows.
- Fixes header nav overflow on TV (960×540 CSS viewport): `.mq-nav` is now compact and horizontally scrollable inside `.headerLeft`,
  and D-pad Left/Right walks cleanly across every library link straight onto SyncPlay, Search, and the Profile icon.
- Adds 1080p vs 4K display recognition (`html.tv-1080p` / `html.tv-4k`, detected natively from Android `Display.Mode` in `JellyfinTV`
  with a JS fallback): normalises Android TV's 2× DPR double-scaling, keeps the Hero logo clear of the header, keeps the clock single-line,
  and adapts card density and backdrop resolution for 1080p vs 4K panels.
v5 (ambient TV background backdrops):
- Auto-enables Jellyfin's `Backdrops` user display setting on TV (`enableBackdrops`, respects manual toggle off in Display settings).
- Uncovers background backdrops behind Home, Libraries, and Details (including below-the-fold Episodes/Cast/More Like This) via a
  double-buffered GPU-composited `.mq-bg` layer at negative z-index (no stacking context on `.skinBody`, keeping A-Z picker above header).
- Dynamically cross-fades the background backdrop to the focused movie/show on D-pad navigation (220ms debounce, off-screen preload,
  960px on 1080p / 1280px on 4K, landscape-safe image selection, no blur filters, fully hidden/cleared during video playback).
- Softly blends Hero and Details top backdrops into the ambient page background with vertical masks.
v6 (Apple TV+ Minimal Cinema Glass + Option A Web Video Player):
- Replaces Netflix red (`#e50914`) across the entire Jellyfin UI (Desktop, Mobile, and TV) with an Apple TV+ Minimal Cinema Glass palette
  (obsidian `#0c0d10`, crisp pure-white primary pills/progress bars/tabs, translucent frosted-glass secondary buttons/badges/dialogs, subtle sky-blue `#73d1ff` active indicators).
- Restyles Jellyfin Web's video player OSD (`.osdHeader`, `.videoOsdBottom`) to match Option A: soft top/bottom cinema gradients, pure-white capsule progress scrubber, circular frosted-glass icon controls, and a live `Ends at HH:MM` glass pill injected by `marquee-v6.js`.
- Disables `backdrop-filter` blur on `.layout-tv` while preserving translucent Cinema Glass fills & hairline borders for 60 fps low-RAM TV performance.

v7 (performance and polish):
- The banner's selected button stays selected when the banner changes title.
- On TV, the banner stops changing (and loading images) while it's scrolled off screen.
- On TV, Jellyfin's own backdrop, hidden behind Vitrine's, is no longer drawn.
- The Inter font is loaded by the script on desktop and phones only; TVs no longer contact Google Fonts.
- TV header: no dark line, one Home button, and the last library link fades out at the edge.
- `window.__vitrineStop` lets the Jellyfin TV+ app stop trailers and theme songs before its player starts.

v8 (hover trailers and Reels; live since 26 Dec 2026):
- Hover trailers on the web: browsers pause a video that is unmuted before the first click, so with sound on every hover trailer
  (and the banner's) stopped at once. Trailers now carry on muted and get their sound at the first click, tap or key press.
- Hover previews no longer switch off on desktops that report "no hover" but have no touch screen (remote sessions, VMs).
- Preview-card trailers are back on for TVs (`tvPreviewTrailers: true`), one video at a time: the banner's trailer stops and its
  timers pause while a preview is open. Each TV can turn them off in Settings > Display > Vitrine.
- Reels: full-screen trailer feed of unwatched titles with a local trailer. Opened from the header (added to both Jellyfin headers).
  Up/Down or swipe or wheel to move, Back/Esc to close. The hidden `.dialogContainer` inside it is what makes Back work in
  Jellyfin TV+ (`BACK_JS`): don't remove it.
- Reels taste: `TasteMath` in `vitrine.js` scores titles from watch history and what the user does in Reels. The profile is saved in
  the user's Jellyfin display preferences (id `vitrine-reels`). Check the scoring with `node vitrine/taste.test.js`.
- Roll back with `vitrine-before-v8.js` and `vitrine-before-v8.css`.

## Apply v8
- Script: paste `../vitrine/vitrine.js` into Dashboard > JavaScript Injector > Vitrine and save.
- CSS: replace all of Dashboard > Branding > Custom CSS with `../vitrine/vitrine.css` and save. Then exit and reopen the app on each TV.

## Apply v7
- Script: paste `vitrine-before-v8.js` into Dashboard > JavaScript Injector > Vitrine and save.
- CSS: replace all of Dashboard > Branding > Custom CSS with `vitrine-before-v8.css` and save.
- Do both together: the CSS no longer loads the desktop font, the script does. Then exit and reopen the app on each TV.

## Apply v6
- Script: paste `marquee-v6.js` into Dashboard > JavaScript Injector > Marquee and save.
- CSS: in Dashboard > Branding > Custom CSS, replace the full Custom CSS with `marquee-base-v6.css` followed by `marquee-tv-section-v6.css` and save.
- Refresh the app on the TV (Back twice to exit, then reopen — or use Menu > Reload App in Jellyfin TV+).

## Roll back
- To v5 (Netflix red + ambient TV backdrops): paste `marquee-v5.js` into JavaScript Injector, and `marquee-before-tv.css` + `marquee-tv-section-v5.css` into Custom CSS.
- To v4: paste `marquee-v4.js` and `marquee-before-tv.css` + `marquee-tv-section-v4.css`.
- To v3: paste marquee-v3.js / marquee-tv-section-v3.css the same way.
- To v2: paste marquee-v2.js / marquee-tv-section-v2.css the same way.
- To before TV: paste marquee-before-tv.js into the script, and delete everything from "/* ===== Marquee: TV layout"
  to the end of Custom CSS (or paste marquee-before-tv.css).
