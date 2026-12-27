# Watch faces

The Watch page's Faces section shows the faces on the watch and puts a face file on it (Add).
xrnfit has thirteen faces of its own, made on a laptop by `tools/watchface/make_faces.py` (the first
four) and `tools/watchface/more_faces.py` (the rest). They show xrnfit's step count, not the watch's,
and the watch shows the weather at a place picked on the Watch page. Eight come with the app
(`app/src/main/assets/faces/`), and Faces' "All 8" opens a gallery of them (below); the other five
are held back (`HELD_BACK` in `make_faces.py`): four restarted the watch, one hasn't been tried.

## Putting a face on the watch

Add opens the phone's file picker. xrnfit reads the file (`watch/FaceFile.kt`) and refuses it unless:

- it is a face file: magic `5A A5`, a numeric id at 0x28;
- it was built for this watch: the preview at the offset stored at 0x20 is type 0x28,
  compression 0x0C, 180 × 216 (as EasyFace writes it) or 320 × 385 (as Xiaomi's own faces have it).
  A face for another model, or one written another way, is what restarted these watches (Mi Create
  issue 140);
- it is not on the watch already.

The owner then confirms. The upload follows Gadgetbridge's XiaomiWatchfaceService: 4/4 with the
id and size, which the watch answers 0 to go ahead, then a DATA_UPLOAD of type 16. It has one
change: one part in flight at a time (`WatchLink.sendDataPaced`). The watch writes each part
before it acks it, about 1.25 s for 4 KB. With several parts in flight it closes the link and
keeps half a face, which restarts it when picked (Gadgetbridge PR 7456).

- Icon uploads and the file fetch wait while a face goes up.
- A partial wake lock keeps the phone awake for up to 15 minutes.
- A face cut short by a dropped link is remembered (`WatchPrefs.unfinishedFace`). It is deleted at
  the next connection if the watch lists it, before anyone can pick it.
- Nothing else goes to the watch while the parts go (`FaceHold`): notifications, calls, their
  taking back and medals are held and go after, in order (one updated meanwhile goes once, one
  taken back doesn't); the battery and music reads and icon replies skip a turn; settings, the
  weather and the goal wait on the service's lock.
- One face at a time: another asked for while one goes is let go, and the gallery offers none.
- Add asks for the face on without showing it, but the watch shows a face as soon as it has taken
  it (seen 17 Dec, after each of two uploads: 4/5 with no 4/1 sent).

If the watch restarts after a face is picked, it comes back with its previous face, or one of its
built-in ones. Delete that face from the Faces section, and don't send the same file again.

Seen 17 Dec with xrnfit's own faces, an evening of shows with the link logged. A face that
restarts the watch drops the link from a few seconds to a few minutes after it shows, and the watch
comes back on a built-in face (Swirl), with a day's activity file closed early.

| Face | Shows | Restarts |
|---|---|---|
| Ladder, Edge | many, and all day | none |
| Spoken | 8 | none |
| Gauge, Stars, Marquee, Stack, Ink | 3 each | none |
| Horizon | each of four builds: with its sky on the hour or one sky, with or without its sun | every build |
| Dial | 3, with its hour marks as a list on the hour and drawn once | 3, each as it showed |
| Lantern, Cards | 1 each | 1 each, as it showed |
| Prism | not tried | |

Nothing in the files tells the five apart from the rest: no widget kind but Dial's analog hands,
picture size or count, colours or see-through area that only they have. Horizon, Dial, Lantern,
Cards and Prism are made but not in the app until a build of each has run on the watch.

A restart drops the face showing for a built-in one. xrnfit puts it back (`watch/FaceRestore.kt`)
once the first round after the link comes back lists today's activity file, which the watch closes
only at midnight or a restart; the same face goes back at most once in six hours unless it is shown
again from the Watch page, so a face that restarts the watch stays off after the second time. After a
restart the watch's clock ran an hour ahead until xrnfit set it, so the files it began then carry
times an hour on.

## The gallery

"All 8", by the Faces title, opens a page of the faces that come with the app (`BundledFaces`:
only files `FaceFile` accepts, one an id, in id order; `BundledFacesTest` checks every file parses,
has its own id and a picture, and that the set is `make_faces.py`'s ids without the Probe). Each is
shown by its file's picture and short name; the one showing is ringed, the others on the watch say
"On watch", and the one going up shows its progress. A tap offers:

- **Put on** (not on the watch): it goes on, then shows.
- **Show** (on the watch): a plain pick (4/1).
- **Put on again** (on the watch): deletes the build there, then puts this one on and shows it, so a
  newer build replaces an older one with the same id. A face showing can't be deleted, so a built-in
  face shows meanwhile.

Each run (`watch/FacePut.kt`, `putFace`, `FacePutTest`) lists the faces afresh first, since the
list kept may be one read just after the watch restarted, which lacks the faces added; a face the
watch answers 4/4 with 2 (there already) is shown. After the upload it waits 3 s and lists the faces,
twice if need be, then shows the face unless the watch already did. It ends with an outcome, said on
the page and in the watch's log: shown, refused (with the watch's code), link lost, not listed (sent
whole but not in the list), already on the watch, or full. A face put on keeps its file's picture.

## A full watch

The watch holds its three built-in faces and, by Xiaomi's figure for this watch, three more
(`FACE_ROOM`; not yet seen on the watch). Gadgetbridge's XiaomiWatchfaceService has no answer for a
full watch: its proto documents 4/4's install status only as 0 (go ahead) and 2 (already
installed), and a non-zero upload errno only as an error. So xrnfit doesn't leave it to the watch:

- With three added faces (the ones the watch says may be deleted), nothing is sent and the page says
  "Watch full", with the faces that may come off: added ones, never a built-in face, never the one
  showing. The owner picks one and taps Remove; it's deleted, then the face goes on. Cancel leaves
  the watch as it is.
- A watch that says no (4/4 not 0 or 2, or an upload errno) with nothing taken off for it and a face
  that may come off counts as full too, with its code in the log. Once a face was taken off for
  room, a no is a no ("Refused"), so the owner isn't led to take off one face after another.

If the watch turns out to hold more, `FACE_ROOM` is the one figure to change; the code the watch
sends when it is full is in the log ("Face … · Full · n" or "Refused · n").

## Pictures

The watch lists its faces by id and name only, so the app keeps a picture of each itself
(`ui/FacePictures.kt`, one PNG a face id in the app's files):

- xrnfit's own four are drawn with today's figures;
- a face xrnfit puts on the watch keeps the picture its file carries;
- any other face (the watch's own, or one put there by another app) gets one with Picture, in its
  menu: a file of the same face (its picture is taken and nothing is sent), or a photo of the watch
  showing it, framed by hand (1.16.3, `ui/PhotoFrame.kt`): dragged and pinched under a frame in the
  screen's shape, outside it dimmed, and Done keeps what's in the frame at the screen's size. The
  watch's three built-in faces have no file anywhere, so a photo is how they get one; until then
  their tiles show the add-photo mark. Add with a file of a face already on the watch does the same.

A face file's picture (`watch/FacePreview.kt`, `FacePreviewTest`) is one deflate block split in
two: its Huffman table, without the block's three header bits, then strips of rows, each with those
bits (final, dynamic) and coded with that table, a strip copying from the ones before. Unpacked, each
row is a PNG filter byte and the row's pixels: one byte into a palette of ARGB colours (EasyFace,
format 0x43 08) or RGB565 and alpha (Xiaomi's faces, format 0x4C 18). The header and the table of
strips are in `FacePreview`'s comment.

## The steps a face shows, and the weather

A face reads only what the watch holds: the time, its own sensors and pedometer, the battery, and
the weather the phone last sent. The watch's pedometer counts fewer steps than xrnfit, which takes
the higher of the watch and the phone for each quarter hour. The phone can set no number a face
reads but the weather's, so xrnfit sends its count for the day with the weather, as the air
quality's figure, and its faces read that (source 5031, which EasyFace's table calls "Weather
something" for this watch and newer watches' tables call CurrentAQI) wherever they show or colour
the steps. The temperature and the rest stay the weather's.

- The weather is the hub's (`GET /api/v1/weather`, from Open-Meteo) for the place picked on the
  Watch page (Weather: a search by name; Off forgets it). xrnfit keeps the last answer
  (`data/Weather.kt`) and fetches it again on each hourly round; an empty answer (the hub couldn't
  reach Open-Meteo) doesn't replace a forecast for the same place.
- The messages are Gadgetbridge's XiaomiWeatherService's (`watch/WatchWeather.kt`): 10/10
  (Celsius), 10/7 and 10/6 (the place, alone in the watch's list), 10/0 (now), 10/1 (today and six
  days) and 10/2 (23 hours). Open-Meteo's WMO codes become the watch's own, at most 33: Gadgetbridge
  found a Xiaomi watch crashes on a higher one. `WatchWeatherTest` pins the bytes against protoc's
  encoding of Gadgetbridge's wear_weather.proto.
- Now goes when the watch connects, when it asks (10/3), whenever xrnfit learns the day's steps
  (from the hub, the watch's own files, or the phone's count during a walk, below), at midnight
  with 0 steps, and after 30 minutes even when the same. Past 90 minutes the hub's "now" gives way
  to that hour's forecast. The forecast goes once a connection, and again when the hub gives a new
  one or the day moves on.
- Before a place is picked the watch's weather is a place named "Steps" with the count alone.
- The watch's log (Watch page, Device, Log) says "Weather" and the place when it changes; "Set · 1" means
  the watch keeps one place only.
- Not yet seen on the watch: whether a face shows five digits from 5031, and today's high and low
  (1832, 2032), which this watch's table doesn't list. The Probe face (below) shows both.

The count doesn't wait for the hub (1.18.1). The phone's steps used to reach the faces only after an
upload had gone up and the day's figure come back: hourly, or after a watch round that brought
something. Now, while connected, xrnfit counts today on the phone (`sync/CountHere.kt`): the same
Health Connect records the upload sends, by the hub's own rule, the higher of the watch and the
phone for each quarter hour. So the figure is the hub's, only sooner, and nothing goes over the network.

- **When it looks** (`watch/StepsSooner.kt`): when the phone's significant-motion sensor says it's
  being carried, then every 45 seconds (up to about 80 with the phone asleep), until five looks in a
  row found no new step; also after each watch round and on unlocking the phone. The phone's own counter
  writes a record about once a minute, so a walk shows about one to two and a half minutes behind.
- **What it sends:** the weather's "now", only when today's figure rose; so never more often than a
  look. The goal still moves with the uploads and rounds.
- **At rest:** no alarm and no timer. Moved without a step (a car), it rests five minutes before it
  listens again. The sensor needs no permission; a phone without one looks every two minutes while
  it's awake anyway.
- A walk of 100 steps since the last watch round, 20 minutes or more ago, also brings the next round.

The watch's own count of today comes from its day file, which every round fetches
(`watch/DaySteps.kt`). Today's count is never fewer than it (`sync/TodayStore.kt`, `todaySteps`), for
the face as for the Health page, the widgets, the medals and the watch's goal. A reading counts only
on its own day.

`make_faces.py --steps watch` makes the faces read the watch's own pedometer (source 821) instead.

## xrnfit's own faces

Each face is coloured the way the app colours a day:

- below the goal, a blue share of the track;
- from the goal on, the track is the colour reached and the next colour fills over it;
- at three times the goal, all garnet.

The figures stay white, because a set of digit pictures has one colour.

| Face | Id | What it shows |
|---|---|---|
| Edge | 167219101 | the track round the screen's edge; date, time, medal and steps, heart rate, battery |
| Cards | 167219102 | date and battery, the time, a steps card with its bar, heart rate and sleep score cards |
| Ladder | 167219103 | the time, the date, medal and steps, a bar of the five colours each lit once reached |
| Stack | 167219104 | hours over minutes, a side bar filling upward, date, battery, medal and steps, heart rate |
| Horizon | 167219105 | a sky keyed to the hour; a sun rising toward the goal, then in the colour reached; time, date, steps; a battery only when low |
| Dial | 167219106 | analog hands; the hour's mark lit; the date at 3; a ring of the day's colour at 6 with the steps |
| Gauge | 167219107 | the time and date; one dial, the goal half way round and three times it at the end; steps, heart rate, battery |
| Spoken | 167219108 | the time in words, the hour tinted by the part of the day; the full stop in the day's colour; a rule filling to the goal |
| Ink | 167219109 | the date; the time, its digits filled with the day's colour like a waterline; the steps |
| Prism | 167219110 | a gem whose facets light toward the goal, then turn to the next colour one by one; sparkles from 2.5×; time, date |
| Stars | 167219111 | a trail of ten stars lit toward the goal, then recoloured; a moon that wanes with the battery; time, date |
| Lantern | 167219112 | a flame growing toward the goal, then in the colour reached; oil for the battery; a glow at night |
| Marquee | 167219113 | dot-matrix time and date; twenty dots, each a twentieth of the goal, then each recoloured; the steps |
| Probe | 167219199 | not for keeping: see below |

The app draws the first four on the Watch page with today's figures (`ui/OwnFaces.kt`, whose ids
`OwnFacesTest` checks against the tool's). The others show the picture their file carries, kept when
Add puts them on the watch (Pictures, above).

How the later faces change, besides the steps: Horizon's sky is an image list on the hour, and
Lantern's glow too. Dial lights the hour's mark with a list on the hour. Spoken's minutes are 60
pictures, black but for their words and a hole where the full stop goes, over a field of the day's
colour; Ink's digits are the same kind of stencil, one list per digit (sources 1000911, 911, 1211,
1111), over a level that rises with the steps. Dial's hands are the AnalogClock widget (shape 27):
pictures of the whole screen with each hand pointing at 12, turned about (160, 192).

The Probe shows what the watch gives a face, to check before the others go on: A the air quality's
figure (xrnfit's count), T the temperature, I the weather's condition code, W the watch's own steps,
S the seconds, H and L today's high and low, analog hands about the centre (red hour, white minute,
violet seconds), a pill coloured by the size of A (0, 100, 1k, 10k, 20k), and whether the watch
holds the temperature as invalid (ok / bad). It is made only on asking (`--only probe`).

The colour steps are image lists on the step count, at multiples of the goal. So a face is made
for one goal: when the goal changes, make the faces again. Steps show without a thousands
separator, because the watch's digit widgets have none.

### Making them

```sh
python3 tools/watchface/make_faces.py --goal 10000 --out build/faces
# projects (face.fprj, images/) and sheet.png: each face at four moments of a day, put together from its own pictures

python3 tools/watchface/make_faces.py --goal 10000 --out build/faces --compiler <EasyFace>/Compiler.exe
# also build/faces/xrnfit-<face>.face, each checked as FaceFile checks it
python3 -m unittest tools/watchface/test_make_faces.py
```

The gallery's faces are copies of these builds in `app/src/main/assets/faces/`: copy new builds
there (never the Probe, which `BundledFacesTest` refuses) for the next release.

The tool needs Pillow. The pictures are drawn at four times their size and brought down, each to
at most 256 colours.

The face files come from EasyFace's command-line compiler, `Compiler.exe` (m0tral/EasyFace,
v4.51). It is a .NET program and runs under Wine with wine-mono, so no Windows PC is needed. Not
part of this repository. What it needs:

- Run it from its own folder, next to `DeviceInfo.db`.
- Give it Windows paths with backslashes (`Z:\...`). With forward slashes it fails in
  `DefaultPacker.CountElementsSize`.
- The project's preview is `images/preview.png` at 180 × 216.
- It gives every face the id 167210065, whatever it is asked. The tool writes each face's own id
  in place: the id appears only at 0x28, and the file has no checksum over it.
