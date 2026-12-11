"""Tests for import_history.py, on small made-up exports in the shapes Google Takeout and Renpho use.

    python3 -m unittest tools/test_import_history.py
"""
import json
import os
import shutil
import sys
import tempfile
import unittest
import zipfile
from contextlib import redirect_stdout
from datetime import datetime
from io import StringIO
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import import_history as ih  # noqa: E402


def ns(*when):
    return str(int(datetime(*when).timestamp() * 1_000_000_000))


def point(start, end, value, kind="intVal"):
    return {"startTimeNanos": start, "endTimeNanos": end, "fitValue": [{"value": {kind: value}}], "originDataSourceId": "raw:x"}


RENPHO_CSV = (
    "﻿No.,Date,Time,Weight(kg),BMI,Body Fat Percentage(%),Body Fat Mass(kg),Muscle Percentage(%),Muscle Mass(kg),"
    "Skeletal Muscle Percentage(%),Skeletal Muscle Mass(kg),Bone Percentage(%),Bone Mass(kg),Protein Percentage(%),"
    "Protein Mass(kg),Body Water Percentage(%),Body Water Mass(kg),Fat-Free Mass(kg),Subcutaneous Fat(%),Visceral Fat,"
    "BMR(kcal),Metabolic Age,WHR (Waist-to-Hip Ratio),Optimal Weight(kg),Remarks,\n"
    "1,2026.03.10,07:05:30,70.20,23.1,18.2,12.78,78.0,54.76,50.1,35.17,4.1,2.88,18.9,13.27,59.7,41.91,57.42,15.2,7,1580,29,--,--,,\n"
    "2,2026.03.09,07:01:00,70.50,23.2,--,--,--,--,--,--,--,--,--,--,--,--,--,--,--,--,--,--,--,,\n"
)


