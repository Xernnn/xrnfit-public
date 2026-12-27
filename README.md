<p align="center"><img src="docs/icon.svg" width="72" alt=""></p>
<h1 align="center">xrnfit</h1>

> This public repo is published from a private working repo, and its history starts here.

xrnfit keeps steps, heart rate, sleep, blood oxygen, stress and weight on the phone and the
owner's own server, with no vendor cloud holding any of it. It is the Redmi Watch 5 Active's
companion itself: it keeps the watch connected over Bluetooth, fetches its activity files, and
shows the phone's notifications and calls on it. It reads a QN-Scale body-composition scale over
Bluetooth Low Energy too. Records go to Health Connect and to the owner's xrnhub on the home
server, where they join the personal API. Kotlin and Jetpack Compose, Android 14 or later.
AGPL-3.0, because the watch code is ported from Gadgetbridge.

Its look borrows from the three apps it replaced, in its own code and artwork; the comparison is
[at the end](#coming-from-google-fit-mi-fitness-and-renpho).

## Screenshots

Drawn from made-up data with `android preview render` (`ui/Previews.kt`), at phone size.

| Health | Health, further down | Steps |
| --- | --- | --- |
| ![Health: the day's steps ring with its streak, the week's rings and medals, and a card per measure](docs/screenshots/health.png) | ![Health: blood oxygen, stress, weight and body-fat cards, and the day by the half hour](docs/screenshots/health-cards.png) | ![Steps by week, bars in their tier colours against the goal lines, and the week's medal with each tier's days](docs/screenshots/steps.png) |
| The day's steps against the goal, the week as rings, a card per measure. | SpO₂, stress, weight and body fat, then the day by the half hour. | A week's bars in their tier colours, against the goal's and the tiers' lines, and the week's medals. |

| Heart rate | Sleep | Blood oxygen |
| --- | --- | --- |
| ![Heart rate for a day, one half hour read with a finger](docs/screenshots/heart.png) | ![A night's sleep: the clock, the stages and their shares](docs/screenshots/sleep.png) | ![Blood oxygen for a day](docs/screenshots/blood-oxygen.png) |
| A day by the half hour, read with a finger; zones and the resting trend below. | A night and any nap on a 24-hour clock, its stages, and their shares. | A day's readings, asleep against awake, and by level. |

| Weight | Body fat | Weigh in |
| --- | --- | --- |
| ![Weight: the gauge to the goal and three months of weighings](docs/screenshots/weight.png) | ![Body fat on its bands, with fat and lean mass](docs/screenshots/body-fat.png) | ![The weigh-in sheet with a result to save or discard](docs/screenshots/weigh-in.png) |
| The gauge to the goal, the pace, and the last 90 days. | The scale's body fat on its bands, and fat and lean mass. | The sheet after stepping on the scale: Save or Discard. |

| Devices | Watch | Me |
| --- | --- | --- |
| ![Devices: the watch, the scale, the hub and Health Connect](docs/screenshots/devices.png) | ![The watch's page: battery, days left, last sync and its own steps, its faces, and rows for the rest](docs/screenshots/watch.png) | ![Me: goals for steps, calories, sleep and weight, sex, birthday and height, and what the hub holds](docs/screenshots/me.png) |
| The watch, the scale, the hub and Health Connect, each with its state. | Its battery and steps, its faces, and a row for each of its settings. | Goals, and the profile the scale's body fat needs. |

| Faces | Widgets | A year |
| --- | --- | --- |
| ![Faces: eight watch faces of xrnfit's own, the one on the watch ringed](docs/screenshots/faces.png) | ![Four widgets: the steps ring, the count with the week's bars, the ring with the week's bars, and the count with the week's rings](docs/screenshots/widgets.png) | ![A year's recap: its steps, days by colour, best day and month, and longest runs](docs/screenshots/recap.png) |
| xrnfit's own faces for the watch, coloured by the day's steps. | The four on the home screen, here in dark mode. | The Year tab's recap of a year of steps. |

## What it does

- **Health.** The xrnfit tile up top, a dot for the watch's sync (green, amber after 90 minutes,
  grey when it's away), and a day chooser: Today, Yesterday, then each day before, by the arrows
  or a swipe. The day's steps ring against the goal, laps and all, what it still needs for the
  next tier ("1,840 to" and that tier's medal; tiers are shown by colour, never named), with the streak of days on goal beside it. Its week, Monday to
  Sunday, as rings with each tier's days as small medals, a tap on one picking that day, the arrows
  going a week back. A card each for heart rate
  (hour by hour), sleep (by stage), distance and active energy (the week as bars), blood oxygen,
  stress, weight (its last 30 days, a point a day) and body fat, all for the day chosen; each shows
  the last 7 days against the 4 weeks before, and opens its page. Then the day by the half hour.
- **Step tiers.** A day's steps are blue short of the goal, bronze past it, silver at one and a half
  times it, gold at twice it, diamond at two and a half times it and master at three times it
  (garnet), shown by colour only, on every ring and bar: the hero ring (with a rim from the goal on
  and dots, then stars, round it the higher the day), the week's rings (an outer ring filling from
  the goal to three times it), the steps bars on every tab, and each half hour of a day by the steps
  so far. Gold, diamond and master bars are ticked. The day chooser drops down the month as rings. The steps bars draw the silver, gold, diamond and master lines beside the
  goal's when a bar reaches them. The Steps Week, Month, Year and All tabs show the period's own
  medal (from its average day, with what that day still needs for the next tier), each tier's days
  as a row of medals, and the period before's medal and counts in grey, then a streak a colour,
  the five side by side (the run of days at it or higher now, and the longest). Year and All show the year as a colour
  calendar, a dot a day; the Year tab opens that year's recap (its steps, average day against the
  year before, days by colour, best day and month, and the longest runs).
- **Widgets.** Four on the home screen, drawn as the app draws its rings and moving with each upload:
  today's ring, or its count with the week's bars (small), and the ring with the week's bars or the
  count with the week's rings (wide).
- **Records.** A notification, on the phone and the watch, when a day reaches a new colour, enters
  the top 10 or beats the best day, figures only and with the day's medal; Sunday evening the
  week's medals and best day, and on New Year's Eve the year. The watch's own steps goal follows
  the next colour, so its step ring and goal buzz count toward it.
- **Charts.** Every chart longer than a day shows one value a day (a weighing day's last weighing,
  a day's mean and range of heart rate, SpO₂ and stress, a day's total), spaced by date, across the
  card's width, with ticks that suit the stretch (weekdays and dates, the 1st/8th/15th/22nd/29th,
  months, years) and "Today" where today is. Line and range charts end today (the last 7, 30, 90
  or 365 days, or the twelve months to this one), so they always fill their card; bar charts keep
  calendar weeks and months, the days still to come as empty slots. Pressing or dragging reads a
  day: a guide, the point, its date and value, and the figure above follows the finger; a tap
  keeps it.
- **Detail pages**, each stepping back by its period with ‹ ›, or straight to any date from a
  picker on the period's title: the day, week, month or year holding it, with that day picked:
  - **Steps:** by week (Monday to Sunday), month, year or all against the goal.
  - **Heart rate:** a day, or each day's range and resting rate over the last 7 or 30 days or the
    twelve months, and the resting trend.
  - **Sleep:** a day's night and naps on a 24-hour clock, each drawn in its stages' colours, with the
    time asleep in all of them (a tap on one shows its own), the night's stages as a hypnogram with
    their shares, and how regular bedtimes and wake times have been over the last 7 and 30 nights
    ("± 40m", the spread either side of the usual); or nights stacked by stage.
  - **Weight:** the gauge with the goal, what's left and the weeks to it at this pace; the weight
    over the last 7, 30, 90 or 365 days, or all; the change over 7, 30 and 90 days, the pace a
    week, the window's lowest and highest; BMI on its bands; every weighing, each of which a tap
    can delete (a guest's saved as yours): from the hub, and from Health Connect when xrnfit wrote
    it there.
  - **Body fat:** the latest on its Low / Standard / High bands with fat and lean mass; body fat
    over the period on its bands; fat mass and lean mass, each on its own scale; muscle, water,
    visceral fat, protein, bone and metabolic age, each with its band and its trend; the body type
    and all 12 measures. Body composition needs your height, birthday and sex, set in Me.

  They read from the hub, so imported years show too. The hub's last answers are kept in the app's
  own files, so the pages show the last figures while the hub can't be reached.
- **Devices.** The watch, the scale and the hub as cards (picture, name, state, battery, last
  sync), and Health Connect access. The watch's page: battery, days left, the last
  sync and its own steps, Sync now, its faces, then a row for each of the rest: health monitoring,
  which has the heart-rate interval (Off, Smart, 1, 10 or 30 minutes), advanced sleep
  monitoring (the watch tells REM apart only with it on), the high and low heart-rate alerts that
  make the watch buzz (Off, 100 to 150 bpm; Off, 40 to 50 bpm), blood oxygen measuring (off, in
  sleep or all day) and all-day stress measuring, the watch's alarms (time, days, on or off; up to
  the ten it holds; xrnclk, the clock app, can have its own ring there too), its faces (each with its picture: the one showing large, a tap shows or deletes
  another, Add puts a face file on it; eight faces of xrnfit's own come with the app, in a
  gallery (All) where a tap puts one on and shows it, coloured by the day's steps and showing
  xrnfit's count, which goes to the watch with the weather: docs/watch-faces.md), the
  weather at a place picked by name (from the hub, which has it from Open-Meteo), Get up (Off, or
  30 to 90 minutes; 50 at first) and the calendars it stays quiet during,
  the watch's own menu (each entry shown or taken out, and dragged into place), notifications
  (on or off; "Only apps I pick", off at first, after which a new app stays off the watch until
  switched on; then app by app with today's count, every app switched the other way from a new one
  staying listed so it can be switched back; a tap on an app opens the kinds of its notifications
  seen so far, each with a switch) and call alerts. Device has the week's battery line, the firmware, a log and
  Set up again; Forget watch is at the page's foot. The hub's page: where it is, the last send, and today's
  records by kind; "Send all again" is in its menu, for mending the hub. Sending is automatic.
- **Setting up the watch.** Pair it in Android's Bluetooth settings first. The set-up card on the
  watch's page lists the bonded watches; pick one and give its auth key (32 hex digits, from the
  watch's old vendor app, see below). The key is kept sealed with an Android Keystore key.
- **Me.** Goals for steps, calories (the watch's ring; what walking the steps goal burns, unless set), sleep and weight. Sex, birthday and height, which the scale needs for
  its body fat. Each row opens a picker. **Update** installs a new build from the hub on a tap (see
  "Updates" below).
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
  after each round with the watch and after each weighing; one asked for while another runs goes
  after it. A deleted record is deleted on the hub too. The watch's stress, which Health Connect has
  no type for, waits in a small queue in the app and goes straight to the hub.
- **Removing a wrong sleep.** A night or nap the watch made up goes with Remove night or Remove nap
  in the Sleep page's ⋮ menu, after a question, with ten seconds to undo it. It goes from the hub
  and from Health Connect, and doesn't come back when the watch sends the file again, everything is
  sent again, or the app is reinstalled. A night that only began like it (30 minutes or more longer)
  is kept.
- **The watch.** A foreground service keeps it connected over Bluetooth and reconnects after a
  drop, waiting longer each time up to 15 minutes while the watch is away (a link that drops within
  a minute of connecting doesn't start the wait over), and trying at once on unlock, on Sync now,
  when Bluetooth comes on, or when the watch reaches for the phone. A watch
  unpaired in Android's settings shows "Watch not paired" and waits. On each connect it sets the
  watch's clock and sends the owner's profile; the clock is set again after a daylight-saving
  change. It fetches the watch's activity files on connect, hourly (by an alarm, so the hour holds
  while the phone sleeps), on unlock and on Sync (one asked for while the watch was away is the
  connect's round), keeps each file before acknowledging it (the watch deletes it then), and writes
  steps, distance, active energy, heart rate, resting heart rate, blood oxygen and sleep to Health
  Connect, from where they go to the hub. A file fetched again replaces its own records rather than
  adding to them: a night sent again, longer, keeps its bedtime and so its record, while two sleeps
  that start in the same hour are two records (by the bed minute; one written before that change
  keeps its bed-hour id). A file Health Connect doesn't take whole (refused, a kind not allowed, or the app stopped before the
  write) stays on a "not written yet" list, kept before the acknowledgement, and is written again
  on later rounds until it is. A file that fails to arrive whole three rounds in a row is kept as
  `.bad` and acknowledged, so the newer ones still come.
- **Notifications and calls on the watch.** Notifications use Gadgetbridge's default rules (no
  ongoing, silent, media or summary ones, none while the phone's screen is on); dismissing works
  both ways. A ringing phone shows the caller; the watch can reject the call or mute it.
- **Find phone** on the watch rings the phone with its alarm sound, on silent too, at the alarm
  volume's loudest (put back after). A tap on its notification or the watch's own stop ends it, else
  a minute does.
- **Find watch**, in the watch page's ⋮ menu while it's connected, makes the watch buzz until Stop
  there or on the watch.
- **The watch's battery.** One notification in the evening when it won't last to 8:00 at the rate it
  falls, with when it runs out, and one when it's full on the charger.
- **Get up.** After 50 minutes without a walk (20 steps within a minute or two; the phone's count or
  the watch's) the watch buzzes with "Get up" and the minutes sat. Only from 9:00 to 21:00, with the
  watch worn and its wearer awake, and not in Do Not Disturb, a call, or a timed event of a
  calendar picked under Quiet during, nor within five minutes of one (until any is picked, the
  calendars named like work or study). It asks the watch for its minutes first, so a walk
  without the phone counts, and anything it can't find out is no buzz. It goes off the watch once
  xrnfit sees a walk.
- **Music on the watch.** The watch's music screen shows what the phone is playing (title, artist,
  position, playing or paused) and its play, pause, previous, next and volume buttons control the
  phone's player, read through the notification listener's media access (no other permission).

## Sync

Everything goes to xrnhub's `POST /api/health` (xrnhub `docs/api.md`, "Sending health records") and
is read back from `/api/v1/health/*`.

- **Sign-in:** a device login (`xrndev_…`, made on the server with `xrn-device add phone-xrnfit
  --services xrnhub`, home-server `docs/device-tokens.md`), pasted once into the sign-in page's
  Device login field, kept sealed with an Android Keystore key and sent as `Authorization: Bearer`
  on every request; or the shared sync login, traded once for xrnhub's 30-day session cookie, which
  is renewed while the app is in use. The password is never stored.
- **Signed out:** when the hub refuses the sign-in (401), uploads stop and one silent notification
  says "Sign in again"; nothing is tried until the next sign-in. A device login the hub answers
  with 403 was made for other services: the Hub card says so, and it isn't retried.
- **Resuming:** Health Connect's changes token only moves on after the hub has answered, so a
  failed upload sends the same records again. The hub replaces records by id, so that's harmless.
  Sending everything ("Send all again", a newly allowed kind, an expired token) keeps where each
  kind has got to after every page, so a job that's stopped goes on from there next time.
- **A record the hub refuses:** it is found by halving the batch and skipped, so it can't hold up
  the rest.
- **Offline weighings:** a weighing taken offline waits in a file until the hub has it.

The watch's records arrive as source `xrnfit-watch` (`gadgetbridge` before 2026-11-16), the
scale's as `xrnfit-scale`, and the phone's own step counter's as `phone` (until 2026-11-27 under
Health Connect's package names for it, cut to 60 characters, which changed with its updates). The
hub counts one source per day for imported history, so it and live data never add up twice. Since
1 Dec 2026 steps, distance and active energy count each quarter hour from whichever of the watch and
the phone counted more (a day the watch stayed in the drawer is the phone's).

## Build and test

```sh
./gradlew :app:testDebugUnitTest      # the JVM tests (below)
python3 -m unittest tools/test_import_history.py   # the history importer, on made-up exports
python3 -m unittest tools/test_make_samples.py     # the made-up test files are what tools/make_samples.py writes
python3 -m unittest tools/watchface/test_make_faces.py   # xrnfit's watch faces (needs Pillow; docs/watch-faces.md)
ANDROID_USER_HOME=$HOME/.android ./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
python3 scripts/release.py --check   # everything a release checks, short of publishing
python3 -m unittest scripts/test_release.py
android preview render "?:app" --fqn=com.xern.xrnfit.ui.PreviewsKt.HealthDarkPreview   # one screen from made-up data, no phone
```

The JVM tests cover the watch protocol and whole sessions against a pretend watch, the watch's
activity files, the scale protocol, body fat, step tiers, charts and days, upload records, the hub
client and the manifest.

Releases are signed with the laptop's debug key, `~/.android/debug.keystore` (SHA-256 95:2D:DB…),
as xrnwal and xrnhub are. Without `ANDROID_USER_HOME`, AGP 9 uses a different key, and the
install fails as an incompatible update. Use the release build day to day; R8 only shrinks there.
The app compiles against Android 37.2 (`platforms;android-37.2` in the SDK) and targets
Android 16 (API 36); docs/status.md says why not 17 yet.
CI (`.github/workflows/ci.yml`) runs the unit tests and a debug build once per pull request, a newer
push cancelling the older run; on `main` it runs by hand ("Run workflow").

### Updates

Since 1.3.0 the phone updates without the cable. `python3 scripts/release.py`, from `main` with a
clean tree and a bumped `versionCode`, builds the release, checks its signer and permissions, and
publishes the APK and `app.json` to the hub (`<hub data>/update/xrnfit/`, read from
`~/.config/xrnfit/release.json`, never in the repo). The app looks for it hourly and when it opens
(`GET api/xrnfit/update` on the hub), downloads and checks it (size, SHA-256, package, build, the
installed app's signer), says "Update ready", and hands it to Android's installer on a tap in Me.
The first opening after an update goes to Devices while HyperOS's Autostart is off. A build without
this, such as 1.2.0, still needs one install by cable.

`ui/Previews.kt` draws every screen from made-up data, dark and light, through Google's `android`
command; the screenshots above come from it.

The tests read made-up files in the watch's and the scale's own formats, from
`app/src/test/resources/sample` (written by `tools/make_samples.py`; its README says what each
holds). The private working repo also tests against real files from the owner's watch and scale,
which stay out of this public copy. New watch files can be copied from the archive the app keeps
on the phone (`/sdcard/Android/data/com.xern.xrnfit/files/watch-raw/`).

After installing on HyperOS, allow Autostart for xrnfit (Settings → Apps → xrnfit → Autostart, or
`adb shell cmd appops set com.xern.xrnfit 10008 allow`). An update sets it back to off, and without
it HyperOS refuses to restart the watch service and won't bind the notification listener. While
it's off, the Devices tab shows an Autostart row whose Allow opens HyperOS's page for it. Set
HyperOS's battery saver for xrnfit to "No restrictions" too: while Android saves battery on xrnfit,
Devices shows a Battery saver row whose Allow opens that page. If
HyperOS kills the watch service, the hourly upload job, when HyperOS lets it run, starts the service
again (Android allows a foreground service from the background here because of the scale's
companion pairing). Four starts in a row that don't hold, an hour, two and four apart, and it
waits until the app is opened; the watch's log (Watch page, Device, Log) shows each one.

## Limits

- One watch model: the Redmi Watch 5 Active, Xiaomi protocol version 2. Other Xiaomi watches may
  speak the same protocol but haven't been tried. Without the watch's auth key nothing connects,
  and a factory reset of the watch changes the key.
- One scale family: QN-protocol scales, which advertise as `QN-Scale`. Body composition needs
  sex, birthday and height in Me.
- No workouts, GPS or routes, and no data from other apps beyond what Health Connect holds.
- Call alerts on a real call and starting after a reboot haven't been tried yet
  ([docs/status.md](docs/status.md)). A day and a night with the link in the background is checked.
- Some of the watch's own requests go unanswered; it doesn't seem to mind.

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
scale and the history; the step tiers (bronze, silver, gold, diamond, master) are xrnfit's own; and there are no
workouts, social features or firmware updates. The watch's auth key still has to come from Mi
Fitness once (from its log), and again after a factory reset of the watch.

Old history comes across with `tools/import_history.py`, which reads a Google Takeout zip (Fit's
"estimated steps", weighings with body fat, sleep sessions) and Renpho's CSV export (every weighing
with its body composition), and sends them to the hub with stable ids, so running it twice changes
nothing:

```sh
python3 tools/import_history.py --hub https://<server>/xrnhub --takeout takeout-….zip --renpho "RENPHO Health-….csv" --dry-run
```

It signs in from a netrc file (`--netrc`; by default the login keyring's copy in RAM). Leave out `--dry-run` to send.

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
- The weather, and the day's count for the faces with it, go to the watch with the messages of
  Gadgetbridge's XiaomiWeatherService and wear_weather.proto.
- Watch faces are put on the watch as Gadgetbridge's XiaomiWatchfaceService does (same commit),
  one part at a time as Gadgetbridge PR 7456 found the watch needs. xrnfit's own faces are compiled
  by EasyFace's command-line compiler (m0tral/EasyFace), which is not part of this repository.
- MiSans by Xiaomi, used under the MiSans font licence (free for commercial use when the software
  notes that it uses MiSans). The font files (`app/src/main/res/font`) are not covered by this
  repository's licence. https://hyperos.mi.com/font/en/
- The phone app's numbers are a font of their own, `xrn_hand.ttf`, drawn for the xrn apps; MiSans
  itself is unchanged.

## Docs

- [docs/feature-spec.md](docs/feature-spec.md): behaviour, screen by screen
- [docs/status.md](docs/status.md): what's tested, what isn't, what's still open
- [docs/watch-faces.md](docs/watch-faces.md): putting faces on the watch, and making xrnfit's own
