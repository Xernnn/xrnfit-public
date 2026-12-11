# xrnfit: status

## 1.6.0 (build 35), 2026-12-09: master tier, going to a date, tier summaries (not released)

- **Master step tier** from three times the steps goal (`MASTER_TIMES`), the ladder's next
  half-goal rung after diamond's 2.5×: glossy black with a sheen, a light rim, and small four-point
  white sparks (`ui/Master.kt`), drawn still. On the hero ring, the week's rings, every steps bar,
  the day's half hours and the timeline; ticked like gold; its own line on the steps bars.
  `StepTierTest`.
- **Going to a date:** the title of every period chart opens a date picker; the page goes to the
  day, week, month, year or window that holds the date, with that day (a year: its month; weight:
  the nearest weighing) picked. `JumpTest`.
- **Tier summary** in place of "days on goal": the period's medal from its average day and what
  that day still needs for the next tier, each tier's days as a row of medals, the period before's
  in grey; a picked day and the Day tab show their medal and "1,840 to Gold"; the Health week
  card's corner shows its tiers as small medals. `TierTallyTest`.
- **Fixes from the round 5 and 7 review:** alarms go out as edits, deletions, then new alarms, so
  a full watch has room for a new one added with a deletion (`WatchSettingsTest`); "Added" is
  logged only when the watch answers, and the changes wait for the next connection unless every
  new alarm was answered; an update is counted as announced only once its notification could go
  out; a day with only a nap no longer gives regularity a 14:00 bedtime (`HistoryTest`).

## 1.5.0 (build 34), 2026-12-09: the watch's measuring, its alarms, and sleep regularity (not released)

- **Blood oxygen and stress measuring** on the Watch page (Monitoring): Blood oxygen Off, Sleep or
  All day as the watch offers them (a watch with Mi Fitness's plain switch gets one switch for all
  day), Stress all day on or off. Read on every connect (8/8, 8/14) and sent when picked (8/9,
  8/15), the rest of each setting as the watch reported it; the log says "SpO₂ all day · Set".
- **Alarms** on the Watch page: the watch's alarms with time, days and a switch; a tap edits time
  and days or deletes; Add alarm while it has room. Read on every connect (17/0); changes wait in
  xrnfit until the next connect and go as edits (17/2), new alarms (17/1) and deletions (17/4)
  (deletions before new alarms since round 8), then the list is read back. Only alarms taken off on the phone are deleted,
  an alarm deleted on the wrist isn't made again, and a new one already on the watch isn't made
  twice. The log says "Alarm 06:30 · Added".
- **Sleep regularity** on the Night tab: the spread of bedtimes and wake times over the last 7 and
  30 nights, "± 40m". `RegularityTest`.

Every byte xrnfit now sends for these, and the watch's answers, are pinned in `WatchSettingsTest`
against messages protoc built from Gadgetbridge's own xiaomi.proto. Not tried on the watch: whether
the Redmi Watch 5 Active answers 8/8, 8/14 and 17/0 at all (Gadgetbridge asks every Xiaomi watch),
which SpO2 screen it has (the mode choice or the plain switch), whether all-day SpO2 and stress
readings then fill the day on the hub, whether edits answer, and whether an alarm buzzes.

## 1.4.0 (build 33), 2026-12-04: the first picks from the owner's list (not released)

- **Heart-rate alerts:** the Watch page's Heart rate card has High alert (Off, 100–150 bpm) and Low
  alert (Off, 40, 45, 50 bpm). They were read and sent back unchanged before; now a pick goes out
  with the rest of the heart-rate setting, as Gadgetbridge's setHeartRateConfig builds it (fields 3,
  4 and 8), and the log says "High alert 120 bpm · Set". `WatchProtocolTest`, `HeartAlertsTest`.
- **Battery saver row** on Devices, beside Autostart, while `isIgnoringBatteryOptimizations` is
  false; Allow opens HyperOS's battery saver page for xrnfit. `BatterySaverTest`.
- **Current streak** beside the steps ring: days in a row on goal up to the day shown, today
  counting once it's on goal. `StreakTest`.

Not tried on the phone: whether the watch buzzes at the thresholds; whether HyperOS's battery saver
page opens from xrnfit, and whether the row ever shows (Android puts a companion app with
REQUEST_COMPANION_RUN_IN_BACKGROUND, as xrnfit is for the scale, on the battery allowlist itself).

