# Reels

Reels is a full-screen feed of trailers for the titles you haven't watched yet. Scroll through them, and when one looks good, press Play to start it from there. It learns what each person likes as they use it.

It's part of [Vitrine](../README.md) v8 and runs inside Jellyfin on TVs, computers and phones.

![Opening Reels from the Home page, moving through trailers on a TV, then starting a film](media/reels-demo.gif)

**[Watch the 36-second demo video](media/reels-demo.mp4)** (no sound)

The demo was recorded on a 720p TCL Android TV with Jellyfin TV+. The TV's screen recorder only captures about 10 frames a second, so Reels looks smoother on the TV itself. The button presses were sent by a script, and the profile picture was hidden for the recording, and the GIF is cut down from the video.

## What you see

Each trailer fills the screen, with the title's logo, rating, year, length, genres and a short description over it. Above the logo is the reason it was picked, such as "Because you like Drama" or "Something different".

There are four buttons:

- **Play** starts the title. It says **Resume** if you're part-way through.
- **More Info** opens its details page.
- **+** adds it to My List, or removes it.
- **Sound** turns trailer sound on or off.

When a trailer ends, the next one starts. Close Reels and you're back where you were.

## Controls

Open **Reels** from the menu at the top of the page. On phones it's a button.

| | Next / previous trailer | Choose a button | Close |
|---|---|---|---|
| **TV remote** | Down / Up | Left / Right, then OK | Back |
| **Computer** | Scroll, Down / Up, or the arrow buttons | Click, or Left / Right then Enter | Esc, the × button or browser Back |
| **Phone** | Swipe up / down | Tap | The × button or Back |

On a keyboard, **M** also turns sound on or off. Browsers keep trailers silent until you first click or press a key.

## How it learns

Reels starts from your Jellyfin watch history: what you've finished, rewatched, part-watched or added to My List. After that, what you do in Reels counts too:

| What you do | Effect |
|---|---|
| Play a title | Strong like |
| Add it to My List | Like (removing it takes that back) |
| Open More Info | Mild like |
| Watch the trailer to the end | Slight like |
| Move on within 4 seconds | Slight dislike |

Those signals apply to the title's genres, main actors, directors, studio, decade and type (film or series). Traits that are rare in your library count for more than ones most titles share. Signals fade over time, losing half their strength every 60 days.

To stop the feed narrowing to one kind of title:

- about one pick in four is a random "Something different"
- it avoids three titles in a row with the same main genre
- titles you've just seen in Reels are held back for three days
- if several trailers play in a row and nobody touches anything, it stops counting them as watched.

## Privacy

There's no outside service and no AI model involved. The scoring runs in the Jellyfin page itself. What it learns is saved on your own Jellyfin server, separately for each user, so it follows you between devices.

In Jellyfin's **Settings > Display**, under **Vitrine**, you can:

- turn off **Personalise Reels** on a device, which makes the feed random
- choose **Reset Reels taste** to forget what Reels has learned on every device. Your watch history still counts.

## What you need

- Vitrine v8 on your Jellyfin server. See the [install steps](../README.md#part-1--install-vitrine-on-your-jellyfin-server-jellyfin-124).
- Trailer files stored with your media. Reels only shows titles that have a local trailer; it doesn't stream from YouTube.
- On Android TV and Google TV, the [Jellyfin TV+](../README.md#which-devices-need-jellyfin-tv) app. The official app there doesn't run Vitrine.

Films and series you've finished are left out. In libraries with more than 1,500 films and series, each visit draws from a random 1,500.

## Settings for server owners

These are in the `CFG` block at the top of [`vitrine.js`](../vitrine/vitrine.js), under `reels`:

| Setting | Default | What it does |
|---|---|---|
| `personalise` | `true` | Learn tastes unless the user turns it off |
| `wildcard` | `0.25` | Share of picks that are random |
| `halfLifeDays` | `60` | Days for a signal to lose half its strength |
| `quickSkip` | `4000` | Moving on sooner than this (in milliseconds) counts as a dislike |
| `startDelay` | `420` | Pause before a trailer starts loading (in milliseconds) |
| `signals` | `play: 3, list: 1.5, info: 1, complete: 0.4, skip: -0.4` | How much each action counts |

## Performance

Only one trailer is loaded at a time, and only the titles either side have their artwork ready. In a test of 20 reels in a row, every trailer played, on both TVs:

| | TCL Android TV (918 MB RAM) | Chromecast with Google TV |
|---|---|---|
| Trailer start after loading began | 0.4–0.9 s | 0.3–0.6 s |
| Memory before → after 20 reels, Reels closed | 288 → 256 MB | 469 → 520 MB |

The full figures are in the [benchmark report](../benchmark_report.md). Reels hasn't been tested on an LG TV or a real phone yet.
