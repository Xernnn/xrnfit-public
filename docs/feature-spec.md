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

Every pop-up is one kind of sheet, as HyperOS draws its dialogs: a rounded card at
the foot of the dimmed page, inset from the edges and above the keyboard, a short heading, and two
equal pill buttons, a quiet Cancel beside the main action (red when it deletes or forgets). Choices
are rows with a check on the one chosen, menus are rows, never a drop-down (`ui/Popups.kt`).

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
next half-goal rung; garnet since 1.7.0, a gradient from ruby into deep magenta round a ring and
down a bar, `ui/Master.kt`). Figures and ticks in master's colour use `tierInk`; the big figure is
drawn in the gradient. The day's big ring (`HeroRing`, `ui/TierRings.kt`): an engraved track, the
laps at full width with a soft glow under them that grows with the tier, a thin rim from the goal
on, and round it 4 dots (1.5×), 8 dots (2×), 12 stars (2.5×) or 16 stars (3×). A day's small ring
(`DayRing`, the week card and the month that drops down from the day chooser): the goal ring, and
past the goal one thin ring outside it that fills from 1× to 3×, with a faint glow; no tick. The same colours on the steps ring, the week's rings, the steps bars
on every tab of the Steps page (a month's or year's bar by its average day), the half hours of the
Day tab and of the day's timeline (by the steps so far, `runningTiers`). Each tier has a shade for
the dark and the light theme. Only a gold, diamond or master day gets a tick (`ticked`): on the rings, in
the ring's centre and over the bars. The steps bar charts draw the goal (1×) line in bronze, and the
silver (1.5×), gold (2×), diamond (2.5×) and master (3×, ending in a spark on dark) lines in their
colours, those only when a bar reaches that high; the axis isn't stretched to show them.