## 1.3.5 (build 32), 2026-12-04: round 4, the library update (not released)

- **Libraries:** Compose BOM 2026.12.00 (Compose 1.13), core-ktx 1.19.1, lifecycle 2.11.1,
  activity-compose 1.13.0, coroutines 1.11.0, serialization 1.13.0, Kotlin 2.5.0, AGP 9.5.3,
  Gradle 9.9.3; BouncyCastle 1.87 (tests only). Health Connect's client stays at 1.1.0, its newest
  stable. compileSdk 37.2.
- **targetSdk 36, not 37.** Targeting 37 would make Android 17 ignore volume and ringer changes from
  a foreground service started in the background (boot, an update, the hourly job), so the watch's
  volume buttons and a call's Mute would do nothing. Everything 36 changes was checked: edge to edge,
  predictive back (BackHandler only), the portrait lock (ignored only on tablets), the scale's
  presence callback (onDeviceAppeared still comes on 16 and 17), foreground-service and alarm rules
  (unchanged past 35).
- **"Open on phone"** asks for `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS` on Android 16 and later,
  the mode for companion apps answering their device; 14 and 15 keep `ALLOWED`.

Not tried on the phone: every screen after the Compose update (the previews draw as before), and
on Android 16 "Open on phone" from the watch.

## 1.3.4 (build 31), 2026-12-03: round 3 of the 2026-12-02 review (not released)

- **The watch service killed with Autostart off** came back only when the app was opened. The hourly
  upload job now starts it when the watch is set up and the service isn't running in the job's
  process. Android 15 allows that from the background because xrnfit has a companion-device
  association (the scale) and REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND
  (`REASON_COMPANION_DEVICE_MANAGER` in ActiveServices; the association, not the scale nearby). A
  start that didn't hold, the service gone again at the next job, counts as a failed try: the next
  waits an hour, then two, then four, and after four the job leaves it until the app is opened
  (`Revival`, `WatchRevive`, `ReviveTest`). Each try is in the Watch page's history ("Link started
  again" or "Link start refused", "n of 4"). The round-2 alarm can't do this: its receiver lives in
  the service, so it dies with it.

Not tried on the phone: whether HyperOS runs the job at all for a killed app with Autostart off, and
whether it then lets the service start.

## 1.3.3 (build 30), 2026-12-03: round 2 of the 2026-12-02 review (not released)

- **The hourly round at night:** it waited on a coroutine's delay, which doesn't count deep sleep, so
  at night it came every 1.5 to 2.3 hours and the Health tab's dot turned amber. An inexact alarm
  that may ring while idle (no exact-alarm permission) now brings it; it's set so that even
  delivered as late as Android allows (75% of its lead) it rings by the hour, and set again for the
  rest when it comes early. The round keeps the phone awake until it's done (`hourAlarmIn`,
  `HourlyTest`).
- **Sync now or an unlock while the watch was away** no longer makes the connect fetch twice: a
  nudge from before a round is that round's (`fetchRounds`, `FetchRoundsTest`).
- **An upload asked for while one runs** no longer stops it (JobScheduler stops a running job when
  its id is scheduled again); the running one goes once more when it's done (`NowTurns`,
  `UploadTurnsTest`).
