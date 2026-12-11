# xrnfit: feature spec

xrnfit replaces Google Fit, Mi Fitness and the Renpho app for the owner, on their Android phone
(Redmi Note 14, Android 15). The watch is a Redmi Watch 5 Active, which xrnfit has run itself since
2026-11-16 (Gadgetbridge did before); the scale is a Renpho that advertises as `QN-Scale`. The goal is that no vendor holds the health data: it lives
on the phone (Health Connect) and on the owner's xrnhub.

## Terms

- **Hub**: the owner's xrnhub on the home server. It stores health records and serves them in the personal API.
- **Source**: who wrote a record: `xrnfit-watch` (the watch; `gadgetbridge` before 2026-11-16), `xrnfit-scale`, `phone` (the phone's own step counter), or an import.
- **Weighing**: one stable reading from the scale: weight in kg and, when the scale measured it, impedance in ohms.

## Day one (must have)

1. Steps, heart rate, resting heart rate and sleep with stages, from the watch via Health Connect
   (Gadgetbridge's until 2026-11-16, xrnfit's own link since), uploaded to the hub.
2. The scale's weighings, read directly, saved to Health Connect and the hub, without opening the app.
3. Today and History screens reading the hub.
4. Nothing in Android's cloud backup. No location permission, no analytics, no server but the hub.

## Later (agreed, not now)

- History importer: done as `tools/import_history.py`, for the Google Takeout Fit export and
  Renpho's CSV. The Mi Fitness export was skipped by choice.

## Out of scope

- Talking to the watch directly was out of scope until 2026-11-16, when the owner asked for one app
  instead of two: xrnfit now runs the watch itself, with Gadgetbridge's Xiaomi code ported.
- Workouts and GPS. OpenTracks does those without a network.

## Look

The three apps it replaces set the look:
- **Google Fit:** the two rings with big coloured figures, the week of goal rings, and the bars with a dashed goal line and ticks.
- **Mi Fitness:** dark pages with a big light title, the two-column metric cards with round coloured badges and mini charts, and the Health / Devices / Me tabs.
- **Renpho:** the weight gauge with its three change figures, and tinted cards.

Their names, logos and artwork stay out of the app. Reference screenshots were taken from the
owner's phone on 2026-11-15. Every screen has a preview with made-up data (`ui/Previews.kt`,
`android preview render "?:app" --fqn=…`).

## Health (0.8.0)

- **Top bar:** the xrnfit tile where the name was (no "Health" title, no date line). In the middle
  the day chooser: `‹ Today ›`, then "Yesterday", then "Tue 17 Nov" and so on; the arrows or a
  swipe across the bar or the ring go a day back or on, never past today. On the right a dot for
  the watch's sync: green when it synced in the last 90 minutes, amber when longer ago (it fetches
  hourly, so that's a missed round and a half), grey when the watch is away or not set up. The dot
  opens Devices. A hub that can't be reached shows in red under the bar.
- **Everything below follows the chosen day.** Steps ring, cards and the day's timeline show that
  day; weight and body fat are the latest as of the end of it. Heart rate shows the latest beat
  today, the day's average on a day that's over; SpO₂ the same.