class Exports(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="xrnfit-import-")
        self.addCleanup(shutil.rmtree, self.dir)
        data = {
            ih.MERGED_STEPS: [point(ns(2026, 3, 10, 9, 0), ns(2026, 3, 10, 9, 1), 999)],  # counts more; not used
            ih.STEPS: [
                point(ns(2026, 3, 10, 9, 0), ns(2026, 3, 10, 9, 1), 100),
                point(ns(2026, 3, 10, 9, 30), ns(2026, 3, 10, 9, 31), 50),
                point(ns(2026, 3, 10, 10, 5), ns(2026, 3, 10, 10, 6), 7),
                point(ns(2026, 3, 10, 11, 0), ns(2026, 3, 10, 11, 1), 0),
            ],
            ih.WEIGHT: [
                point(ns(2026, 3, 10, 7, 6), ns(2026, 3, 10, 7, 6), 70.25, "fpVal"),  # Renpho's, seen by Fit
                point(ns(2025, 1, 2, 8, 0), ns(2025, 1, 2, 8, 0), 72.0, "fpVal"),  # an older scale's
            ],
            ih.BODY_FAT: [point(ns(2025, 1, 2, 8, 1), ns(2025, 1, 2, 8, 1), 19.5, "fpVal")],
            "derived_com.google.location.sample_com.google.android.gms_merge_location_samples.json": [
                point(ns(2026, 3, 10, 9, 0), ns(2026, 3, 10, 9, 0), 1.0, "fpVal")],
        }
        self.zip = os.path.join(self.dir, "takeout.zip")
        with zipfile.ZipFile(self.zip, "w") as z:
            for name, points in data.items():
                z.writestr(f"Takeout/Fit/All Data/{name}", json.dumps({"Data Source": "x", "Data Points": points}))
            z.writestr("Takeout/Fit/All Sessions/2026-03-10T00_00_00+11_00_SLEEP.json",
                       json.dumps({"fitnessActivity": "sleep", "startTime": "2026-03-09T12:10:00Z", "endTime": "2026-03-09T19:40:00Z"}))
            z.writestr("Takeout/Fit/All Sessions/2026-03-10T08_00_00+11_00_WALKING.json",
                       json.dumps({"fitnessActivity": "walking", "startTime": "2026-03-09T21:00:00Z", "endTime": "2026-03-09T21:30:00Z"}))
        self.csv = os.path.join(self.dir, "RENPHO Health-Test.csv")
        with open(self.csv, "w", encoding="utf-8") as f:
            f.write(RENPHO_CSV)

    def test_steps_are_summed_per_hour_from_the_series_fit_shows(self):
        steps = ih.fit_steps(ih.Takeout(self.zip))
        self.assertEqual([(s["id"], s["value"]) for s in steps], [("gf-steps-2026031009", 150), ("gf-steps-2026031010", 7)])
        self.assertEqual(steps[0]["end"] - steps[0]["start"], ih.HOUR_MS)

    def test_renpho_weighings_keep_the_apps_own_figures_and_leave_out_the_blanks(self):
        w = ih.renpho_weights(self.csv)
        self.assertEqual([r["id"] for r in w], ["renpho-20260310070530", "renpho-20260309070100"])
        body = w[0]["body"]
        self.assertEqual(body["fat"], 18.2)
        self.assertEqual(body["bmr"], 1580)
        self.assertEqual(body["metabolicAge"], 29)
        self.assertEqual(len(body), len(ih.RENPHO))
        self.assertEqual(w[1]["body"], {"bmi": 23.2})  # weight only: Renpho still works out BMI

    def test_fits_copy_of_a_renpho_weighing_is_skipped_and_older_scales_kept_with_their_fat(self):
        fit = ih.fit_weights(ih.Takeout(self.zip))
        kept = ih.without_duplicates(fit, ih.renpho_weights(self.csv))
        self.assertEqual(len(kept), 1)
        self.assertEqual(kept[0]["value"], 72.0)
        self.assertEqual(kept[0]["body"], {"fat": 19.5})

    def test_only_sleep_sessions_come_along_and_no_location(self):
        t = ih.Takeout(self.zip)
        sleep = ih.fit_sleep(t)
        self.assertEqual(len(sleep), 1)
        self.assertEqual(sleep[0]["end"] - sleep[0]["start"], 450 * 60_000)
        everything = ih.fit_steps(t) + ih.fit_weights(t) + sleep
        self.assertEqual({r["kind"] for r in everything}, {"steps", "weight", "sleep"})

    def test_an_unpacked_folder_reads_the_same_as_the_zip(self):
        folder = os.path.join(self.dir, "unpacked")
        with zipfile.ZipFile(self.zip) as z:
            z.extractall(folder)
        self.assertEqual(ih.fit_steps(ih.Takeout(folder)), ih.fit_steps(ih.Takeout(self.zip)))

    def test_ids_stay_the_same_so_a_second_run_changes_nothing(self):
        t = ih.Takeout(self.zip)
        self.assertEqual([r["id"] for r in ih.fit_steps(t)], [r["id"] for r in ih.fit_steps(ih.Takeout(self.zip))])

    def test_batches_stay_under_the_hubs_limits_and_sending_goes_source_by_source(self):
        records = [{"id": f"s{i}", "kind": "steps", "start": 1, "end": 2, "value": 1} for i in range(1234)]
        sizes = [len(b) for b in ih.batches(records)]
        self.assertEqual(sum(sizes), 1234)
        self.assertTrue(all(n <= ih.BATCH_RECORDS for n in sizes))
        bodies = []
        sent = ih.send(lambda body: bodies.append(body) or {"upserted": len(body["upsert"])}, "import-googlefit", records, say=lambda *a, **k: None)
        self.assertEqual(sent, 1234)
        self.assertEqual({b["source"] for b in bodies}, {"import-googlefit"})

    def test_a_dry_run_sends_nothing(self):
        self.assertEqual(ih.main(["--hub", "https://hub.invalid/xrnhub", "--takeout", self.zip, "--renpho", self.csv, "--dry-run"]), 0)

    def test_the_login_comes_from_the_keyrings_copy_by_default(self):
        # The plain ~/.config/xrnhub/netrc was removed on 2026-11-26; the login keyring's copy in RAM
        # is $XDG_RUNTIME_DIR/xrn-secret/hub.netrc. Without --netrc, a run looks there and, when
        # it isn't written yet (the keyring still locked), says which file it wanted.
        runtime = tempfile.mkdtemp(prefix="xrnfit-runtime-", dir=self.dir)
        want = os.path.join(runtime, "xrn-secret", "hub.netrc")
        with mock.patch.dict(os.environ, {"XDG_RUNTIME_DIR": runtime}), redirect_stdout(StringIO()):
            with self.assertRaises(SystemExit) as stop:
                ih.main(["--hub", "https://hub.invalid/xrnhub", "--renpho", self.csv])
        self.assertIn(want, str(stop.exception.code))
        self.assertNotIn(".config/xrnhub", str(stop.exception.code))


if __name__ == "__main__":
    unittest.main()