- **Two sleeps that start in the same hour** (a nap split by a short wake) are two records: a sleep's
  id is its bed minute (`xw-sleep-m<minute>`). A night the watch sends again, longer, has the same
  bedtime to the second, so it still replaces the first copy. Sleeps that began before the first run
  of this version keep their bed-hour id (`sleepIdsByMinuteFrom`, kept apart from the watch's
  settings so Forget watch doesn't move it), so nothing already written gets a second copy
  (`WatchRecords.sleepId`, `SleepIdsTest`).
- **Only apps I pick** (Watch page → Notifications, off at first): on, a new app stays off the watch
  until switched on, and is listed once it tries; turning it either way keeps every listed app's
  switch as it showed (`AppSwitches`, `PickedAppsTest`, `NoteAppsTest`).

Not tried on the phone: all of it. The alarm needs a night: the dot should stay green and the log's
"Synced" lines come about an hour apart.

## 1.3.2 (build 29), 2026-12-02: fixes from the 2026-12-02 review (on the phone through the hub, 2026-12-02)

- **Muted apps stay listed:** the Watch page lists the 12 apps that notified the watch last, then
  every app switched off, so a muted app can always be switched back on (`noteApps`, `NoteAppsTest`).
  Before, a muted app dropped off the page once 12 others had notified.
- **Stress:** an hour queued again, fuller, while the upload was sending it is no longer taken off
  unsent (`StressQueue.removeSent`, `StressQueueTest`).
- **Reconnecting:** the wait goes back to 2 s only after a link that held a minute; a watch that drops
  the link at once is tried after 2, 4, 8 s… up to 15 minutes, and xrnfit's own ACL_CONNECTED no
  longer resets it (`Backoff.linkEnded`, `BackoffTest`).
- **Retried watch files** are written oldest first, so a night's newer, longer copy is the one kept
  (`WatchWriterTest`).
- **Daylight saving:** the day's half hours and hours, the sleep shading and the "now" line go by the
  clock (`clockSlot`, `clockShare`, `DaylightSavingTest`); on the change days readings sat an hour off
  and in April the last hour fell off.
- **Notifications on the watch:** their numbers are kept behind one lock (`OnWatch`, `OnWatchTest`).

Not tried on the phone: all of it; muting an app and seeing it stay listed is the quickest check.

Tested: `./gradlew :app:testDebugUnitTest` (387 tests).

## 1.3.1 (build 28), 2026-12-02: advanced sleep monitoring (on the phone through the hub, 2026-12-02)

- **Advanced sleep on the Watch page:** the watch never sent REM (56 sleep files, 16 Nov to 1 Dec:
  stages 0, 1 and 2 only; the parser maps 3 to REM). Its heart-rate setting's advanced monitoring
  (field 5) was off as Mi Fitness left it, and xrnfit only passed it back. The switch sets it with
  the rest of the setting unchanged (`wantedHeartRate`, `WatchProtocolTest`). Whether REM then
  appears is for the next nights to show; it costs the watch some battery.
- The first build to reach the phone through the hub (1.3.0 went on by cable).

Tested: `./gradlew :app:testDebugUnitTest` (366 tests).

## 1.3.0 (build 27), 2026-12-02: updates over the hub, music on the watch (installed 2026-12-02 by cable)

The owner asked (2026-12-02) for updates without the cable and for the watch's music controls.
- **Updates without the cable:** the hub keeps xrnfit's releases (`GET api/xrnfit/update`, xrnhub
  branch `feat/xrnfit-update`), `scripts/release.py` publishes them, and the app checks hourly and
  on opening, downloads (resuming), checks size, SHA-256, package, build and signer, notifies once
  ("Update ready") and installs on a tap in Me → Update. The first opening after an update lands on
  Devices while Autostart is off (`AppModel.takeUpdated`). `UpdatesTest`, `scripts/test_release.py`.
- **Music on the watch:** the watch's music screen shows the phone's player (state, title, artist,
  position, duration, volume), pushed on changes (300 ms to settle, only real changes), and its
  buttons go to the player; volume moves one step towards what the watch asks. Ported from
  Gadgetbridge's `XiaomiMusicService` (`watch/Music.kt`, `WatchMusicTest`).
- **Frames reach the watch in order:** a frame took its sequence number under one lock and was
  written after it, so senders on different threads could put 6 on the wire before 5 (29 of 1,000
  in a test). One lock now covers numbering and writing (`WatchLinkTest`).
- **Diamond tier and the stages on the sleep clock** (asked for with 1.2.0, see below): their
  commits reached the 1.2.0 branch after PR #15 had merged, so `main` first gets them here. The
  phone has had them since 1.2.0 was installed from that branch.

Not tried on the phone yet: an update through the hub (needs 1.3.0 by cable first, then a newer
build published), the music screen with a real player, the watch's volume buttons.

Tested: `./gradlew :app:testDebugUnitTest` (365 tests; 333 at 1.2.0), `python3 -m unittest scripts/test_release.py` (13).

## 1.2.0 (build 26), 2026-12-02: naps (installed from its branch)

The owner asked (2026-12-01) for naps to count with the night, the night in focus with a touch to
see the nap, and the total when nothing is touched; and for steps to be the higher of the watch's
and the phone's.
- **Sleep, Night tab:** a day at a time. The clock draws the night and every nap, the middle reads
  their total, and chips under it name each ("Night", "Nap"). A tap on a chip or an arc shows that
  sleep alone (its time, stages, times, heart rate and blood oxygen); another tap goes back. The
  goal compares the day's total; the usual bedtime counts nights only.
