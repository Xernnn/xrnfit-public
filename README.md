<p align="center"><img src="docs/icon.svg" width="72" alt=""></p>
<h1 align="center">xrnfit</h1>

> This public repo is published from a private working repo, and its history starts here.

xrnfit keeps steps, heart rate, sleep, blood oxygen, stress and weight on the phone and the
owner's own server, with no vendor cloud holding any of it. It is the Redmi Watch 5 Active's
companion itself: it keeps the watch connected over Bluetooth, fetches its activity files, and
shows the phone's notifications and calls on it. It reads a QN-Scale body-composition scale over
Bluetooth Low Energy too. Records go to Health Connect and to the owner's xrnhub on the home
server, where they join the personal API. Kotlin and Jetpack Compose, Android 14 or later.
Version 0.8.0 (build 22). AGPL-3.0, because the watch code is ported from Gadgetbridge.

Its look borrows from the three apps it replaced, in its own code and artwork; the comparison is
[at the end](#coming-from-google-fit-mi-fitness-and-renpho).

## Screenshots

Drawn from made-up data with `android preview render` (`ui/Previews.kt`), at phone size.

| Health | Health, further down | Steps |
| --- | --- | --- |
| ![Health: the day's steps ring, the week's rings, and a card per measure](docs/screenshots/health.png) | ![Health: blood oxygen, stress, weight and body-fat cards, and the day by the half hour](docs/screenshots/health-cards.png) | ![Steps by week, bars in their tier colours against the goal lines](docs/screenshots/steps.png) |
| The day's steps against the goal, the week as rings, a card per measure. | SpO₂, stress, weight and body fat, then the day by the half hour. | A week's bars in their tier colours, with the goal, silver and gold lines. |

| Heart rate | Sleep | Blood oxygen |
| --- | --- | --- |
| ![Heart rate for a day, one half hour read with a finger](docs/screenshots/heart.png) | ![A night's sleep: the clock, the stages and their shares](docs/screenshots/sleep.png) | ![Blood oxygen for a day](docs/screenshots/blood-oxygen.png) |
| A day by the half hour, read with a finger; zones and the resting trend below. | A night on a 24-hour clock, its stages, and their shares. | A day's readings, asleep against awake, and by level. |

| Weight | Body fat | Weigh in |
| --- | --- | --- |
| ![Weight: the gauge to the goal and three months of weighings](docs/screenshots/weight.png) | ![Body fat on its bands, with fat and lean mass](docs/screenshots/body-fat.png) | ![The weigh-in sheet with a result to save or discard](docs/screenshots/weigh-in.png) |
| The gauge to the goal, the pace, and the last 90 days. | The scale's body fat on its bands, and fat and lean mass. | The sheet after stepping on the scale: Save or Discard. |

| Devices | Watch | Me |
| --- | --- | --- |
| ![Devices: the watch, the scale, the hub and Health Connect](docs/screenshots/devices.png) | ![The watch's page: battery, heart-rate interval, notifications](docs/screenshots/watch.png) | ![Me: goals, sex, birthday and height, and what the hub holds](docs/screenshots/me.png) |
| The watch, the scale, the hub and Health Connect, each with its state. | Battery, the heart-rate interval, and which apps notify the watch. | Goals, and the profile the scale's body fat needs. |

## What it does

- **Health.** The xrnfit tile up top, a dot for the watch's sync (green, amber after 90 minutes,
  grey when it's away), and a day chooser: Today, Yesterday, then each day before, by the arrows
  or a swipe. The day's steps ring against the goal, laps and all. Its week, Monday to Sunday, as
  rings, a tap on one picking that day, the arrows going a week back. A card each for heart rate
  (hour by hour), sleep (by stage), distance and active energy (the week as bars), blood oxygen,
  stress, weight (its last 30 days, a point a day) and body fat, all for the day chosen; each shows
  the last 7 days against the 4 weeks before, and opens its page. Then the day by the half hour.
- **Step tiers.** A day's steps are blue short of the goal, bronze past it, silver at one and a half
  times it and gold at twice it, on every ring and bar: the hero ring, the week's rings, the steps
  bars on every tab, and each half hour of a day by the steps so far. Only gold days are ticked.
  The steps bars draw the silver and gold lines beside the goal's when a bar reaches them.
- **Charts.** Every chart longer than a day shows one value a day (a weighing day's last weighing,
  a day's mean and range of heart rate, SpO₂ and stress, a day's total), spaced by date, across the
  card's width, with ticks that suit the stretch (weekdays and dates, the 1st/8th/15th/22nd/29th,
  months, years) and "Today" where today is. Line and range charts end today (the last 7, 30, 90
  or 365 days, or the twelve months to this one), so they always fill their card; bar charts keep
  calendar weeks and months, the days still to come as empty slots. Pressing or dragging reads a
  day: a guide, the point, its date and value, and the figure above follows the finger; a tap
  keeps it.
- **Detail pages**, each stepping back by its period with ‹ ›:
  - **Steps:** by week (Monday to Sunday), month, year or all against the goal.
  - **Heart rate:** a day, or each day's range and resting rate over the last 7 or 30 days or the
    twelve months, and the resting trend.
  - **Sleep:** each night's stages as a hypnogram with their shares, or nights stacked by stage.
  - **Weight:** the gauge with the goal, what's left and the weeks to it at this pace; the weight
    over the last 7, 30, 90 or 365 days, or all; the change over 7, 30 and 90 days, the pace a
    week, the window's lowest and highest; BMI on its bands; every weighing.
  - **Body fat:** the latest on its Low / Standard / High bands with fat and lean mass; body fat
    over the period on its bands; fat mass and lean mass, each on its own scale; muscle, water,
    visceral fat, protein, bone and metabolic age, each with its band and its trend; the body type
    and all 12 measures. Body composition needs your height, birthday and sex, set in Me.

  They read from the hub, so imported years show too.
- **Devices.** The watch, the scale and the hub as cards (picture, name, state, battery, last
  sync), and Health Connect access. The watch's page: battery and days left, Sync now, the
  week's battery line, the heart-rate interval (Off, Smart, 1, 10 or 30 minutes), notifications
  (on or off, then app by app with today's count), call alerts, a log, and the firmware; setting
  up and forgetting it are in its menu. The hub's page: where it is, the last send, and today's
  records by kind; "Send all again" is in its menu, for mending the hub. Sending is automatic.
- **Setting up the watch.** Pair it in Android's Bluetooth settings first. The set-up card on the
  watch's page lists the bonded watches; pick one and give its auth key (32 hex digits, from the
  watch's old vendor app, see below). The key is kept sealed with an Android Keystore key.
- **Me.** Goals for steps, sleep and weight. Sex, birthday and height, which the scale needs for
  its body fat. Each row opens a picker.
- **Weigh in** (the weight card, the weight page, or the scale's card) opens a sheet over the page:
  step on, the live weight, then the weight with the scale's body fat, BMI and the change since
  the last weighing, and Save or Discard. Stepping on the scale with the app open opens it too.
  Nothing stays on the page afterwards but a few seconds' note.
- **Body fat** is the scale's own. The QN scale works it out itself from the impedance and the
  profile it's sent (sex, age, height), and sends it with the final weight; xrnfit sends the
  owner's profile and keeps the figure (the hub's `body.fat`). A weighing kept before 0.7.0 has
  the impedance alone, and gets the same algorithm here, which gives the scale's figure.
- **Weighing without opening the app.** The scale is paired once through Android's
  companion-device dialog (Location has to be on for that once). After that, stepping on it wakes
  xrnfit even when it's closed, and the weight, impedance and body fat are saved, to Health
  Connect (the weight) and to the hub. Anyone can step on it, so a weighing 3 kg or more from the
  last saved one is held instead, and a notification asks: Save, or Not me (dismissing it is Not
  me too). Only the newest is held, and one left unanswered for 24 hours is dropped.
- **Uploads.** New and changed Health Connect records go to the hub every hour, when the app opens,
  and after each weighing. A deleted record is deleted on the hub too. The watch's stress, which
  Health Connect has no type for, waits in a small queue in the app and goes straight to the hub.
- **The watch.** A foreground service keeps it connected over Bluetooth and reconnects after a
  drop, waiting longer each time up to 15 minutes while the watch is away, and trying at once on
  unlock, when Bluetooth comes on, or when the watch reaches for the phone. On each connect it sets
  the watch's clock and sends the owner's profile. It fetches the watch's activity files on
  connect, hourly, on unlock and on Sync, keeps each file before acknowledging it (the watch
  deletes it then), and writes steps, distance, active energy, heart rate, resting heart rate,
  blood oxygen and sleep to Health Connect, from where they go to the hub. A file fetched again
  replaces its own records rather than adding to them. A file that fails to arrive whole three
  rounds in a row is kept as `.bad` and acknowledged, so the newer ones still come.
- **Notifications and calls on the watch.** Notifications use Gadgetbridge's default rules (no
  ongoing, silent, media or summary ones, none while the phone's screen is on); dismissing works
  both ways. A ringing phone shows the caller; the watch can reject the call or mute it.

## Sync

Everything goes to xrnhub's `POST /api/health` (xrnhub `docs/api.md`, "Sending health records") and
is read back from `/api/v1/health/*`.

- **Sign-in:** the shared sync login, traded once for xrnhub's 30-day session cookie, which is
  renewed while the app is in use. The password is never stored.
- **Resuming:** Health Connect's changes token only moves on after the hub has answered, so a
  failed upload sends the same records again. The hub replaces records by id, so that's harmless.
- **A record the hub refuses:** it is found by halving the batch and skipped, so it can't hold up
  the rest.
- **Offline weighings:** a weighing taken offline waits in a file until the hub has it.

The watch's records arrive as source `xrnfit-watch` (`gadgetbridge` before 2026-11-16) and the
scale's as `xrnfit-scale`. The hub counts one source per day, so imported history and live data
never add up twice.

## Build and test

```sh
./gradlew :app:testDebugUnitTest      # the JVM tests (below)
python3 -m unittest tools/test_import_history.py   # the history importer, on made-up exports
python3 -m unittest tools/test_make_samples.py     # the made-up test files are what tools/make_samples.py writes
ANDROID_USER_HOME=$HOME/.android ./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/release/app-release.apk
android preview render "?:app" --fqn=com.xern.xrnfit.ui.PreviewsKt.HealthDarkPreview   # one screen from made-up data, no phone
```

The JVM tests cover the watch protocol and whole sessions against a pretend watch, the watch's
activity files, the scale protocol, body fat, step tiers, charts and days, upload records, the hub
client and the manifest.

Releases are signed with the laptop's debug key, `~/.android/debug.keystore` (SHA-256 95:2D:DB…),
as xrnwal and xrnhub are. Without `ANDROID_USER_HOME`, AGP 9 uses a different key, and the
install fails as an incompatible update. Use the release build day to day; R8 only shrinks there.
CI (`.github/workflows/ci.yml`) runs the unit tests and a debug build on every push to `main` and
every pull request.

`ui/Previews.kt` draws every screen from made-up data, dark and light, through Google's `android`
command; the screenshots above come from it.

The tests read made-up files in the watch's and the scale's own formats, from
`app/src/test/resources/sample` (written by `tools/make_samples.py`; its README says what each
holds). The private working repo also tests against real files from the owner's watch and scale,
which stay out of this public copy. New watch files can be copied from the archive the app keeps
on the phone (`/sdcard/Android/data/com.xern.xrnfit/files/watch-raw/`).

After installing on HyperOS, allow Autostart for xrnfit (Settings → Apps → xrnfit → Autostart, or
`adb shell cmd appops set com.xern.xrnfit 10008 allow`). An update sets it back to off, and without
it HyperOS refuses to restart the watch service and won't bind the notification listener.

## Limits

- One watch model: the Redmi Watch 5 Active, Xiaomi protocol version 2. Other Xiaomi watches may
  speak the same protocol but haven't been tried. Without the watch's auth key nothing connects,
  and a factory reset of the watch changes the key.
- One scale family: QN-protocol scales, which advertise as `QN-Scale`. Body composition needs
  sex, birthday and height in Me.
- No workouts, GPS or routes, and no data from other apps beyond what Health Connect holds.
- Call alerts on a real call, a whole day and night with the link in the background, and starting
  after a reboot haven't been tried yet ([docs/status.md](docs/status.md)).
- The watch's weather and some other requests go unanswered; it doesn't seem to mind.

## Server

None of its own. The data lives in xrnhub's `hub.sqlite` (table `health`), which the laptop's
`homeserver-check` already backs up.

## Coming from Google Fit, Mi Fitness and Renpho

xrnfit took over from Google Fit (steps and goals), Mi Fitness (the watch) and the Renpho app (the
scale) on 2026-11-15, and from Gadgetbridge, which ran the watch for a day in between, on
2026-11-16. Their look, redrawn in xrnfit's own code and artwork, with none of their names or logos:
- **Google Fit:** the steps-and-sleep rings, the row of daily goal rings, and the goal-line bars.
- **Mi Fitness:** the dark pages with a big title, the grid of metric cards with coloured badges and
  small charts, and the Health / Devices / Me tabs.
- **Renpho:** the weight gauge with its change figures, the BMI scale, and the body-fat bands.

What's different: everything stays on the phone and the owner's hub; one app does the watch, the
scale and the history; the step tiers (bronze, silver, gold) are xrnfit's own; and there are no
workouts, social features or firmware updates. The watch's auth key still has to come from Mi
Fitness once (from its log), and again after a factory reset of the watch.

Old history comes across with `tools/import_history.py`, which reads a Google Takeout zip (Fit's
"estimated steps", weighings with body fat, sleep sessions) and Renpho's CSV export (every weighing
with its body composition), and sends them to the hub with stable ids, so running it twice changes
nothing:

```sh
python3 tools/import_history.py --hub https://<server>/xrnhub --takeout takeout-….zip --renpho "RENPHO Health-….csv" --dry-run
```

It signs in from a netrc file (default `~/.config/xrnhub/netrc`). Leave out `--dry-run` to send.

## Credits

- The watch's protocol, its activity-file formats, and the notification and call handling are
  ported from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge)'s Xiaomi support
  (AGPL-3.0, commit 3c30da0), which is why xrnfit is AGPL-3.0. See `LICENSE`.
- The scale protocol is ported from [openScale](https://github.com/oliexdev/openScale)'s
  `QNHandler` (GPL-3.0-or-later; GPLv3 section 13 lets it combine with AGPL code).
- Body fat is the scale's own. For weighings without it, and for the rest of the body composition,
  the Renpho/QingNiu formulas are renpho-escs20m's (https://github.com/ronnnnnnnnnnnnn/renpho-escs20m,
  `body_metrics.py`, MIT), as openScale uses them (`RenphoBodyComposition`); the profile frame
  follows the same project's `build_user_profile_command`. Visceral fat is bodymiscale's rating
  (https://github.com/dckiller51/bodymiscale, GPL-3.0) and metabolic age the Mi Fit formula.
- MiSans by Xiaomi, used under the MiSans font licence (free for commercial use when the software
  notes that it uses MiSans). The font files (`app/src/main/res/font`) are not covered by this
  repository's licence. https://hyperos.mi.com/font/en/

## Docs

- [docs/feature-spec.md](docs/feature-spec.md): behaviour, screen by screen
- [docs/status.md](docs/status.md): what's tested, what isn't, what's still open
