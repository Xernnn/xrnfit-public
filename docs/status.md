# xrnfit: status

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

On the JVM, `./gradlew :app:testDebugUnitTest` (277 tests since 0.8.0; 252 at 0.7.0):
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
    answers "nothing playing".

## Not tested

- **0.6.0 on the phone, 2026-11-17:** the Health tab, its half-hour timeline (dragging reads all
  four rows at one time), Trends, and the SpO2 and stress Day pages work with real data. Found
  there: a nap after the night hid the night on the day charts; fixed in 0.6.1.
  Not yet looked at on the phone: the Week, Month, Year and All tabs. With real data, heart rate, SpO2, stress, distance and energy have only had
  days since 15 November, so their Month and Year tabs are mostly empty until history builds up.
  Steps' All tab should show 2019 onwards.

- **0.5.x screens with real data:** only the Weight page has been seen on the phone so far.

- **Call alerts** on a real incoming call: the alert, Reject and Mute.
- A day and a night with the link in the background: reconnecting after the watch was out of
  reach, and starting after a reboot.
- "Open on phone" from the watch.

## Still open

- **Android 16:** `CompanionDeviceService.onDevicePresenceEvent`. The phone runs 15.
- **Stored scale records (0x23):** not used; the one captured didn't decode plausibly.
- The watch's weather (10/3) and other requests go unanswered; it doesn't seem to mind.