- **Sleep clock:** each sleep's arc is drawn in its stages' colours (deep, light, REM, awake); a
  nap the watch sends without stages stays purple. (Merged with 1.3.0.)
- **Health tab:** the sleep card reads the day's total with the night's times, and the timeline
  shades naps too.
- **Diamond tier:** from two and a half times the steps goal (`DIAMOND_TIMES`), icy cyan, ticked
  like gold, with its own line on the steps bars. (Merged with 1.3.0.)
- **Steps (hub, 2026-12-01):** the hub counts each quarter hour from whichever of the watch and the
  phone's own step counter counted more, for steps, distance and active energy (xrnhub, branch
  `fix/steps-higher`); that morning's rule, the watch first and the phone only where the watch had
  nothing, lasted half a day. A day's sleep in `/days` keeps the night's bedtime and waking when it
  has a nap (same branch). xrnfit draws the hub's figures, so neither needs the app.
- **History importer:** signs in from the login keyring's copy in RAM by default.

Not tried on the phone yet: tapping an arc on the clock, and a real day with a nap.

Tested: `./gradlew :app:testDebugUnitTest` (333 tests). New: `HistoryTest` cases for a day's sleeps
and the clock's hit test. Previews "Sleep night" (with a nap) and "Sleep nap".

## 1.1.0 (build 25), 2026-11-27: fixes from the 2026-11-26 review, merged (PR #10), on the phone

- **Watch files are written until Health Connect takes them.** Each fetched file goes on a "not
  written yet" list (`watch-unwritten.txt`) as the archive keeps it, before the ack that deletes it
  on the watch, and comes off only once every record it gives is in Health Connect and its stress
  is queued. Every round retries the list once Health Connect would take every watch kind
  (`WatchWriter`, `WatchWriterTest`). Before, a refused write or the app stopped between the ack
  and the write lost those hours from Health Connect and the hub.
- **A watch file's chunks go in their place by index**, so a chunk sent twice or late no longer
  breaks the file's CRC (`Fetcher.Chunks`).
- **Device login.** The sign-in page takes an `xrndev_…` device login instead of the password; it's
  kept sealed and sent as `Authorization: Bearer`, never renewed. A 401 stops the uploads with one
  silent "Sign in again"; later rounds don't schedule uploads at all. A 403 to a device login says
  it doesn't reach the hub and isn't retried.
- **"Send all again" resumes:** each kind's cursor is kept after every page (`FullRead`), so a
  stopped job carries on instead of starting from day one.
- **The phone's own step counter** goes as source `phone`, not Health Connect's changing package
  names.
