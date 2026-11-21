#!/usr/bin/env python3
"""Writes the made-up test files in app/src/test/resources/sample.

Everything here is invented: the days, the steps, the heart rates, the night, the weighing and the
scale's address. The files follow the formats of the real ones the watch and the scale send, so
the parsers are tested on whole files without anyone's health data:

- watch/*.bin: Redmi Watch 5 Active activity files, each a 7-byte file id, a pad byte, the body
  and a CRC-32 (daily details v3, daily summary v5, manual samples v1, sleep details v2), named as
  Gadgetbridge names them (local start time, type, subtype, detail, version).
- qn-weighing.jsonl: one weighing on a QN scale as the capture tool logs it (adverts, the GATT
  table, every frame each way with its checksum), at a made-up address in RFC 7042's
  documentation range.
- README.md: what each file holds, which the tests check.

    python3 tools/make_samples.py            # write them
    python3 tools/make_samples.py --check    # exit 1 if the committed files differ
"""
import argparse
import json
import math
import os
import struct
import sys
import textwrap
import zlib
from datetime import datetime, timedelta, timezone

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "test", "resources", "sample")

SUMMER = timezone(timedelta(hours=11))  # Sydney in March
WINTER = timezone(timedelta(hours=10))  # Sydney in July


def epoch(day, time, tz=SUMMER):
    return int(datetime.fromisoformat(f"{day}T{time}").replace(tzinfo=tz).timestamp())


# ---- watch files ----------------------------------------------------------------------------