- **Steps ring:** the day's steps against the goal, lapping past it, in the day's tier colour, with
  the count and "/ goal" inside, what the day still needs for the next tier under them ("1,840 to
  Gold"; a master day its multiple of the goal, "3.2× goal"), and a tick on a gold, diamond or
  master day only. Opens Steps. Beside it,
  bottom right, the streak: days in a row on the goal up to the chosen day ("12" over "day streak",
  hidden at 0). Today counts once it reaches the goal; until then the run to yesterday stands. A day
  missing or without steps breaks it. Counted over the last 400 days (the hub's most per answer),
  so a longer run shows "400+".
- **The week:** the chosen day's week, Monday to Sunday, "This week", "Last week" or "9 – 15 Nov",
  a ring a day in its tier colour (ticked on gold, diamond and master days), days still to come faint; the chosen day
  is highlighted and a tap on a ring picks that day. The arrows and a swipe go a week back or on.
  In the corner, each tier the week reached as a small medal and its days (the days on goal, split
  by tier). No change against last week.
- **Cards**, two a row, each opening its own page: heart rate, sleep (every sleep that ended on the
  day, the night and any nap: their total, with the night's times), distance and active energy (the 7 days to the day as bars), blood oxygen and stress, weight
  (the latest, its change, when it was weighed: "Today 07:30", "Tue", "3 Nov"; the last 30 days a
  point a day, with the goal as a faint line when it's in range; "Weigh in" when the scale is
  paired) and body fat (the scale's, its band, BMI, on the bands). Beside each figure: the last 7
  days to the chosen day against the 4 weeks before ("↓4%", "↑1", "→"), green when that way is
  better, amber when not.
- **The day by the half hour** ("Today", "Yesterday", or its name): steps, heart rate, blood oxygen
  and stress; each steps bar in the tier the day had reached by then.
- Nothing from the scale stays on this page: a weighing is a sheet over it, then a few seconds'
  note.

### Step tiers

`stepTier(steps, goal)`: short of the goal is blue (the steps colour), from the goal bronze, from
one and a half times it silver, from twice it gold, from two and a half times it diamond (icy cyan,
`DIAMOND_TIMES`, since 1.2.0), from three times it master (`MASTER_TIMES`, round 8: the ladder's
next half-goal rung; glossy black with a sheen, a light rim that keeps it apart from a dark card,
and small four-point white sparks, drawn still like the others: `ui/Master.kt`). Figures and ticks
in master's colour use `tierInk`: white on dark, black on light. The same colours on the steps ring, the week's rings, the steps bars
on every tab of the Steps page (a month's or year's bar by its average day), the half hours of the
Day tab and of the day's timeline (by the steps so far, `runningTiers`). Each tier has a shade for
the dark and the light theme. Only a gold, diamond or master day gets a tick (`ticked`): on the rings, in
the ring's centre and over the bars. The steps bar charts draw the goal (1×) line in bronze, and the
silver (1.5×), gold (2×), diamond (2.5×) and master (3×, ending in a spark on dark) lines in their
colours, those only when a bar reaches that high; the axis isn't stretched to show them.

**Tier summary** (`TierCard`, round 8; replaces "days on goal"): on the Steps Week, Month, Year
and All tabs, the period's own medal, from its average day over the days with a figure
(`tierTally`: the total against the goal times those days), with what that average day still needs
for the next tier; the period before's medal and name in grey (not on All); then a medal per tier,
master to none, with the period's days in it and the period before's under them in grey. No
percentages. A picked day (or a year's month, by its average day) shows its medal and the way to
the next tier ("1,840 to Gold") beside its figure; the Day tab the same under the count
(`TierLine`).

### Going to a date

Every period chart's title (the Day, Week, Month and Year tabs of steps, distance, energy, heart
rate, SpO₂ and stress; Sleep's Week, Month and Year; Weight's and body fat's windows) opens a date
picker, any day up to today, as xrncal's jump to a date does. The page goes to the day, week, month,
year or window that holds it (`periodBackOf`, `windowBackOf`, `twelveMonthsBackOf`, `backOf`) with
that day, or its month on a Year tab, picked (`slotOf`; a weighing by `nearestIndex`), so its figures
show at once. The arrows step on from there. Sleep's Night tab steps through its last 30 nights
only and has no picker.

The day's half hours and hours (the timeline, the Day tabs of steps, heart rate, SpO₂ and stress)
go by the clock, so on the two days a year the clocks change a reading still sits under its own
time: the 02:00 hour is empty in October and holds both of its passes in April.

## Charts (0.8.0)

- **One value a day** in every view longer than a day: a weighing day's last weighing; a day's mean
  heart rate, SpO₂ and stress with their range; a day's total of steps, distance and energy. The
  Day views keep their readings through the day.
- **Time across**, not one slot per point: a point sits in the middle of its day, so days without a
  figure show as a gap (resting heart rate breaks its line after two missing days; weight joins
  across them). "Today" is marked on the axis.
- **Line and range charts end today** (`windowOf`): the last 7, 30, 90 or 365 days, and ‹ › go back
  a whole window; a range chart's year is the twelve months to this one, a month a slot
  (`twelveMonthsOf`). Their title is the dates ("22 Oct – 20 Nov", "Dec 2025 – Nov 2026"). So a line
  always fills its card, even early in a month. This covers weight, body fat and its mass, the
  resting heart trend, and the heart rate, SpO₂ and stress tabs.
- **Bar charts keep the calendar** (`periodOf`): Monday-to-Sunday weeks ("This week", "Last week"),
  calendar months and years, the days still to come as empty slots. Steps, distance, energy, sleep
  and the Health week.
- **Full width:** charts reach to 6 dp of their card's edge.
- **Ticks** (`ticksFor`): a week, every day's letter over its date; a month, the 1st, 8th, 15th, 22nd
  and 29th (with the month's name where one starts); three months, each month's name and its 15th; a
  year, each month (January with the year when it crosses one); longer, each year. Labels that would
  touch are dropped, the minor ones first. Line charts have round values on the right, at least three.
- **Touch:** pressing and holding or dragging sideways reads the day under the finger: a guide, the
  point ringed, a label with the value and the date, and the figure above the chart follows (for a
  weighing: the time and the change since the day before). It returns when the finger lifts. A tap
  keeps the day until tapped again. Up-and-down drags scroll the page.
- The battery chart on the watch's page keeps its readings through the week: a day's one value
  would hide the charging.

## Sleep regularity (round 7)

- On the Night tab, under the night's facts: the spread of bedtimes and of wake times over the last
  7 and the last 30 nights up to the one shown, Mi Fitness's "regularity", as "± 40m".
- The spread is the standard deviation round the nights' own average time, taken round the clock,
  so 23:30 and 00:30 are 30 minutes either side of midnight and wake times about noon don't split.
- The night only, not naps; a day whose longest sleep doesn't look like a night (under three
  hours and starting between 06:00 and 18:00: a nap with the watch off overnight) is left out
  (`bedtimeNightOf`, round 8). Fewer than three nights: a dash. Fewer than eight: one column of
  however many there are. Past an hour (irregular in the sleep-regularity studies): amber.

## Weight (0.8.0)

- The gauge: the latest weight, when it was, the goal; then the kilograms to go, the weeks to the
  goal at the last 30 days' pace, and the change since the weighing before.
- The chart: W, M, 3M, Y (the last 7, 30, 90, 365 days to today), All (from the first weighing);
  ‹ › step a whole window back. The figure is the change over the window ("Since 22 Oct −0.74 kg",
  from its first weighing to its last);
  touched, the day's last weighing with its time and the change since the day before.
- Figures: the change over 7, 30 and 90 days to the latest (each against the last weighing on or
  before that many days earlier), the pace a week over the last 30 days (green towards the goal,
  amber away), the lowest and highest of the period with their dates.
- BMI on its four bands. "All weighings": every weighing of the period, with its body fat and the
  change since the one before.

## Body fat (0.8.0)

Its own page, not the weight page with another chip.
- The latest body fat with its band and when; on the Low / Standard / High bar (the edges by sex:
  11 and 22% for men, 21 and 31% for women); fat kg, lean kg, the change over 30 days.
- Body fat over the window (the same W/M/3M/Y/All with ‹ ›), the bands drawn behind it.
- Mass: fat mass and lean mass a day, each on its own scale, one finger reading both.
- Tiles: muscle, water, visceral fat, protein, bone and metabolic age, each with its band and its
  trend over the period; a tap shows it on its bands.
- Body type, and all 12 measures.

## Weigh in

"Weigh in" is on the weight card, the weight page and the scale's card. It starts the scale and
opens a sheet over the page:
1. **Step on:** the scale, pulsing; Cancel stops the weighing.
2. **Live:** the weight as the scale settles.
3. **Result:** the weight, the scale's body fat, BMI, and the change since the last saved weighing,
   with **Save** and **Discard**. It can't be swiped away. Save closes the sheet with a note
   ("78.45 kg saved") for a few seconds; Discard drops it.
4. **Failed:** why, with Try again and Close.

While the sheet is on screen every weighing waits there for Save or Discard, even one close to the
last. Stepping on the scale with the app open opens the sheet at Live. A weighing held for an
answer (3 kg or more from the last, with the app closed) opens the sheet when the app opens. Leaving
the app with a result unanswered posts the usual Save / Not me notification.

## Devices

- **Watch:** picture, name, a dot and its state (Connected, Connecting, Away, Not set up), battery,
  last sync. Opens the watch's page.
- **Scale:** picture, a dot and the last weighing, "Weigh in" (or "Pair" with the pairing steps).
  Forget is in its ⋮ menu.
- **Hub:** its tile, a dot and when it last sent, today's record count. Opens the hub's page.
  Sending is automatic (on open, hourly, after a weighing); pulling the page down syncs the watch
  and sends.
- **Health Connect:** a dot, and Allow or Open.
- **Autostart** and **Battery saver:** an amber dot and Allow, only while HyperOS's Autostart is off
  or Android saves battery on xrnfit (`isIgnoringBatteryOptimizations` false). Battery saver's Allow
  opens HyperOS's battery saver page for xrnfit ("No restrictions"), else Android's list.

**Watch page:** picture, name, state; battery, days left, last sync; Sync now. Then Battery (the
week's line), Heart rate (Off, Smart, 1, 10, 30 min) and Advanced sleep (the watch's advanced
monitoring, shown once the watch has reported it; 1.3.1), High alert (Off, 100–150 bpm in tens)
and Low alert (Off, 40, 45, 50 bpm), the watch's heart-rate alerts, picked from a menu and sent with
the rest of the heart-rate setting on the next connect (round 5), Monitoring (Blood oxygen: Off,
Sleep or All day as the watch offers them, or one switch for all day on a watch with the plain
switch; Stress: all day on or off; each shown once the watch has reported it; round 7), Alarms
(time, days and a switch each; a tap opens the clock and the weekday letters, with Delete; Add
alarm while the watch has room; sent on the next connect as edits, deletions and new alarms (so a
full watch has room for one added with a deletion), kept for the next connect unless every new
alarm was answered, then read back; round 7), Notifications (on the watch; "Only apps I
pick", off at first: on, a new app stays off the watch until switched on, and turning it either way
leaves every listed app's switch as it was; then app by app with today's count: the 12 apps that
notified it last, or with "Only apps I pick" tried to, newest first, then every app switched the
other way from a new one, so its switch can always be turned back), Calls (call alerts), Log (today's events,
earlier ones folded), Device (firmware, Bluetooth). Set up again and Forget watch are in the ⋮ menu;
the set-up card shows by itself until a watch is set up.

**Hub page:** its tile, the server, the user, the last send; today's records by kind. "Send all
again" (forget Health Connect's changes token and send everything) is in the ⋮ menu.

## Me

- The name and the server, nothing else.
- **Goals:** steps, sleep, weight. No active-minutes or energy goal: nothing showed them.
- **About you:** sex, birthday (with the age) and height: what the scale's body fat needs. An
  owner who gave only the year of birth keeps it until a birthday is picked.
- Each row opens a picker: a slider with − and + for figures, a calendar for the birthday.
- What the hub holds, Update (a new build from the hub, 1.3.0), Sign out, the version.

## Today (an earlier layout, kept for its behaviour notes)

### What it shows
- A status line: when the last upload was, and how it went.
- **Allow Health Connect** card, until reading is allowed.
- **Scale** card:
  - Idle: what to do.
  - Waiting: "Step on the scale".
  - Measuring: the live weight in large figures.
  - Saved: the weight and the time, with impedance when measured.
  - Failed: why.
- Tiles:
  - Steps today, with the last 7 days' average.
  - Resting heart rate, with the latest reading and its time.
- **Last night**:
  - Time asleep, and bedtime to wake.
  - A stage bar: awake on top, deep at the bottom, the time across.
  - Minutes per stage.
- **Heart rate today**: a line from midnight to now. A gap of more than 30 minutes leaves a hole.
- **Weight**: the latest, when it was taken, and a 30-day line when there are two weighings or more.

### What you can do
- **Pull down**: uploads, then asks the hub again.
- **Weigh in now** (when paired): starts a foreground weighing. It waits up to 2 minutes for the scale to wake.

## History

- Week, Month and Year. The year shows a bar per week: the average of that week's days.
- **Steps**: bars.
- **Sleep**: stacked bars: deep, light (plus any unspecified "asleep"), REM, awake. The figures are hours.
- **Heart rate**: resting and average lines.
- **Weight**: only the days with a weighing, joined up.
- Each chart has a Table view, as in xrnhub.

## Settings (an earlier layout; now Devices and Me)

- **Hub**:
  - Who's signed in, the server's host, the last upload and how it went.
  - Upload now.
  - "Send everything again" (forgets the changes token).
  - Sign out.
- **Health Connect**:
  - How many kinds can be read, whether weighings can be saved, whether reading works with the app closed.
  - Allow access.
  - Open Health Connect.
- **Scale**:
  - Pair the scale. Asks for Nearby devices and notifications, then Android's dialog; step on the scale so it shows up.
  - When paired: Weigh in now, Forget the scale.
- **Watch**: whether Gadgetbridge is installed, what to turn on in it, and Sync watch now.
- **Privacy**: what's kept where.

## Weighing (the scale)

- Pairing uses `CompanionDeviceManager` with a name filter (`QN-Scale|Renpho.*`) and then observes
  the scale's presence. When it appears, `ScalePresence` starts `ScaleService`, a `connectedDevice`
  foreground service.
- **Connecting:** by address, as a random static address. There is no scan, so no location
  permission.
- **The protocol:** openScale's QN handshake:
  - 0x12 gives the scale factor. Then send 0x13 (kg) and the 0x02 time.
  - Answer 0x14 with 0x20.
  - On 0x21, send two 0xA0 frames and the 0x22 query.
  - 0x10 frames carry the live weight. State 2 is final, with impedance.
  - On the 0xFF family, acknowledge with 0x1F.
- **The owner's scale** (captured 2026-11-15):
  - Type 2 (FFF0/FFF1/FFF2), protocol 0xFF, ES-30M frames.
  - Weight in hundredths at bytes 5–6. Resistances at 7–8 and 9–10.
  - **Body fat** in tenths of a percent at 11–12 of the 14-byte final frame (the capture had it
    there). The scale works it out itself for the profile in the 0xA0 02 frame: sex (0 man, 1
    woman), age, height in mm, algorithm 0x04. openScale's handshake sends its own capture's
    profile there (a man of 33, 172 cm, which reproduces the capture's figure exactly); xrnfit sends the
    owner's, from Me, and keeps the figure as `fat` (the hub's `body.fat`). With Me incomplete it
    sends the captured frame and drops the figure.
  - A weighing without it (before 0.7.0) gets the same algorithm from its impedance:
    `1.524·BMI + 0.103·age − 21.992 − 500/Ω` for a man, `1.545·BMI + 0.097·age − 12.689 − 500/Ω`
    for a woman, to the tenth (renpho-escs20m's goldens from live scales).
- **Saving:** one weighing per session. With the weigh-in sheet on screen it waits there for Save
  or Discard.
  - A weighing that ends in state 1 (stepped off before the impedance) keeps the weight alone.
  - Within 2 minutes of a weighing, the scale appearing again is ignored.

## Data and privacy

- **Phone:**
  - Health Connect holds the records, written by xrnfit (and by Gadgetbridge before 2026-11-16).
  - xrnfit's own files hold the sign-in (the session or the device login, sealed with a Keystore
    key), the changes token and a full read's cursors, weighings and deletions not yet on the hub,
    the watch's stress not yet sent, the list of watch files not yet written to Health Connect,
    the hub's last answers for the pages (`pages/`, at most 200, deleted on signing out), the
    watch's battery and link log for a week (with the name of each app that notified it), and a
    downloaded update until it's installed.
  - The watch's raw activity files, as fetched, are kept 60 days in the app's own folder on shared
    storage (`Android/data/com.xern.xrnfit/files/watch-raw/`): other apps can't read it, adb can.
  - Cloud backup takes nothing (`allowBackup=false` plus data-extraction rules).
- **Hub:** `users/<user>/hub.sqlite`, table `health`, kept for good and backed up by the laptop's
  `homeserver-check`. The sync password, a device login that reaches xrnhub, and the read-only API
  tokens can read it.
- **The watch**, over its encrypted Bluetooth link: each notification that passes the rules (app
  name, title, text), a ringing call's caller (contact name and number), and what's playing (title,
  artist), as long as each is switched on. They show on the watch's screen. The Watch page's
  settings go too: the heart-rate interval and alerts, advanced sleep, blood oxygen and stress
  measuring, and the alarms (times and days).
- **Nothing else leaves the phone.**

## Sync

- `POST /api/health`, in batches of at most 500 records and about 200 KB.
- Health Connect changes tokens move on only after the hub says OK.
- **Deletes:** Health Connect doesn't say whose record was deleted, so the delete is sent under
  every source xrnfit has uploaded.
- **Heart-rate series** longer than 2,000 samples are cut into `id`, `id:1`, …, and a delete names each piece.
- **Background:** a JobScheduler job runs hourly, any network, persisted, with linear backoff.
  - If Health Connect refuses reads in the background, the app uploads when opened instead.
  - It also starts the watch's service if HyperOS killed it (allowed from the background by the
    scale's companion pairing); four starts in a row that don't hold, an hour, two and four apart,
    and it leaves it until the app is opened.