- **Deleting a weighing:** a tap in "All weighings" offers Delete, which takes it out of Health
  Connect (xrnfit's own) and off the hub (`POST /api/health` delete, through a queue file). Needs
  the hub to name each weighing's `id` in `/api/v1/health/weight` (hub-server, 2026-11-27).
- **Autostart:** Devices shows an Autostart row with Allow while HyperOS's switch reads off.
- **Watch link:** call alerts start as soon as the phone permission is granted; Sync now reaches
  for a watch that's away; an unpaired watch shows "Watch not paired" and waits; the watch's clock
  is set again on the hourly round after a daylight-saving change (next 2027-04-04).
- **Without the hub:** the pages show the hub's last answers, kept in the app's own files
  (`PageCache`, at most 200, cleared on signing out); today's figures only from today's answer.
- **Leftovers:** the Gadgetbridge sync fallback and its `<queries>` entry are gone;
  `BatteryLog.add` compiles under Kotlin 2.5.

Not tried on the phone yet: all of the above. In particular: Delete on a weighing, signing in with
a device login, the Autostart row, a call after granting the phone permission, unpairing the watch.

Tested: `./gradlew :app:testDebugUnitTest` (331 tests; 305 at 1.0.0). New: `WatchWriterTest`, `FullReadTest`,
`SignInTest`, `WeighingDeleteTest`, `OemAutostartTest`, `WatchClockTest`, `PageCacheTest`, and new cases in
`HubTest`, `RecordsTest`, `WatchLinkTest`, `UploadNoteTest`.

## 1.0.0 (build 24), 2026-11-26: merged (PR #9)

The version that says it has replaced Google Fit, Mi Fitness and Renpho and is used every day; no
change from 0.8.1 but the number. 0.8.1 (build 23, PR #8) was the new tiles: the xrnfit tile in
heart red with a smaller heart, xrnhub's in slate.

Checked from the hub's data (2026-11-26 review): over 4 days the longest upload gap was 2.3 h, all
11 nights since 2026-11-16 are there, and 6 of 11 weighings carry the scale's own body fat, so the
0.7.0 profile frame works. That closes "a day and a night with the link in the background".

## 0.8.0 (build 22), 2026-11-20: merged (PR #5), on the phone since 2026-11-20

The owner asked (2026-11-20) for the Health page's "Health / date · 2 min ago" lines to go, for
yesterday and last week to be seen as well as today, for silver and gold at 1.5× and 2× with a
tick on gold days only, and found the weight card and chart hard to read: which day is touched,
where it started, what the ticks mean, several points on one day, and the weight and body-fat
pages the same page. 0.8.0:
- **Health:** the tile, a day chooser (Today, Yesterday, then dates; arrows or a swipe) and a sync
  dot (green, amber after 90 minutes, grey without the watch; opens Devices). Every card, the ring,
  the week (Monday to Sunday, a ring picks its day, ‹ › go a week back) and the day's timeline
  follow the chosen day. No "↓4%" on the week card.
- **Step tiers:** silver from 1.5×, gold from 2×; ticks on gold days only. The steps bars draw the
  goal line in bronze and the silver and gold lines in theirs, those two when a bar reaches them.
- **Charts:** one value a day, spaced by date, full width, ticks for the stretch, "Today" on the
  axis, scales on the right; press or drag to read a day (guide, ring, label; the figure follows
  and returns on lift), tap to keep it. `DayLine` (ui/DayLine.kt), `pickSlot` and `DayAxis`
  (ui/Pick.kt); the pure parts in data/Charts.kt and data/Days.kt.
- **Line and range charts end today:** the last 7, 30, 90 or 365 days (a range chart's year: the
  twelve months to this one), ‹ › a whole window back, titled by their dates; so a line never ends
  halfway across its card. Bar charts (steps, distance, energy, sleep, the Health week) keep
  calendar weeks, Monday to Sunday ("This week", "Last week"; they were the last 7 days), and
  calendar months. Heart rate and sleep now step back through every tab too.
- **Weight and body fat are two pages.** Weight: gauge, chart, 7/30/90-day changes, pace, the
  window's lowest and highest, BMI. Body fat: the bands, body fat on its bands, fat and lean mass,
  the composition tiles with their trends. Both step through W, M, 3M, Y and All.

Not tried on the phone yet:
- The gestures: press-and-hold and sideways drags on every chart, with the page still scrolling
  up and down; a tap keeping a day; swiping the ring and the week; the dot opening Devices.
- The chosen day with real data: the hub's /days for a past week, the sleep doc for a past night,
  weighings as of a past day.

Tested: `./gradlew :app:testDebugUnitTest` (277 tests). New: `ChartsTest` (ticks for each stretch,
never a bare first and last date, gridlines, one value a day by last/mean/sum, a day's last
weighing, changes over days), `DaysTest` (day names, stepping never past today, Monday-to-Sunday
weeks and their names, windows that end today and fill the chart, the twelve months, their names,
when a weighing was, the sync dot), `StepTierTest` (1.5× and 2×,
gold-only ticks). Every screen rendered from `ui/Previews.kt`, with new previews for yesterday, a
week midway, a touched weight chart, a weight week, body fat (and touched), heart month, sleep week.

## 0.7.0 (build 21), 2026-11-19: merged (PR #4)

The owner found the Health tab odd, the weighing awkward, Devices and the watch page wordy, the
hub's two buttons confusing and Me repetitive (2026-11-19). 0.7.0:
- **Health:** the Trends card is gone; each card carries its last 7 days against the 4 weeks
  before, and distance and active energy have cards of their own. The steps ring has no
  active-minutes ring inside. Body fat opens its own page.
- **Step tiers** (blue, bronze at the goal, silver at twice it, gold at 2.5 times) on every steps
  ring and bar; the week's rings are ticked on days past the goal.
- **Weigh in** is a sheet over the page (step on, live, result with Save / Discard); nothing stays
  on Health afterwards.
- **Body fat is the scale's own:** the QN scale sends it (bytes 11–12 of the final frame) for the
  profile in the 0xA0 02 frame. openScale's handshake had sent its capture's profile (a man of 33,
  172 cm), so the scale's figure was never the owner's; xrnfit now sends the owner's. Weighings
  from before get the scale's algorithm from their impedance. The "match body fat" offset is gone.
- **Devices:** cards with picture, state, battery and last sync; no Sync or "Send all again"
  buttons (the latter is in the hub page's menu). The watch page is grouped (Battery, Heart rate,
  Notifications, Calls, Log, Device), with set-up and forget in its menu.
- **Me:** the name alone up top; goals steps, sleep and weight (the active-minutes, energy and
  bedtime settings went: nothing showed them); sex, birthday and height, each with a picker.

Not tried on the phone yet:
- **The owner's profile in the 0xA0 02 frame.** Only the byte values change from the frame the
  scale already accepts (sex, age, height in mm); renpho-escs20m sends the same fields to live
  scales. Check after installing that a weighing's body fat looks right (the hub keeps it as
  `body.fat` on source `xrnfit-scale`) and that the scale still weighs.
- The sheet on the phone: opening it from Health and Devices, stepping on with the app open, a
  held weighing opening it, and leaving the app mid-result (the notification should ask).
- The birthday picker.

Version 0.6.1 (build 16), 2026-11-17, on branch `redesign`, built; 0.6.0 (build 15) is on the
owner's phone (Redmi Note 14, Android 15, HyperOS 2). xrnfit is the watch's
companion now; Gadgetbridge was uninstalled on 2026-11-16.

0.6.0 gives every measure its own history, because the owner found 0.5.1 still thin: SpO2 and
stress pages (Day to Year, by level, asleep against awake), distance and active-energy pages, an
All tab back to 2019 with records, Year tabs for heart rate and sleep, charts read with a finger,
and on the Health tab "Today by the half hour" (four measures on one time axis) and Trends (last
7 days against the 4 weeks before).

0.5.0 is the redesign the owner picked on the design canvas (page "Your picks"), and it keeps the
watch's distance, active energy, blood oxygen and stress, which the hub takes since xrnhub PRs #11–#14.

## Tested and working

On the JVM, `./gradlew :app:testDebugUnitTest` (331 tests at 1.1.0, 305 at 1.0.0, 277 at
0.8.0, 252 at 0.7.0):
- **Body fat** (`BodyTest`, `QnTest`, `WeighInTest`): the formula gives the scale's own figure for
  the capture's profile and renpho-escs20m's goldens from live scales; the rest of the panel
  matches its golden M43-1; the scale's figure is read from the final frame only with a profile
  sent, and kept as sent; weighings from before still read; the profile frame's bytes.
- **Step tiers** (`StepTierTest`): the boundaries (1×, 1.5×, 2×), an odd goal, no steps, gold-only ticks, half hours by the day so far.
- **Charts and days** (`ChartsTest`, `DaysTest`): ticks per stretch, gridlines, one value a day, changes over days; the day chooser, weeks, periods and their names, the sync dot.
- **The sheet** (`WhoseTest`, `WeighInTest`, `RecordsTest`): a weighing waits for Save or Discard
  while the sheet is on screen; the result's figures; body fat sent as `body.fat`, left off when
  the hub would refuse it; age from the birthday.
- **History** (`HistoryTest`, 16): half-hour spreads, months merged from days, SpO2 and stress
  tiers, asleep against awake, calendar-year requests for All, records and runs on the goal,
  monthly means, the 7-against-28-day trend, weight against four weeks before, shares adding to 100.
- **Figures the screens work out** (`InsightsTest`, 14): ring laps, active minutes, walks, half
  hours, the usual steps by this time, heart-rate zones, the sleep score, usual bedtime across
  midnight, weight pace, body type, battery days left.
- **The watch's new data** (`WatchExtrasTest`, `WatchRecordsTest`, `RecordsTest`): distance and
  active energy per minute, blood oxygen per reading, stress per file and hour without the watch's
  zeros, each in the hub's shape and ranges.
- **Watch protocol** (`WatchProtocolTest`, 24): the commands' bytes against Gadgetbridge's, the
  session start frame, CRC-16/ARC, V1 and V2 framing, the send window against Gadgetbridge's
  Redmi Watch 6 ack/NACK captures, HKDF against RFC 5869, AES-CCM against BouncyCastle, and the
  handshake against a fake watch built on BouncyCastle.
- **Watch sessions** (`WatchLinkTest`, 5): whole sessions over streams against a pretend watch:
  auth then encrypted traffic, a wrong key, a lost frame resent, a file in chunks, a link going away.
- **Activity files** (`watch.activity.*`): made-up files in the watch's own formats
  (`src/test/resources/sample`, written by `tools/make_samples.py`, see its README): per-minute
  details, the summary's slots, spot checks, and a night written in two files. In the private
  working repo, `com.xern.xrnfit.real` runs the same checks on the owner's real files
  (`src/test/resources/real`): the details give exactly the steps and heart rates Gadgetbridge
  sent the hub, the summary its resting heart rate, and the first real night (`RealNightTest`)
  what Gadgetbridge showed.
- **Records** (`WatchRecordsTest`, 5): steps per minute, heart rate per hour of each file, resting
  heart rate, stable ids so a re-fetched file replaces its records, a night without stage data
  written without stages.
- **Notifications** (`WatchNotificationsTest`, 6) and **icons** (`WatchIconTest`, 4).
- **Scale** (`QnTest`, on a made-up weighing; `real.RealScaleTest` on the captured one),
  **upload records** (`RecordsTest`, 9), **hub client** (`HubTest`, 13), **hub answers**
  (`DocsTest`, 4), **manifest** (`ManifestTest`, 6), body composition and shapes.

## On the phone

- **0.5.1, 2026-11-17:**
  - The new Health Connect kinds are allowed.
  - The archive re-read wrote 1,258 records from 5 files.
  - The hub now has the watch's distance, active energy, SpO2 and stress.
  - The first upload after the re-read failed with a non-400 hub error or a timeout. The
    upload job's retry 5 minutes later sent everything.
  - **Installing reset HyperOS Autostart** to "ignore" both times. Set it again after every
    install (`cmd appops set com.xern.xrnfit 10008 allow`).

- **Watch, 2026-11-16:** protocol version 2; auth with the key from Mi Fitness's log; firmware
  2.2.110 (model M2351W1). Fetches all waiting files in under a second, archives and acks them.
  The night of 15–16 November on the hub is identical from xrnfit and from Gadgetbridge (the same
  times, minutes and stages). Heart rate every 10 minutes set from the Watch page (the watch
  had 30, left from Mi Fitness). Notifications show on the watch with the app's icon.
- **Scale, 0.2.1:** stepping on it with xrnfit closed weighs and uploads the weight and impedance.
  Pairing needs Location on once.
- **Lessons:**
  - **HyperOS Autostart** must be on for xrnfit (`cmd appops set com.xern.xrnfit 10008 allow`, or
    Settings → Apps → xrnfit → Autostart). Without it HyperOS refuses to start the watch service
    after an update and won't bind the notification listener ("Reject service" in the log).
  - **The watch waits for each file's ack** before it sends the next; a "keep files on the watch"
    mode stalls after the first file (Gadgetbridge warns the same).
  - **The watch asks for music state every second** while its music screen is open; xrnfit
    answers with the phone's player (since 1.3.0; "nothing playing" before).

## Not tested

- **0.6.0 on the phone, 2026-11-17:** the Health tab, its half-hour timeline (dragging reads all
  four rows at one time), Trends, and the SpO2 and stress Day pages work with real data. Found
  there: a nap after the night hid the night on the day charts; fixed in 0.6.1.
  Not yet looked at on the phone: the Week, Month, Year and All tabs. With real data, heart rate, SpO2, stress, distance and energy have only had
  days since 15 November, so their Month and Year tabs are mostly empty until history builds up.
  Steps' All tab should show 2019 onwards.

- **0.5.x screens with real data:** only the Weight page has been seen on the phone so far.

- **Call alerts** on a real incoming call: the alert, Reject and Mute.
- Starting after a reboot (a day and a night in the background is closed, above).
- "Open on phone" from the watch.

## Still open

- **Android 16:** the scale keeps `onDeviceAppeared`, which 16 and 17 still send beside
  `onDevicePresenceEvent`. The phone runs 15.
- **Android 17 (targetSdk 37):** needs the watch's volume and Mute to work from a service started
  in the background, which Android 17 refuses for apps targeting it.
- **Stored scale records (0x23):** not used; the one captured didn't decode plausibly.
- The watch's weather (10/3) and other requests go unanswered; it doesn't seem to mind.