def file_id(ts, tz, version, subtype, detail, type_=0):
    quarters = int(tz.utcoffset(None).total_seconds() // 900)
    return struct.pack("<IbbB", ts, quarters, version, (type_ << 7) | (subtype << 2) | detail)


def whole(fid, body, pad=0):
    b = fid + bytes([pad]) + body
    return b + struct.pack("<I", zlib.crc32(b) & 0xFFFFFFFF)


def name(ts, tz, version, subtype, detail, type_=0):
    local = datetime.fromtimestamp(ts, tz).strftime("%Y%m%dT%H%M%S")
    return f"{local}_{type_:02X}_{subtype:02X}_{detail:02X}_v{version}.bin"


# Daily details v3: one nibble per group says it is there and which of its values count. The
# watch's header: steps word, active calories, an unknown byte, distance, heart rate, then
# (energy and an unknown word absent) SpO2 and stress. Nine bytes a minute.
DETAILS_HEADER = bytes.fromhex("beecc00cc0")


def minute(steps=0, kcal=0, distance=0, hr=0, spo2=0, stress=255):
    return struct.pack("<HBBHBBB", steps & 0x3FFF, kcal & 0x3F, 0, distance, hr, spo2, stress)


def details(start, tz, minutes):
    body = DETAILS_HEADER + b"".join(minute(**m) for m in minutes)
    return name(start, tz, 3, 0, 0), whole(file_id(start, tz, 3, 0, 0), body)


# Daily summary v5: a 4-byte validity bitmap, then the slots in Gadgetbridge's order. The watch
# writes 30 of the 32 and sets the bits below.
SUMMARY_BITMAP = bytes.fromhex("fffdf8fc")
SLOT_BYTES = [4, 2, 1, 1, 1, 4, 1, 4, 1, 1, 1, 1, 3, 2, 2, 1, 1, 4, 1, 4, 1, 2, 2, 1, 1, 1, 1, 2, 1, 1]


def summary(start, tz, slots):
    body = SUMMARY_BITMAP + b"".join(v.to_bytes(n, "little") for v, n in zip(slots, SLOT_BYTES))
    return name(start, tz, 5, 0, 1), whole(file_id(start, tz, 5, 0, 1), body)


def summary_slots(steps=0, kcal=0, resting=0, hr_max=0, hr_max_at=0, hr_min=0, hr_min_at=0, hr_avg=0,
                  stress=(0, 0, 0), standing=0, calories=0, spo2_max=0, spo2_max_at=0, spo2_min=0,
                  spo2_min_at=0, spo2_avg=0, vitality=(0, 0, 0, 0)):
    return [steps, kcal, 0, resting, hr_max, hr_max_at, hr_min, hr_min_at, hr_avg, *stress, standing,
            calories, 0, 0, spo2_max, spo2_max_at, spo2_min, spo2_min_at, spo2_avg, 0, 0, 0, *vitality, 0, 0]


# Manual samples v1: header e0 (the watch's; Gadgetbridge's own tests have ff), then u32 time,
# u8 type (1 heart rate, 2 SpO2, 3 stress), u8 value.
def manual(at, tz, kind, value):
    body = b"\xe0" + struct.pack("<IBB", at, kind, value)
    return name(at, tz, 1, 6, 0), whole(file_id(at, tz, 1, 6, 0), body)


# Sleep details v2: header ff, awake flag, bed and wake time, a heart-rate series (the watch
# leaves it empty) and an SpO2 series, then packets: magic, header length 17, u64 time, parity,
# type, u16 big-endian length, data. Some types carry flags where the length is and no data.
MAGIC = bytes.fromhex("fbfafcff")
NO_DATA = {0x2, 0x3, 0x9, 0xC, 0xD, 0xE, 0xF, 0x12}
AWAKE, LIGHT, DEEP, REM = 0, 1, 2, 3


class Noise:
    """A small fixed sequence of bytes for the packets nothing reads (Park-Miller)."""

    def __init__(self, seed):
        self.x = seed

    def bytes(self, n):
        out = bytearray()
        for _ in range(n):
            self.x = self.x * 48271 % 0x7FFFFFFF
            out.append(self.x & 0xFF)
        return bytes(out)


def packet(type_, ts, data=b"", parity=0, length=None):
    length = len(data) if length is None else length
    head = MAGIC + bytes([17]) + struct.pack("<Q", ts) + bytes([parity, type_]) + struct.pack(">H", length)
    return head + (b"" if type_ in NO_DATA else data)


def stage_packet(ts, changes):
    return packet(17, ts, b"".join(struct.pack(">H", (s << 12) | m) for s, m in changes))


def sleep_summary(ts, changes, parity=0):
    total = sum(m for _, m in changes)
    by = {s: sum(m for t, m in changes if t == s) for s in (AWAKE, LIGHT, DEEP, REM)}
    data = bytes([0x4E]) + struct.pack(">HHHHH", total, by[AWAKE], by[LIGHT], by[REM], by[DEEP]) + bytes([0x03, 0x00])
    return packet(16, ts, data, parity)


def night(bed, wake, segments, seed):
    """[segments]: (start, stage changes), one stage packet and one summary each."""
    noise = Noise(seed)
    spo2_first = bed + 32 * 60
    count = (wake - spo2_first) // 60
    spo2 = bytes(94 + (i * 7) % 5 if i % 5 == 0 else 0 for i in range(count))
    body = bytes([0xFF, 0]) + struct.pack("<II", bed, wake)
    body += struct.pack("<HH", 60, 0)  # heart rate: none
    body += struct.pack("<HHI", 60, count, spo2_first) + spo2
    ns = bed * 1_000_000_000
    for i in range(6):  # type 0: 150 bytes a minute or so of something; skipped
        body += packet(0, ns + i * 60_000_000_000, noise.bytes(150), parity=i % 2)
    body += packet(3, ns, length=11) + bytes(range(1, 12))  # flags in the length, then bytes before the next magic
    for i, (start, changes) in enumerate(segments):
        body += sleep_summary(start, changes, parity=i % 2)
        body += stage_packet(start, changes)
    body += packet(10, ns, noise.bytes(8)) + packet(11, ns, noise.bytes(16), parity=1)
    body += packet(2, ns, length=0, parity=1)
    body += packet(0x65, ns, noise.bytes(4))
    return body


def sleep_file(bed, wake, tz, segments, seed):
    at = wake - wake % 60
    return name(at, tz, 2, 8, 0), whole(file_id(at, tz, 2, 8, 0), night(bed, wake, segments, seed))


# ---- the made-up days -----------------------------------------------------------------------

EVENING = epoch("2026-03-14", "18:20:01")
EVENING_MINUTES = 200
EVENING_STEPS = {7: 41, 15: 63, 16: 58, 88: 12, 140: 35, 141: 27}
EVENING_KCAL = {15: 1, 16: 1, 140: 2}
EVENING_HR = {12: 81, 60: 66, 95: 70, 96: 74, 130: 92, 131: 88, 170: 64}
EVENING_SPO2 = {100: 96, 150: 98, 160: 95}
EVENING_STRESS = {101: 42, 175: 18}

# Spot checks, each in the details' minute it was taken in.
SPO2_CHECK = EVENING + 100 * 60 + 16
STRESS_CHECK = EVENING + 101 * 60 + 39
HEART_CHECK = epoch("2026-03-15", "07:52:30")

SHORT = epoch("2026-03-14", "18:05:12")

WINTER_START = epoch("2026-07-02", "00:00:00", WINTER)
WINTER_MINUTES = 300
WINTER_WALK = range(200, 230)

BED = epoch("2026-03-14", "23:05:20")
FIRST_PART = [(LIGHT, 40), (DEEP, 55), (LIGHT, 70), (REM, 25), (DEEP, 45), (LIGHT, 80), (REM, 30), (AWAKE, 7),
              (LIGHT, 60), (DEEP, 20), (LIGHT, 30)]
WAKE = BED + 60 * sum(m for _, m in FIRST_PART)
SECOND_PART = [(AWAKE, 22), (LIGHT, 22)]
WAKE_LATER = WAKE + 60 * sum(m for _, m in SECOND_PART)


def evening_minutes():
    out = []
    for i in range(EVENING_MINUTES):
        steps = EVENING_STEPS.get(i, 0)
        out.append(dict(steps=steps, kcal=EVENING_KCAL.get(i, 0), distance=round(steps * 0.7),
                        hr=EVENING_HR.get(i, 0), spo2=EVENING_SPO2.get(i, 0), stress=EVENING_STRESS.get(i, 255)))
    return out


def winter_minutes():
    out = []
    for i in range(WINTER_MINUTES):
        steps = 84 + (i * 5) % 31 if i in WINTER_WALK else 0
        hr = 52 + (i // 10) % 6 if i % 10 == 0 else 0
        if i in WINTER_WALK and i % 10 == 0:
            hr = 104
        out.append(dict(steps=steps, kcal=3 if steps else 0, distance=round(steps * 0.72), hr=hr))
    return out


def at_minute(start, i):
    return start + i * 60


def watch_files():
    files = {}
    ev = evening_minutes()
    files.update([details(EVENING, SUMMER, ev)])
    hrs = list(EVENING_HR.values())
    files.update([summary(EVENING, SUMMER, summary_slots(
        steps=sum(EVENING_STEPS.values()), kcal=sum(EVENING_KCAL.values()), resting=68,
        # The watch stamps a heart rate's or SpO2's extreme at the end of its minute.
        hr_max=max(hrs), hr_max_at=at_minute(EVENING, 130) + 59, hr_min=min(hrs), hr_min_at=at_minute(EVENING, 170) + 59,
        hr_avg=round(sum(hrs) / len(hrs)), stress=(30, 42, 18), standing=(1 << 18) | (1 << 19), calories=312,
        spo2_max=98, spo2_max_at=at_minute(EVENING, 150) + 59, spo2_min=95, spo2_min_at=at_minute(EVENING, 160) + 59,
        spo2_avg=96, vitality=(3, 1, 0, 41)))])

    files.update([details(SHORT, SUMMER, [{}, {}])])
    files.update([summary(SHORT, SUMMER, summary_slots())])

    wm = winter_minutes()
    files.update([details(WINTER_START, WINTER, wm)])
    whrs = [m["hr"] for m in wm if m["hr"]]
    files.update([summary(WINTER_START, WINTER, summary_slots(
        steps=sum(m["steps"] for m in wm), kcal=sum(m["kcal"] for m in wm), resting=53,
        hr_max=max(whrs), hr_max_at=at_minute(WINTER_START, 200) + 59, hr_min=min(whrs), hr_min_at=at_minute(WINTER_START, 0) + 59,
        hr_avg=round(sum(whrs) / len(whrs)), standing=1 << 3, calories=95))])

    files.update([manual(SPO2_CHECK, SUMMER, 2, 96)])
    files.update([manual(STRESS_CHECK, SUMMER, 3, 42)])
    files.update([manual(HEART_CHECK, SUMMER, 1, 71)])

    files.update([sleep_file(BED, WAKE, SUMMER, [(BED, FIRST_PART)], seed=314)])
    files.update([sleep_file(BED, WAKE_LATER, SUMMER, [(BED, FIRST_PART), (WAKE, SECOND_PART)], seed=315)])
    return files


# ---- the scale ------------------------------------------------------------------------------

ADDRESS = "00:00:5E:00:53:01"  # RFC 7042: documentation only
SCALE_EPOCH = 946_702_800  # openScale's: the scale counts seconds from here
CAPTURE = epoch("2026-03-14", "07:12:30")
KG, R1, R2 = 78.45, 512, 510
OPENSCALE_PROFILE = (False, 33, 172)  # what the handshake sends without one of its own


def scale_fat(kg, impedance, female, age, height):
    """Body.kt's scaleFat: what the scale works out for a profile (QingNiu's 0x04)."""
    bmi = kg / (height / 100) ** 2
    fat = 1.545 * bmi + 0.097 * age - 12.689 if female else 1.524 * bmi + 0.103 * age - 21.992
    return min(max(math.floor((fat - 500.0 / impedance) * 10 + 0.5) / 10, 1.0), 60.0)


FAT = scale_fat(KG, R1, *OPENSCALE_PROFILE)


def summed(*values):
    b = bytes(values)
    return b + bytes([sum(b) % 256])


def hexs(b):
    return " ".join(f"{x:02x}" for x in b)


def le32(v):
    return list(struct.pack("<I", v))


def weight_frame(state, kg, r1=0, r2=0, fat=0.0):
    w = round(kg * 100)
    f = round(fat * 10)
    return summed(0x10, 0x0E, 0xFF, 0x01, state, w >> 8, w & 0xFF, r1 >> 8, r1 & 0xFF, r2 >> 8, r2 & 0xFF, f >> 8, f & 0xFF)


def be(b, i):
    return (b[i] << 8) | b[i + 1]


def frame_notes(b):
    """What the capture tool printed beside each frame, worked out the same way."""
    op = b[0]
    if op == 0x10:
        return {"weight_orig_be34": be(b, 3) / 10, "stable_b5": b[5], "r1_be67": be(b, 6), "r2_be89": be(b, 8),
                "weight_es30m_be56": be(b, 5) / 10, "stable_b4": b[4]}
    if op == 0x23:
        return {"stored_weight_be1011": be(b, 10) / 100, "stored_secs_le69": struct.unpack_from("<I", b, 6)[0],
                "stored_r1_le1314": b[13] | (b[14] << 8)}
    if op == 0x12:
        return {"factor": 100.0 if b[10] == 1 else 10.0}
    return {}


def capture():
    fff1, fff2 = "0000fff1-0000-1000-8000-00805f9b34fb", "0000fff2-0000-1000-8000-00805f9b34fb"
    u = "0000{:04x}-0000-1000-8000-00805f9b34fb".format
    lines = []
    t = [0.0]

    def log(dt, kind, **kw):
        t[0] = round(t[0] + dt, 3)
        lines.append({"t": t[0], "kind": kind, **kw})

    def frame(dt, b):
        log(dt, "frame", char=fff1, op=f"0x{b[0]:02x}", hex=hexs(b), **frame_notes(b))

    def sent(dt, b):
        log(dt, "sent", char=fff2, hex=hexs(b), response=True)

    secs = CAPTURE - SCALE_EPOCH
    mac = bytes.fromhex(ADDRESS.replace(":", ""))[::-1]
    log(0, "waiting", address=ADDRESS, seconds=600.0)
    log(31.402, "advert", name="QN-Scale", rssi=-52, services=[u(0xFFE0)], manufacturer={})
    log(1.318, "connected")
    for service, char, props in [
        (0xAE00, 0xAE02, ["notify"]), (0xAE00, 0xAE01, ["write-without-response"]), (0x1800, 0x2A00, ["read"]),
        (0x180A, 0x2A25, ["read"]), (0x180A, 0x2A23, ["read"]), (0x180A, 0x2A29, ["read"]), (0x180A, 0x2A26, ["read"]),
        (0x180F, 0x2A19, ["read"]), (0xFFF0, 0xFFF1, ["notify"]), (0xFFF0, 0xFFF2, ["write-without-response", "write"]),
    ]:
        log(0, "char", service=u(service), char=u(char), props=props)
    log(0.259, "subscribed", char=fff1)
    frame(0.09, summed(0x12, 0x12, 0xFF, *mac, 0x03, 0x17, 0x14, 0x00, 0x01, 0x05, 0x9F, 0x30))
    sent(0.09, summed(0x13, 0x09, 0xFF, 0x01, 0x10, 0, 0, 0))
    sent(0.09, bytes([0x02] + le32(secs)))
    frame(0.045, summed(0x14, 0x0B, 0xFF, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00))
    sent(0.09, summed(0x20, 0x08, 0xFF, *le32(secs + 1)))
    frame(0.09, summed(0x21, 0x06, 0xFF, 0x01, 0x3D))
    sent(0.09, summed(0xA0, 0x0D, 0x04, 0xFE, 0, 0, 0, 0, 0, 0, 0, 0))
    female, age, height = OPENSCALE_PROFILE
    mm = height * 10
    sent(0.09, summed(0xA0, 0x0D, 0x02, 0x01, 0x00, 0x08, int(female), age, mm >> 8, mm & 0xFF, 0x04, 0x02))
    sent(0.09, summed(0x22, 0x06, 0xFF, 0x00, 0x03))
    frame(0, summed(0xA1, 0x06, 0x04, 0xFE, 0x01))
    frame(0, summed(0xA1, 0x06, 0x02, 0x01, 0x01))
    frame(0, weight_frame(0, KG - 0.6))
    stored = secs - 2 * 86400 - 3611
    frame(0.315, summed(0x23, 0x13, 0xFF, 0x01, 0x01, 0xF0, *le32(stored), 0x04, 0x51, 0x02, 0x08, 0x01, 0xFC, 0x00, 0x00))
    frame(0.45, summed(0x23, 0x13, 0xFF, 0x00, 0x00, 0x00, *le32(secs - 9), 0, 0, 0, 0, 0, 0, 0, 0))
    for _ in range(4):
        frame(0.495, weight_frame(1, KG))
    for _ in range(12):
        frame(0.495, weight_frame(2, KG, R1, R2, FAT))
    log(31.042, "done", connected=False)
    return "".join(json.dumps(line) + "\n" for line in lines)


# ---- README ---------------------------------------------------------------------------------

def readme(files):
    def t(ts, tz=SUMMER):
        return datetime.fromtimestamp(ts, tz).strftime("%H:%M:%S")

    names = sorted(files)
    steps = ", ".join(f"{s} @ {t(at_minute(EVENING, i))}" for i, s in EVENING_STEPS.items())
    hrs = ", ".join(f"{h} @ {t(at_minute(EVENING, i))}" for i, h in EVENING_HR.items())
    spo2 = ", ".join(f"{v} @ {t(at_minute(EVENING, i))}" for i, v in EVENING_SPO2.items())
    stress = ", ".join(f"{v} @ {t(at_minute(EVENING, i))}" for i, v in EVENING_STRESS.items())
    first = {s: sum(m for t_, m in FIRST_PART if t_ == s) for s in (AWAKE, LIGHT, DEEP, REM)}
    # Wrapped at the spaces between readings, never inside "41 @ 18:27:01".
    evening = textwrap.fill(f"- 2026-03-14 18:20:01, daily details v3: {EVENING_MINUTES} minutes; steps {steps}; "
                            f"heart rate {hrs}; SpO2 {spo2}; stress {stress}.".replace(" @ ", "\0"),
                            width=100, subsequent_indent="  ").replace("\0", " @ ")
    return f"""Made-up files in the formats of the real ones, written by `tools/make_samples.py`; don't edit them
by hand. None of it is anyone's data: the days, the night, the weighing and the scale's address
({ADDRESS}, from RFC 7042's documentation range) are invented. Times are Sydney time
(UTC+11 in March, UTC+10 in July).

`watch/`: Redmi Watch 5 Active activity files: 7-byte file id, pad byte, body, CRC-32, named as
Gadgetbridge names them (local start time, type, subtype, detail, version).
{chr(10).join(f"- `{n}`" for n in names)}

What they hold, which the tests check:
{evening}
- Its daily summary v5: {sum(EVENING_STEPS.values())} steps, resting heart rate 68, heart rate {min(EVENING_HR.values())} to {max(EVENING_HR.values())},
  SpO2 95 to 98, each extreme stamped at the end of its minute.
- 2026-03-14 18:05:12: two minutes with nothing measured, and a summary of zeros.
- 2026-07-02 00:00:00 (UTC+10), daily details v3 and summary v5: {WINTER_MINUTES} minutes, a walk from
  03:20 to 03:49.
- Manual samples v1 (header e0, as the watch writes them): SpO2 96 at {t(SPO2_CHECK)}, stress 42 at
  {t(STRESS_CHECK)}, heart rate 71 at {t(HEART_CHECK)} the next morning.
- Sleep details v2: in bed {t(BED)}, up {t(WAKE)} ({first[LIGHT]} min light, {first[DEEP]} deep, {first[REM]} REM, {first[AWAKE]} awake),
  then the same night again up to {t(WAKE_LATER)} with {SECOND_PART[0][1]} more minutes awake and {SECOND_PART[1][1]} light. No heart-rate
  series (the watch writes none); an SpO2 series and packets the parser steps over.

`qn-weighing.jsonl`: one weighing on a QN scale, logged as the capture tool logs one. With the
handshake's default profile (a man of 33, 172 cm, openScale's) the scale's final frame carries
{KG} kg, impedances {R1} and {R2} ohms, and body fat {FAT}%, which is what xrnfit's formula works
out for that weighing.
"""


def build():
    out = {f"watch/{n}": b for n, b in watch_files().items()}
    out["qn-weighing.jsonl"] = capture().encode()
    out["README.md"] = readme(watch_files()).encode()
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--check", action="store_true", help="compare with the committed files instead of writing")
    ap.add_argument("--out", default=OUT, help=argparse.SUPPRESS)
    args = ap.parse_args(argv)
    files = build()
    if args.check:
        stale = [p for p, b in files.items() if not os.path.exists(os.path.join(args.out, p))
                 or open(os.path.join(args.out, p), "rb").read() != b]
        have = {os.path.relpath(os.path.join(d, f), args.out) for d, _, fs in os.walk(args.out) for f in fs}
        extra = sorted(have - set(files))
        for p in stale:
            print(f"out of date: {p}", file=sys.stderr)
        for p in extra:
            print(f"not written by this script: {p}", file=sys.stderr)
        return 1 if stale or extra else 0
    for p, b in files.items():
        path = os.path.join(args.out, p)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(b)
    print(f"wrote {len(files)} files to {os.path.relpath(args.out, ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
