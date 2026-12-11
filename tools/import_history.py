#!/usr/bin/env python3
"""Bring the old apps' history to xrnhub, so their clouds can be emptied.

    import_history.py --hub https://<server>/xrnhub [--takeout takeout-….zip] [--renpho "RENPHO Health-….csv"] [--dry-run]

- Google Fit (a Takeout zip, or the folder it unpacks to):
  - Steps come from Google's "estimated steps", the series Fit itself shows, summed per hour.
  - Weighings come from the merged series, with the body fat recorded beside each.
  - Sleep comes from sleep sessions.
  - Location, speed and activity segments are left behind.
- Renpho (its CSV export): every weighing, with the app's own body composition as `body`. A Fit
  weighing within 10 minutes and 0.3 kg of a Renpho one is the same weighing and is skipped.

Each record keeps the same id however often this runs, so running it again changes nothing. The hub
counts one source per day, so imported days never add to what the watch sends. Sign-in comes from a
netrc file (default: the login keyring's copy in RAM, $XDG_RUNTIME_DIR/xrn-secret/hub.netrc). The
address is passed in, never written here.

Standard library only.
"""
import argparse
import base64
import csv
import glob
import io
import json
import netrc
import os
import sys
import time
import urllib.error
import urllib.request
import zipfile
from collections import Counter, defaultdict
from datetime import datetime
from urllib.parse import urlparse

HOUR_MS = 3_600_000
DAY_MS = 86_400_000
BATCH_RECORDS = 500
BATCH_BYTES = 200_000

# "estimated_steps" is the series Fit itself shows: on a real export it equals Fit's daily summary on
# more than nine days in ten and in total. "merge_step_deltas" counted about 7% more.
STEPS = "derived_com.google.step_count.delta_com.google.android.gms_estimated_steps.json"
MERGED_STEPS = "derived_com.google.step_count.delta_com.google.android.gms_merge_step_deltas.json"
WEIGHT = "derived_com.google.weight_com.google.android.gms_merge_weight.json"
BODY_FAT = "derived_com.google.body.fat.percentage_com.google.android.gms_merged.json"

# Renpho's CSV columns, as xrnhub names the figures (docs/api.md, "Sending health records"), and
# the range xrnhub takes for each: a figure outside it is left out rather than refusing the batch.
RENPHO = {
    "BMI": ("bmi", 5, 100),
    "Body Fat Percentage(%)": ("fat", 1, 75),
    "Body Fat Mass(kg)": ("fatKg", 0, 300),
    "Muscle Percentage(%)": ("musclePercent", 0, 100),
    "Muscle Mass(kg)": ("muscleKg", 0, 300),
    "Skeletal Muscle Percentage(%)": ("skeletalPercent", 0, 100),
    "Skeletal Muscle Mass(kg)": ("skeletalKg", 0, 300),
    "Bone Percentage(%)": ("bonePercent", 0, 100),
    "Bone Mass(kg)": ("boneKg", 0, 20),
    "Protein Percentage(%)": ("proteinPercent", 0, 100),
    "Body Water Percentage(%)": ("waterPercent", 0, 100),
    "Fat-Free Mass(kg)": ("fatFreeKg", 0, 300),
    "Subcutaneous Fat(%)": ("subcutaneousPercent", 0, 100),
    "Visceral Fat": ("visceral", 0, 60),
    "BMR(kcal)": ("bmr", 300, 10_000),
    "Metabolic Age": ("metabolicAge", 5, 120),
}


# ---- reading --------------------------------------------------------------------------------------


class Takeout:
    """The Fit part of a Takeout export, from the zip or from the folder it unpacks to."""

    def __init__(self, path):
        self.path = path
        self.zip = zipfile.ZipFile(path) if zipfile.is_zipfile(path) else None

    def _names(self):
        if self.zip:
            return self.zip.namelist()
        return [os.path.relpath(p, self.path) for p in glob.glob(os.path.join(self.path, "**", "*"), recursive=True)]

    def _read(self, name):
        if self.zip:
            return self.zip.read(name)
        with open(os.path.join(self.path, name), "rb") as f:
            return f.read()

    def data(self, file_name):
        """The data points of one "All Data" file, or [] if the export doesn't have it."""
        for name in self._names():
            if name.replace("\\", "/").endswith("Fit/All Data/" + file_name):
                doc = json.loads(self._read(name))
                return doc.get("Data Points", doc.get("dataPoints", []))
        return []

    def sessions(self):
        for name in self._names():
            if "Fit/All Sessions/" in name.replace("\\", "/") and name.endswith(".json"):
                try:
                    yield json.loads(self._read(name))
                except ValueError:
                    continue


