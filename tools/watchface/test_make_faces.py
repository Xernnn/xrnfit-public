"""Tests for make_faces.py: the colour frames, the face projects' structure, and the id patch.

    python3 -m unittest tools/watchface/test_make_faces.py    (needs Pillow; skipped without it)
"""
import importlib.util
import os
import sys
import unittest
import xml.etree.ElementTree as ET

HAVE_PIL = importlib.util.find_spec("PIL") is not None
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
if HAVE_PIL:
    import make_faces as mf


@unittest.skipUnless(HAVE_PIL, "needs Pillow")
class FramesTest(unittest.TestCase):
    def test_frames_start_at_zero_rise_and_end_at_three_times_the_goal(self):
        f = mf.frames(10_000)
        keys = [k for k, _ in f]
        self.assertEqual(0, keys[0])
        self.assertEqual(30_000, keys[-1])
        self.assertEqual(sorted(set(keys)), keys)
        self.assertEqual(20 + 4 * 5 + 1, len(f))

    def test_the_lap_follows_the_apps_colour_rule(self):
        under = mf.Lap(0.62)
        self.assertEqual(("under", "bronze"), (under.tier, under.next))
        self.assertAlmostEqual(0.62, under.share)
        silver = mf.Lap(1.64)
        self.assertEqual(("silver", "gold"), (silver.tier, silver.next))
        self.assertAlmostEqual(0.28, silver.share)
        master = mf.Lap(3.14)
        self.assertEqual(("master", None, 1.0), (master.tier, master.next, master.share))

    def test_the_medal_changes_at_each_multiple_of_the_goal(self):
        keys = mf.tier_keys(8_000)
        self.assertEqual("under", mf.tier_at(keys, 7_999))
        self.assertEqual("bronze", mf.tier_at(keys, 8_000))
        self.assertEqual("gold", mf.tier_at(keys, 16_000))
        self.assertEqual("master", mf.tier_at(keys, 24_000))