**Tier summary** (`TierCard`, round 8; replaces "days on goal"): on the Steps Week, Month, Year
and All tabs, the period's own medal, from its average day over the days with a figure
(`tierTally`: the total against the goal times those days), with what that average day still needs
for the next tier; the period before's medal and goal multiple in grey (not on All); then a medal per tier,
master to none, with the period's days in it and the period before's under them in grey. No
percentages. A picked day (or a year's month, by its average day) shows its medal and the way to
the next tier ("1,840 to" and the next medal) beside its figure; the Day tab the same under the count
(`TierLine`). No screen names a tier: a period shows how many goals its average day walked ("2.1×").
Year and All end in a **Best** card: the top 10 days, months and (All) years, months and years by
their average day once they have 7 and 30 days measured; a tap opens the day, month or year.

**Colour streaks** (`StreakCard`, 1.8.0; side by side since 1.9.0) under the tier summary on Week,
Month, Year and All: the five colours in one row from 1×, each its medal, the run of days at it or
higher now (faint at 0; an unfinished today doesn't break it, as the goal streak), and under it the
longest ever in grey (`tierStreaks`).

**Colour calendar** (`YearDots`, 1.8.0): Year shows the year as dots, a column a week, Monday on top,
months' initials above; each day in its colour (master's garnet shades across the year), a day
without steps in the line colour, days to come fainter. All shows a strip a year. A tap opens the day.

**Year recap** (`RecapPage`, 1.8.0): a card at the top of the Year tab (medal, year, steps) opens it;
so does the 31 December notification. The year's steps; its average day in its colour and the change
on the year before; days by colour; best day and best month (a tap opens them); the goal streak with
its first and last day and each colour's longest run; the colour calendar.

### Records, recaps and widgets (1.8.0)

After each upload, `sync/Moments.kt` asks the hub for today and this week (and once a day the ten
best days before today) and keeps them in `TodayStore`. The watch's file for a day comes only after
midnight, so the hub's today is the phone's count until then: the watch service also reads the
watch's own count live (8/45, 8/47, 8/46; after each fetch round, as the Watch page opens and every
ten minutes while connected) and keeps it there, and today's figure everywhere (Health, the Steps
page's Day, the widgets, the records, the watch's goal and its faces' count) is the hub's but never
fewer than the watch's own (`todaySteps`; docs/watch-faces.md). Then:
- **Widgets** (four since 1.9.0, `widget/Picture.kt`'s `Look`), each on the layout's card with the
  home screen's own corners, dark or light with the phone, drawn at the cell's own size (the upright
  one of the sizes the home screen gives, `pictureSize`) so nothing is shrunk to fit:
  - small, Steps ring: today's big ring filling the card, the count and "1,840 to" and the next medal;
  - small, Steps and week: today's medal and count on top, the week's bars in their colours under them;
  - wide, Steps ring and week: the ring at full height, the week's bars beside it;
  - wide, Steps and week rings: today's medal and a large count, the week's rings across the card.
  The bars have no goal line: the colour says it. A tap opens Health. Midnight puts them back to 0.
- **Records** (channel "Records"), once a day each: a new colour (one alert for the highest when an
  hour passed two), entering the top 10 ("#4", once there are 10 days to rank against) and beating
  the best day ("Best", in place of "#1"). Title the day's steps, text "2×", "#4" or "Best", the
  medal as the picture.
- **Recaps** (channel "Recaps"): Sunday from 20:00 the week ("7–13 Dec", its medals with their days
  and its best day; opens Steps on the Week tab); 31 December from 20:00 the year (its steps; opens
  its recap).
- **The watch:** the same alerts, each colour from its own made-up app whose icon is the colour's
  medal; and the steps goal (Watch page, Steps goal: Your goal or Next colour, the default), the
  next colour's start, 3× once there, back to the goal at midnight, sent when it changes.
- **The hub** gets the steps goal (`POST /api/health/goals`) when it changes, for the laptop's bar.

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

## Removing a wrong sleep

- Night tab, ⋮: Remove night, or Remove nap with a nap tapped; "Remove this nap?" with its times,
  then "Sleep removed" with Undo for ten seconds. Hidden at once on the Health and Sleep pages.
- `sync/RemovedSleeps.kt` keeps each for good (source, start, end) in `removed-sleeps.json`, which
  Forget watch and signing out leave. Nothing else happens until Undo's time is up; then the next
  upload deletes it on the hub (`POST /api/health/delete`) and xrnfit's own record of it in Health
  Connect. Offline, or with the app stopped, a later upload does.
- A sleep is the removed one when it is from the same source, starts within a minute of it and ends
  less than about 30 minutes past it. So a wrong 22:50 to 23:10 that is 22:50 to 06:40 by morning is
  kept, and so is another nap minutes later.
- It is left out when a watch file is written (its heart rate is kept), and when Health Connect's
  records are sent, also those another app holds, which xrnfit can't delete.
- For a reinstall, xrnfit leaves a marker in Health Connect, which outlives the app: a sleep of one
  minute awake at the start, noted `xrnfit-removed:<start>:<end>:<source>`. It never goes to the hub
  and is read back once, after an install. Another app that reads sleep would see it as a minute awake.
- Once Undo's time is up there is no way back in the app.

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

**Watch page** (laid out as Mi Fitness's device page): picture, name, state; battery, days left,
last sync and, once a round has had them today, its own steps (its minute files' count for the day);
Sync now. Then Faces (while connected; one row of the gallery's tiles, all in the
watch's shape and size: the face showing first, ringed and marked Showing, then the others; xrnfit's
by their own files' pictures, as the gallery has them, any other face by the picture kept for it, and
a face with none (the watch's built-in ones) as a quiet tile with the add-photo mark; names without
"xrnfit "; a tap offering Show, Picture (1.11.0: a file of the same face or a photo, framed by hand
since 1.16.3; not for xrnfit's) and, for one
the watch lets go, Delete after a question; then Add: a face file from the phone, checked and confirmed, goes up one part at a time
with its progress on the tile, keeping the picture the file carries; every face has a picture;
docs/watch-faces.md; 1.12.0: xrnfit's count for the day goes to the watch with the weather, as
its air quality's figure, the one kind of number a face can read that the phone sets, and xrnfit's
faces show that rather than the watch's own count; since 1.18.1 within a minute or
two during a walk, counted on the phone without waiting for the hub). Then short rows: Health monitoring,
Notifications (Off, On, or how many apps go), Alarms ("2 on" or Off, once the watch has listed
them) and Watch menu (once the watch has listed its menu), each opening a page of its own; Steps
goal, Get up and Weather, each picked in a sheet, and under Get up, unless it is off, Quiet during
("Work", "2 calendars" or None), a page of its own; Device (its firmware), a page of its own; and Forget
watch at the foot, after a question. The set-up card shows by itself until a watch is set up.

- **Health monitoring:** Heart rate (Off, Smart, 1, 10, 30 min); High alert (Off, 100–150 bpm in
  tens) and Low alert (Off, 40, 45, 50 bpm), the watch's heart-rate alerts, picked from a sheet and
  sent with the rest of the heart-rate setting on the next connect (round 5); Advanced sleep (the
  watch's advanced monitoring, shown once the watch has reported it; 1.3.1); Blood oxygen (Off,
  Sleep or All day as the watch offers them, or one switch for all day on a watch with the plain
  switch) and Stress (all day on or off), each shown once the watch has reported it (round 7).
- **Notifications:** on the watch; "Only apps I pick", off at first: on, a new app stays off the
  watch until switched on, and turning it either way leaves every listed app's switch as it was;
  then app by app with today's count: the 12 apps that notified it last, or with "Only apps I pick"
  tried to, newest first, then every app switched the other way from a new one, so its switch can
  always be turned back. A tap on an app opens the kinds of its notifications seen so far (Android's
  channels, a chat app's conversations as the one they belong to), by the app's own names or the id
  of one without, each with a switch: a new kind goes to the watch as its app does, and an app
  switched off sends none. At most 24 kinds an app and 40 apps are kept, never dropping a kind
  switched off (`watch/NoteKinds.kt`). Calls (call alerts).
- **Alarms:** time, days and a switch each; a tap opens the clock and the weekday letters, with
  Delete; Add alarm while the watch has room; sent on the next connect as edits, deletions and new
  alarms (so a full watch has room for one added with a deletion), kept for the next connect unless
  every new alarm was answered, then read back (round 7). **Alarms lent to the clock app**: xrnclk
  asks for up to six moments (`watch/LentAlarmsProvider.kt`, behind a permission granted by that
  app's certificate) and they become one-time alarms on the watch, sent after the owner's in the
  same round. This page leaves them out, and they count off the room it shows. An alarm of the
  owner's that rings at such a moment anyway is enough, and is never changed or deleted. One not
  asked for any more is deleted, but not within 15 minutes of its time, when it may be ringing. The
  answer says whether the watch is near (connected, off its charger, with battery) and which of the
  moments it was last seen to hold, so xrnclk only stays silent for one the watch really has.
- **Watch menu:** the watch's own menu (its display items, 2/29 read and 2/30 set), its entries by
  the watch's own names in the watch's order, each with a switch (none for Settings, which can't be
  taken out) and a handle to drag it by; More's entries under a More title, and a drag across the
  title moves one in or out. The rows make room as a dragged one passes their middle, and the page
  scrolls when it nears an end. A tap on an entry offers Move up, Move down, and Into More or Out of
  More. Each change goes to the watch at once, the whole list: the menu's entries, then More's.
- **Steps goal:** Your goal, or Next colour: the next colour's start, raised as each is reached
  (1.8.0).
- **Find phone** (`watch/FindPhone.kt`): the watch's 2/17 rings the phone as an alarm, so silent mode
  doesn't keep it quiet: the phone's alarm sound over and over, the alarm volume at its loudest and
  put back after. Its notification's tap, Stop or a swipe ends it, as does the watch, else a minute;
  ended on the phone, the watch is told (2/17, findDevice 1). It rings on if the link drops. Do Not
  Disturb with alarms not allowed still keeps it quiet.
- **Find watch** (`watch/FindWatch.kt`): in the page's ⋮ menu while connected and no face is going up;
  the watch buzzes (2/18) until Stop, which stands in the menu's place, or until it's stopped on the
  watch. A link that drops meanwhile says stop as it comes back; a face put on the watch stops it.
- **Battery notices** (`watch/BatteryNotes.kt`), on the phone, one channel "Watch battery":
  - Low: "Watch 9%", "Until 05:00". Once an evening, from 20:00 to midnight, when the rate since the
    last charge (the page's days left) empties it before 8:00; with no rate yet, at 10 % or less.
    Never while it charges, and gone once it does.
  - Full: "Watch 100%", "Charged". Once a charge (told again only after it has been below 95 %), and
    gone once it falls below 100.
- **Get up:** Off, 30, 45, 50 (the default), 60 or 90 min without a walk before the watch buzzes
  ("Get up", "52 min"). `watch/GetUp.kt` decides, one function (`next`) from what is known:
  - A walk is 20 steps in a minute or in two side by side: the later of the phone's last own record
    and the watch's minutes. When the time has passed by what is known, one round fetches the
    watch's minutes and it is decided again; never on the phone's word alone. A round for the same
    sitting comes at most once in the time picked.
  - The watch's minutes must reach within 5 minutes of now, with a heart rate within its interval and
    a quarter hour. A longer time without one was off the wrist, and the count starts after it.
    With the heart-rate interval off there is no buzz.
  - The watch is asked whether it is worn, asleep or charging (2/78). If it doesn't answer, a heart
    rate more than 5 above the watch's resting one is awake.
  - 9:00 to 21:00 on the phone's clock; not in Do Not Disturb, a call or while a face goes up.
  - Not in a timed event of a quiet calendar, from 5 minutes before it to 5 after, by the hub's
    `GET /api/v1/calendar` for today and tomorrow. It isn't asked through the pages' store, which
    keeps answers on disk: only each event's start, end and calendar are read, held in memory. No
    answer, no buzz; with no calendar quiet the hub isn't asked and holds nothing back.
  - **Quiet during** lists the hub's calendars with a switch each, read as it opens; the last known
    names stay on the phone, so it opens offline. Until one is switched, a calendar is quiet when its
    name has one of these as a whole word: work, class(es), lecture(s), uni, university, school,
    meeting(s), exam(s). After that exactly those switched on are, and a new calendar isn't.
    Switching one ends a wait for an event.
  - The next buzz is the same time later at the soonest, over restarts too, and a restart of the
    service counts from its start. The wait is an alarm that needs no permission.
- **Weather** (1.12.0): a place searched by name through the hub, or Off; the watch gets the hub's
  weather there, now, by the day and by the hour; a sheet opens with the field and the keyboard up
  and the places under the field as it's typed in, with the search's progress, "No places" and
  "Can't reach the server"; the row shows a place picked at once and the watch gets it before its
  forecast comes.
- **Device:** Battery (the week's line), Firmware, Bluetooth, Log (today's events, earlier ones by
  day) and Set up again (the set-up card).

**Hub page:** its tile, the server, the user, the last send; today's records by kind. "Send all
again" (forget Health Connect's changes token and send everything) is in the ⋮ menu.

## Me

- The name and the server, nothing else.
- **Goals:** steps, calories, sleep, weight. Calories is the watch's calorie ring's goal (kcal
  from moving): unless set, what walking the steps goal burns, at the kilocalories a step of the
  last two weeks' days (0.04 a step without three such days); Clear goes back to that. No
  active-minutes goal: nothing shows one.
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
    key), the changes token and a full read's cursors, the sleeps removed by hand, weighings and deletions not yet on the hub,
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