def value_of(point):
    v = (point.get("fitValue") or [{}])[0].get("value", {})
    return v.get("intVal", v.get("fpVal"))


def hour_start(ms):
    t = datetime.fromtimestamp(ms / 1000)
    return int(t.replace(minute=0, second=0, microsecond=0).timestamp() * 1000)


def fit_steps(takeout, series=STEPS):
    """Steps per local hour, from the series Fit shows."""
    hours = defaultdict(int)
    for p in takeout.data(series):
        n = value_of(p)
        if not isinstance(n, int) or n <= 0:
            continue
        hours[hour_start(int(p["startTimeNanos"]) // 1_000_000)] += n
    out = []
    for start, n in sorted(hours.items()):
        stamp = datetime.fromtimestamp(start / 1000).strftime("%Y%m%d%H")
        out.append({"id": f"gf-steps-{stamp}", "kind": "steps", "start": start, "end": start + HOUR_MS, "value": min(n, 100_000)})
    return out


def fit_weights(takeout):
    """Fit's merged weighings, each with the body fat recorded within two minutes of it."""
    fats = [(int(p["startTimeNanos"]) // 1_000_000, value_of(p)) for p in takeout.data(BODY_FAT)]
    out = []
    for p in takeout.data(WEIGHT):
        kg = value_of(p)
        if not isinstance(kg, (int, float)) or not 2 <= kg <= 300:
            continue
        at = int(p["startTimeNanos"]) // 1_000_000
        rec = {"id": f"gf-weight-{at}", "kind": "weight", "start": at, "value": round(float(kg), 2)}
        near = [f for t, f in fats if abs(t - at) <= 120_000 and isinstance(f, (int, float)) and 1 <= f <= 75]
        if near:
            rec["body"] = {"fat": round(float(near[0]), 1)}
        out.append(rec)
    return out


def ms_of(text):
    """A Takeout session time ("2021-03-01T22:10:00.000Z") as epoch ms."""
    return int(datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp() * 1000)


def fit_sleep(takeout):
    out = []
    for s in takeout.sessions():
        if s.get("fitnessActivity") != "sleep":
            continue
        try:
            start, end = ms_of(s["startTime"]), ms_of(s["endTime"])
        except (KeyError, ValueError):
            continue
        if 0 < end - start <= DAY_MS:
            out.append({"id": f"gf-sleep-{start}", "kind": "sleep", "start": start, "end": end})
    return out


def number(text):
    try:
        return float(text)
    except (TypeError, ValueError):
        return None


def renpho_weights(path):
    """Every weighing in Renpho's CSV export, with the app's own body composition."""
    out = []
    with open(path, encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f):
            kg = number(row.get("Weight(kg)"))
            try:
                at = datetime.strptime(f"{row['Date'].strip()} {row['Time'].strip()}", "%Y.%m.%d %H:%M:%S")
            except (KeyError, ValueError):
                continue
            if kg is None or not 2 <= kg <= 300:
                continue
            ms = int(at.timestamp() * 1000)
            body = {}
            for column, (name, lo, hi) in RENPHO.items():
                v = number(row.get(column))
                if v is not None and lo <= v <= hi:
                    body[name] = v
            rec = {"id": f"renpho-{at:%Y%m%d%H%M%S}", "kind": "weight", "start": ms, "value": kg}
            if body:
                rec["body"] = body
            out.append(rec)
    return out


def without_duplicates(fit, renpho):
    """Fit's copy of a weighing Renpho also has (within 10 minutes and 0.3 kg) is left out."""
    return [w for w in fit if not any(abs(w["start"] - r["start"]) <= 600_000 and abs(w["value"] - r["value"]) <= 0.3 for r in renpho)]


# ---- sending ----------------------------------------------------------------------------------------


def batches(records):
    batch, size = [], 0
    for r in records:
        n = len(json.dumps(r)) + 1
        if batch and (len(batch) >= BATCH_RECORDS or size + n > BATCH_BYTES):
            yield batch
            batch, size = [], 0
        batch.append(r)
        size += n
    if batch:
        yield batch


def poster(hub, login, password):
    auth = "Basic " + base64.b64encode(f"{login}:{password}".encode()).decode()

    def post(body):
        req = urllib.request.Request(hub.rstrip("/") + "/api/health", data=json.dumps(body).encode(), method="POST",
                                     headers={"Authorization": auth, "Content-Type": "application/json", "X-Device": "import_history"})
        for attempt in range(5):
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    return json.loads(r.read())
            except urllib.error.HTTPError as e:
                if e.code == 429 or e.code >= 500:
                    time.sleep(5 * (attempt + 1))
                    continue
                raise SystemExit(f"the hub refused a batch ({e.code}): {e.read().decode(errors='replace')[:200]}")
        raise SystemExit("the hub kept failing; nothing past this batch was sent")

    return post


def send(post, source, records, say=print):
    sent = 0
    for b in batches(records):
        answer = post({"source": source, "upsert": b})
        sent += answer.get("upserted", len(b))
        say(f"  {source}: {sent}/{len(records)}", end="\r")
    say(f"  {source}: {sent} records sent" + " " * 10)
    return sent


def summary(source, records):
    by = Counter((r["kind"], datetime.fromtimestamp(r["start"] / 1000).strftime("%Y-%m")) for r in records)
    kinds = Counter(r["kind"] for r in records)
    steps = sum(r["value"] for r in records if r["kind"] == "steps")
    lines = [f"{source}: " + ", ".join(f"{n} {k}" for k, n in sorted(kinds.items())) + (f" ({steps:,} steps in all)" if steps else "")]
    months = sorted({m for _, m in by})
    if months:
        lines.append(f"  {months[0]} to {months[-1]}, {len(months)} months")
    return "\n".join(lines)


def default_netrc():
    """The sync login as the laptop keeps it: the login keyring's copy in RAM, which
    xrn-secret-runtime writes at login ($XDG_RUNTIME_DIR/xrn-secret/hub.netrc)."""
    runtime = os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}"
    return os.path.join(runtime, "xrn-secret", "hub.netrc")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--hub", required=True, help="the hub's address, ending in /xrnhub")
    ap.add_argument("--takeout", help="Google Takeout zip (or unpacked folder) with Fit in it")
    ap.add_argument("--renpho", help="Renpho's CSV export")
    ap.add_argument("--netrc", default=default_netrc(), help="the sync login (default: the keyring's copy in RAM)")
    ap.add_argument("--dry-run", action="store_true", help="count what would be sent, send nothing")
    ap.add_argument("--forget-merged", action="store_true", help="remove hours a run with the merged step series left behind")
    a = ap.parse_args(argv)
    if not (a.takeout or a.renpho):
        ap.error("give --takeout and/or --renpho")

    renpho = renpho_weights(a.renpho) if a.renpho else []
    plan = []
    if a.takeout:
        t = Takeout(a.takeout)
        plan.append(("import-googlefit", fit_steps(t) + without_duplicates(fit_weights(t), renpho) + fit_sleep(t)))
    if renpho:
        plan.append(("import-renpho", renpho))
    for source, records in plan:
        print(summary(source, records))
    if a.dry_run:
        print("dry run: nothing sent")
        return 0
    host = urlparse(a.hub).hostname
    if not os.path.exists(a.netrc):
        raise SystemExit(f"no login file at {a.netrc}: unlock the login keyring, or pass --netrc")
    auth = netrc.netrc(a.netrc).authenticators(host)
    if not auth:
        raise SystemExit(f"no login for {host} in {a.netrc}")
    post = poster(a.hub, auth[0], auth[2])
    for source, records in plan:
        send(post, source, records)
    if a.takeout and a.forget_merged:
        # The first import used the merged series; drop the hours only it had, so none outlive it.
        t = Takeout(a.takeout)
        keep = {r["id"] for r in fit_steps(t)}
        stale = [r["id"] for r in fit_steps(t, MERGED_STEPS) if r["id"] not in keep]
        for i in range(0, len(stale), 1000):
            post({"source": "import-googlefit", "delete": stale[i:i + 1000]})
        print(f"  import-googlefit: {len(stale)} hours only the merged series had, removed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