@unittest.skipUnless(HAVE_PIL, "needs Pillow")
class FacesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.faces = {key: make(10_000) for key, make in mf.all_faces().items()}

    def test_each_project_is_what_the_compiler_takes(self):
        for key, (face, _) in self.faces.items():
            with self.subTest(key):
                root = ET.fromstring(face.fprj().split("?>", 1)[1])
                self.assertEqual("3651", root.get("DeviceType"))
                widgets = root.find("Screen").findall("Widget")
                # The background first, the whole screen: a picture, or a list of them (Horizon's sky).
                self.assertIn(tuple(widgets[0].get(a) for a in ("Shape", "X", "Y", "Width", "Height")),
                              {("30", "0", "0", "320", "385"), ("31", "0", "0", "320", "385")})
                for w in widgets:
                    if w.get("Shape") == "27":
                        files = [w.get(a) for a in ("HourHand_ImageName", "MinuteHand_Image", "SecondHand_Image") if w.get(a)]
                        self.assertEqual(2, len(files[:2]))
                    else:
                        files = [f.split(":", 1)[-1] for f in (w.get("BitmapList") or w.get("Bitmap")).split("|")]
                    for f in files:
                        self.assertIn(f, face.images, f"{key}: {w.get('Name')} names {f}")
                    if w.get("Shape") == "32":
                        self.assertEqual(11, len(files), w.get("Name"))
                        sizes = {face.images[f].size for f in files}
                        self.assertEqual(1, len(sizes), w.get("Name"))
                    if w.get("Shape") == "31":
                        keys = [int(e.split(":", 1)[0].strip("()")) for e in w.get("BitmapList").split("|")]
                        self.assertLessEqual(len(keys), 255)
                        self.assertEqual(sorted(set(keys)), keys, w.get("Name"))
                        # The source's lowest value: months count from 1, the rest from 0.
                        self.assertEqual(1 if w.get("Index_Src") == mf.SRC_MONTH else 0, keys[0], w.get("Name"))
                        sizes = {face.images[f].size for f in files}
                        self.assertEqual(1, len(sizes), f"{key}: {w.get('Name')} pictures differ in size")
                    x, y = int(w.get("X")), int(w.get("Y"))
                    self.assertTrue(0 <= x and 0 <= y and x + int(w.get("Width")) <= 320 + 1, f"{key}: {w.get('Name')} off screen")

    def widgets(self, key):
        face, _ = self.faces[key]
        return [a for a, _ in face.widgets]

    def test_every_face_shows_the_steps_xrnfit_sends(self):
        steps = {"steps", "medal", "medal_icon", "track", "bar", "ladder", "side", "sun", "ring", "gauge", "stop",
                 "rule", "level", "gem", "trail", "flame", "grid"}
        for key in self.faces:
            if key == "probe":
                continue
            with self.subTest(key):
                sources = {w["Name"]: w.get("Value_Src") or w.get("Index_Src") for w in self.widgets(key)}
                used = {n: src for n, src in sources.items() if n in steps}
                self.assertTrue(used, key)
                self.assertEqual({mf.SRC_WEATHER_AQI}, set(used.values()), used)
                self.assertNotIn(mf.SRC_WATCH_STEPS, sources.values())
                # The temperature is the weather's again, not the steps.
                self.assertNotIn(mf.SRC_WEATHER_TEMP, set(used.values()))

    def test_the_watchs_own_steps_on_asking(self):
        try:
            mf.SRC_STEPS = mf.STEPS_FROM["watch"]
            face, _ = mf.all_faces()["gauge"](10_000)
            sources = {w["Name"]: w.get("Value_Src") or w.get("Index_Src") for w, _ in face.widgets}
            self.assertEqual(mf.SRC_WATCH_STEPS, sources["steps"])
            self.assertEqual(mf.SRC_WATCH_STEPS, sources["gauge"])
        finally:
            mf.SRC_STEPS = mf.STEPS_FROM["xrnfit"]

    def test_inks_digits_and_colon_cover_its_colour_exactly(self):
        ws = {w["Name"]: w for w in self.widgets("ink")}
        level = ws["level"]
        box = (level["X"], level["Y"], level["X"] + level["Width"], level["Y"] + level["Height"])
        parts = [ws[n] for n in ("h1", "h2", "colon", "m1", "m2")]
        x = box[0]
        for w in sorted(parts, key=lambda w: w["X"]):
            self.assertEqual((x, box[1], box[3]), (w["X"], w["Y"], w["Y"] + w["Height"]), w["Name"])
            x += w["Width"]
        self.assertEqual(box[2], x)
        face, _ = self.faces["ink"]
        # Black everywhere but the digit, through which the colour shows.
        eight = face.images[next(e.split(":")[1] for e in ws["h2"]["BitmapList"].split("|") if e.startswith("(8)"))]
        alpha = eight.getchannel("A")
        self.assertEqual(255, alpha.getpixel((0, 0)))
        self.assertLess(alpha.getextrema()[0], 10)

    def test_spokens_full_stop_is_one_small_hole_after_the_last_word(self):
        face, _ = self.faces["spoken"]
        ws = {w["Name"]: w for w in self.widgets("spoken")}
        for entry in ws["minutewords"]["BitmapList"].split("|"):
            im = face.images[entry.split(":")[1]]
            hole = im.getchannel("A").point(lambda a: 255 if a < 128 else 0).getbbox()
            self.assertIsNotNone(hole, entry)
            self.assertLessEqual(hole[2] - hole[0], 17, entry)
            self.assertLessEqual(hole[3] - hole[1], 17, entry)

    def test_the_hands_turn_about_the_dials_centre(self):
        face, _ = self.faces["dial"]
        hands = next(w for w in self.widgets("dial") if w["Shape"] == "27")
        for name, (cx, cy) in ((hands["HourHand_ImageName"], ("HourImage_rotate_xc", "HourImage_rotate_yc")),
                               (hands["MinuteHand_Image"], ("MinuteImage_rotate_xc", "MinuteImage_rotate_yc"))):
            im = face.images[name]
            self.assertEqual((320, 385), im.size)
            box = im.getbbox()
            # Pointing at 12, centred on the pivot's column, reaching below it by the tail.
            self.assertAlmostEqual(hands[cx], (box[0] + box[2]) / 2, delta=1)
            self.assertGreater(box[3], hands[cy])
            self.assertLess(box[1], hands[cy] - 60)

    def test_pictures_keep_to_256_colours(self):
        for key, (face, _) in self.faces.items():
            for name, im in face.images.items():
                self.assertLessEqual(len(im.getcolors(maxcolors=100_000) or range(100_001)), 256, f"{key}/{name}")

    def test_the_medal_stays_centred_with_the_steps_whatever_their_length(self):
        face, _ = self.faces["edge"]
        medal = next(w for w in face.widgets if w[0]["Name"] == "medal")[0]
        entries = [e.split(":", 1) for e in medal["BitmapList"].split("|")]
        lefts = {}
        for key, name in entries:
            im = face.images[name]
            lefts[int(key.strip("()"))] = im.getbbox()[0]
        # Four digits sit further right than five, so the pair stays centred.
        self.assertGreater(lefts[1000], lefts[10000])


@unittest.skipUnless(HAVE_PIL, "needs Pillow")
class IdTest(unittest.TestCase):
    def face_bytes(self, face_id=b"167210065"):
        b = bytearray(0x200)
        b[0:2] = b"\x5a\xa5"
        b[0x28:0x28 + len(face_id)] = face_id
        return b

    def test_the_id_is_replaced_in_place(self):
        b = self.face_bytes()
        mf.give_id(b, "167219102")
        self.assertEqual(b"167219102\0", bytes(b[0x28:0x32]))
        self.assertEqual(0x200, len(b))

    def test_an_id_of_another_length_is_refused(self):
        with self.assertRaises(SystemExit):
            mf.give_id(self.face_bytes(), "1672191")

    def test_a_file_whose_id_field_is_not_digits_is_refused(self):
        with self.assertRaises(SystemExit):
            mf.give_id(self.face_bytes(b"steps"), "167219102")


if __name__ == "__main__":
    unittest.main()
