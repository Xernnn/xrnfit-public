#!/usr/bin/env python3
"""Draws xrnfit's watch faces for the Redmi Watch 5 Active and turns them into face files.

Four faces, each coloured the way the app colours a day: under the goal a blue share of the
track; from the goal on the track is the colour reached and the next colour fills over it; at
three times the goal all garnet. The figures stay white (a digit set has one colour).

- edge:   the day's track round the screen's edge; date, time, steps, heart rate and battery inside.
- cards:  date and battery, the time, a steps card with its bar, heart rate and sleep score cards.
- ladder: the time, the date, the steps, and a bar of the five colours, each lit once reached.
- stack:  hours over minutes, a side bar filling upward, date, battery, steps and heart rate.

Each becomes an EasyFace project (face.fprj and images/), the pictures drawn here with Pillow at
four times the size and brought down, each at most 256 colours. EasyFace's command-line
compiler (Compiler.exe, a .NET program; it runs under Wine) turns a project into a face file;
the compiler gives every face the same id, so this gives each its own (FACE_IDS) in place.

The colour steps are at the goal's multiples, so a face is made for one goal: make them again
when the goal changes.

    tools/watchface/make_faces.py --goal 10000 --out build/faces                  # projects + sheet.png
    tools/watchface/make_faces.py --goal 10000 --out build/faces \\
        --compiler ~/EasyFace/Compiler.exe [--wine wine]                          # + face files

Needs Pillow. sheet.png shows each face, put together from its own pictures, at several step counts.
"""
import argparse
import math
import os
import shutil
import struct
import subprocess
import sys
from xml.sax.saxutils import quoteattr

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FONTS = os.path.join(ROOT, "app", "src", "main", "res", "font")

W, H = 320, 385
CORNER = 80  # the screen's corner radius, as EasyFace's device table has it
SS = 4  # drawn this many times larger, then brought down

DEVICE_TYPE = "3651"  # Redmi Watch 5 Active
FACE_IDS = {"edge": "167219101", "cards": "167219102", "ladder": "167219103", "stack": "167219104",
            "horizon": "167219105", "dial": "167219106", "gauge": "167219107", "spoken": "167219108",
            "ink": "167219109", "prism": "167219110", "stars": "167219111", "lantern": "167219112",
            "marquee": "167219113", "probe": "167219199"}
TITLES = {k: "xrnfit " + k.capitalize() for k in FACE_IDS}
# Made, but not in the app (docs/watch-faces.md): Horizon, Dial, Lantern and Cards each restarted the
# watch when it showed, on 17 Dec; Prism hasn't been seen on it yet.
HELD_BACK = ("horizon", "dial", "lantern", "cards", "prism")

# The app's dark palette (ui/Theme.kt).
C = {
    "under": (0x5B, 0x9B, 0xFF), "bronze": (0xD9, 0x89, 0x5A), "silver": (0xD5, 0xDC, 0xE6),
    "gold": (0xF7, 0xC8, 0x43), "diamond": (0x7F, 0xE9, 0xFF),
    "garnet": (0xD8, 0x1B, 0x4A), "garnet2": (0xE0, 0x4E, 0x9A),
    "accent": (0x97, 0x75, 0xFA), "heart": (0xFF, 0x54, 0x68), "sleep": (0xA4, 0x8C, 0xFF),
    "text": (0xF5, 0xF5, 0xF7), "muted": (0xA1, 0xA1, 0xAA), "faint": (0x5E, 0x5E, 0x68),
    "card": (0x1C, 0x1C, 0x1F), "minutes": (0x8E, 0x8E, 0x96), "white": (0xFF, 0xFF, 0xFF),
}
TIERS = ["bronze", "silver", "gold", "diamond", "master"]
TIMES = [1.0, 1.5, 2.0, 2.5, 3.0]

# Data sources (EasyFace's device table for type 3651).
SRC_HOUR, SRC_MINUTE, SRC_DAY, SRC_WEEKDAY, SRC_MONTH = "811", "1011", "1812", "2012", "1012"
SRC_BATTERY, SRC_HEART, SRC_SLEEP = "841", "822", "828"
SRC_SECOND = "1811"
SRC_HOUR_HI, SRC_HOUR_LO, SRC_MINUTE_HI, SRC_MINUTE_LO = "1000911", "911", "1211", "1111"
SRC_WATCH_STEPS, SRC_WEATHER_TEMP, SRC_WEATHER_ICON, SRC_TEMP_INVALID = "821", "2031", "3031", "1"
# The weather's air quality figure: the table calls it "Weather something"; newer Xiaomi watches'
# tables name the same source CurrentAQI.
SRC_WEATHER_AQI = "5031"
# Today's high and low, which newer watches' tables have and 3651's doesn't list: the Probe tries them.
SRC_TODAY_HIGH, SRC_TODAY_LOW = "1832", "2032"
# Where a face reads the day's steps. xrnfit sends its own count (the higher of the watch and the
# phone for each quarter hour) with the weather, as its air quality's figure, since a face reads no
# number the phone sets but the weather's; the watch's own pedometer counts fewer. --steps watch
# reads that instead.
STEPS_FROM = {"xrnfit": SRC_WEATHER_AQI, "watch": SRC_WATCH_STEPS}
SRC_STEPS = STEPS_FROM["xrnfit"]

WEEKDAYS = ["SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"]
MONTHS = ["JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC"]


def font(weight, size):
    return ImageFont.truetype(os.path.join(FONTS, f"misans_{weight}.ttf"), round(size * SS))


def mix(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def dim(c, alpha):
    """[c] at [alpha] over black, opaque, so the picture keeps few colours."""
    return mix((0, 0, 0), c, alpha)


class Pic:
    """A picture drawn at SS times its size; done() brings it down and keeps at most 256 colours."""

    def __init__(self, w, h, bg=(0, 0, 0, 0)):
        self.w, self.h = w, h
        self.im = Image.new("RGBA", (w * SS, h * SS), bg)
        self.d = ImageDraw.Draw(self.im)

    def s(self, *v):
        return [x * SS for x in v]

    def rrect(self, l, t, r, b, rad, fill):
        self.d.rounded_rectangle(self.s(l, t, r, b), radius=rad * SS, fill=fill)

    def circle(self, cx, cy, r, fill=None, outline=None, width=1):
        self.d.ellipse(self.s(cx - r, cy - r, cx + r, cy + r), fill=fill, outline=outline, width=round(width * SS))

    def text(self, s, x, y, f, fill, anchor="ls"):
        self.d.text((x * SS, y * SS), s, font=f, fill=fill, anchor=anchor, features=["tnum"])

    def stroke(self, pts, width, fill):
        """A round-capped stroke along [pts] (closely spaced), stamped as discs so its edges stay smooth."""
        r = width / 2
        for x, y in pts:
            self.circle(x, y, r, fill=fill)

    def done(self):
        im = self.im.resize((self.w, self.h), Image.LANCZOS)
        return im.quantize(colors=256, method=Image.Quantize.FASTOCTREE).convert("RGBA")


def text_width(s, f):
    return f.getlength(s, features=["tnum"]) / SS


# ---- shapes -------------------------------------------------------------------------------------

def heart(p, x, y, s, fill):
    """A heart in the box [x, y, x+s, y+s]."""
    pts = []
    for i in range(64):
        t = 2 * math.pi * i / 64
        hx = 16 * math.sin(t) ** 3
        hy = 13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)
        pts.append(((x + s / 2 + hx * s / 34) * SS, (y + s * 0.45 - hy * s / 34) * SS))
    p.d.polygon(pts, fill=fill)


def moon(p, x, y, s, fill):
    """A crescent in the box [x, y, x+s, y+s]."""
    mask = Image.new("L", p.im.size, 0)
    md = ImageDraw.Draw(mask)
    r = s * 0.46
    cx, cy = x + s / 2, y + s / 2
    md.ellipse([(cx - r) * SS, (cy - r) * SS, (cx + r) * SS, (cy + r) * SS], fill=255)
    ox, oy = cx + r * 0.55, cy - r * 0.45
    md.ellipse([(ox - r) * SS, (oy - r) * SS, (ox + r) * SS, (oy + r) * SS], fill=0)
    p.im.paste(Image.new("RGBA", p.im.size, fill + (255,)), (0, 0), mask)


def medal(p, cx, cy, r, tier):
    """The app's medal: a coin lit from the top left; under the goal an empty ring; garnet at 3×."""
    if tier == "under":
        p.circle(cx, cy, r - 1.2, outline=C["faint"], width=2)
        return
    if tier == "master":
        base, light, edge = C["garnet"], C["garnet2"], mix(C["garnet"], (0, 0, 0), 0.25)
    else:
        base = C[tier]
        light, edge = mix(base, C["white"], 0.55), mix(base, (0, 0, 0), 0.28)
    lx, ly = cx - r * 0.45, cy - r * 0.5
    steps = 28
    for i in range(steps):
        t = i / (steps - 1)  # 0 outside, 1 at the light
        rr = r * (1 - t * 0.85)
        col = mix(edge, base, min(1, t * 2)) if t < 0.5 else mix(base, light, (t - 0.5) * 2)
        p.circle(cx + (lx - cx) * t * 0.6, cy + (ly - cy) * t * 0.6, rr, fill=col)
    p.circle(cx, cy, r - 0.6, outline=mix(base, (0, 0, 0), 0.22), width=1.4)


def outline_points(l, t, r, b, rad, n=720):
    """The outline of a rounded rectangle from top centre, clockwise, as n+1 evenly spaced points."""
    segs = []
    cx = (l + r) / 2
    segs.append(("line", (cx, t), (r - rad, t)))
    segs.append(("arc", (r - rad, t + rad), -90))
    segs.append(("line", (r, t + rad), (r, b - rad)))
    segs.append(("arc", (r - rad, b - rad), 0))
    segs.append(("line", (r - rad, b), (l + rad, b)))
    segs.append(("arc", (l + rad, b - rad), 90))
    segs.append(("line", (l, b - rad), (l, t + rad)))
    segs.append(("arc", (l + rad, t + rad), 180))
    segs.append(("line", (l + rad, t), (cx, t)))
    fine = []
    for s in segs:
        if s[0] == "line":
            (x0, y0), (x1, y1) = s[1], s[2]
            for i in range(40):
                fine.append((x0 + (x1 - x0) * i / 40, y0 + (y1 - y0) * i / 40))
        else:
            (ax, ay), start = s[1], s[2]
            for i in range(40):
                a = math.radians(start + 90 * i / 40)
                fine.append((ax + rad * math.cos(a), ay + rad * math.sin(a)))
    fine.append((cx, t))
    # Even spacing along the length.
    lens = [0.0]
    for (x0, y0), (x1, y1) in zip(fine, fine[1:]):
        lens.append(lens[-1] + math.hypot(x1 - x0, y1 - y0))
    total = lens[-1]
    out, j = [], 0
    for i in range(n + 1):
        want = total * i / n
        while j < len(lens) - 2 and lens[j + 1] < want:
            j += 1
        seg = lens[j + 1] - lens[j] or 1
        k = (want - lens[j]) / seg
        (x0, y0), (x1, y1) = fine[j], fine[j + 1]
        out.append((x0 + (x1 - x0) * k, y0 + (y1 - y0) * k))
    return out


# ---- where a day stands -------------------------------------------------------------------------

class Lap:
    """[times] the goal: its colour, the next one, and the share toward it (the app's rule)."""

    def __init__(self, times):
        self.times = times
        self.tier = "under"
        for t, x in zip(TIERS, TIMES):
            if times >= x:
                self.tier = t
        if self.tier == "master":
            self.next, self.share = None, 1.0
        elif self.tier == "under":
            self.next, self.share = "bronze", max(0.0, times)
        else:
            i = TIERS.index(self.tier)
            self.next = TIERS[i + 1]
            self.share = (times - TIMES[i]) / (TIMES[i + 1] - TIMES[i])

    def base(self):
        return dim(C["under"], 0.22) if self.tier == "under" else colour(self.tier)

    def fill(self):
        return C["under"] if self.tier == "under" else colour(self.next)


def colour(tier):
    return C["garnet"] if tier == "master" else C[tier]


def frames(goal):
    """The step counts each progress picture starts at: 5% steps under the goal, 20% between colours, then 3×."""
    out = [(round(goal * k / 20), k / 20) for k in range(20)]
    for i in range(4):
        lo, hi = TIMES[i], TIMES[i + 1]
        out += [(round(goal * (lo + (hi - lo) * j / 5)), lo + (hi - lo) * j / 5) for j in range(5)]
    out.append((goal * 3, 3.0))
    return out


def tier_keys(goal):
    return [(0, "under")] + [(round(goal * x), t) for t, x in zip(TIERS, TIMES)]


def tier_at(keys, v):
    return [t for k, t in keys if v >= k][-1]


# ---- a face as EasyFace widgets -----------------------------------------------------------------

class Digits:
    """One set of digit pictures, all one width (the widest digit), cut to the digits' height."""

    def __init__(self, face, name, weight, size, fill, eleventh="-"):
        self.f = font(weight, size)
        self.cell = math.ceil(max(text_width(str(d), self.f) for d in range(10)))
        box = self.f.getbbox("0123456789", anchor="ls")
        self.cap = math.ceil(-box[1] / SS)
        self.pad = 1
        self.h = self.cap + 2 * self.pad
        self.names = []
        for i, ch in enumerate([str(d) for d in range(10)] + [eleventh]):
            p = Pic(self.cell, self.h)
            p.text(ch, self.cell / 2, self.pad + self.cap, self.f, fill, anchor="ms")
            self.names.append(face.add(f"{name}_{i:02d}.png", p.done()))

    def width(self, n, spacing):
        return n * self.cell + (n - 1) * spacing


class Face:
    def __init__(self, key, goal):
        self.key, self.goal = key, goal
        self.images = {}
        # (xml attributes, how to draw it for the sheet), in drawing order: the background, the
        # pictures that go under everything (the progress), then the rest.
        self.bg = []
        self.under = []
        self.over = []

    @property
    def widgets(self):
        return self.bg + self.under + self.over

    def add(self, name, im):
        self.images[name] = im
        return name

    def background(self, im):
        self.add("bg.png", im)
        self.bg = [({"Shape": "30", "Name": "bg", "X": 0, "Y": 0, "Width": W, "Height": H, "Bitmap": "bg.png"},
                    lambda v, im_: im_.alpha_composite(self.images["bg.png"]))]

    def number(self, name, d, src, n, x, baseline, align="left", spacing=0, blanking=True):
        """Digits from [src]; [x] is the left edge, the centre or the right edge as [align] says."""
        w = d.width(n, spacing)
        left = {"left": x, "center": x - w / 2, "right": x - w}[align]
        top = baseline - d.cap - d.pad
        attrs = {"Shape": "32", "Name": name, "X": round(left), "Y": round(top), "Width": w, "Height": d.h,
                 "Digits": n, "Alignment": {"left": 0, "center": 1, "right": 2}[align], "Spacing": spacing,
                 "Blanking": 1 if blanking else 0, "Value_Src": src, "BitmapList": "|".join(d.names)}

        def draw(v, im):
            s = str(v[src]) if blanking else str(v[src]).zfill(n)
            s = s[-n:]
            sw = d.width(len(s), spacing)
            x0 = {"left": round(left), "center": round(left) + (w - sw) / 2, "right": round(left) + w - sw}[align]
            for i, ch in enumerate(s):
                im.alpha_composite(self.images[d.names[int(ch)]], (round(x0 + i * (d.cell + spacing)), round(top)))

        self.over.append((attrs, draw))

    def pictures(self, name, src, entries, x, y, under=False):
        """An image list on [src]: entries (value, picture) shows the picture of the largest value reached.
        A picture given more than once (the same object) is kept once."""
        entries = sorted(entries, key=lambda e: e[0])
        assert len(entries) <= 255
        first = entries[0][1]
        names = []
        seen = {}
        for i, (k, im) in enumerate(entries):
            assert im.size == first.size, name
            if id(im) not in seen:
                seen[id(im)] = self.add(f"{name}_{len(seen):03d}.png", im)
            names.append((k, seen[id(im)]))
        attrs = {"Shape": "31", "Name": name, "X": x, "Y": y, "Width": first.size[0], "Height": first.size[1],
                 "Index_Src": src, "DefaultIndex": 0, "BitmapList": "|".join(f"({k}):{n}" for k, n in names)}

        def draw(v, im):
            pick = [n for k, n in names if v[src] >= k][-1]
            im.alpha_composite(self.images[pick], (x, y))

        (self.under if under else self.over).append((attrs, draw))

    def image(self, name, im, x, y, under=False):
        """A picture that never changes, above the background (or [under] the rest)."""
        self.add(f"{name}.png", im)
        attrs = {"Shape": "30", "Name": name, "X": round(x), "Y": round(y), "Width": im.size[0], "Height": im.size[1],
                 "Bitmap": f"{name}.png"}
        (self.under if under else self.over).append((attrs, lambda v, im_: im_.alpha_composite(self.images[f"{name}.png"], (round(x), round(y)))))

    def hands(self, hour, minute, second, cx, cy):
        """Analog hands: whole-screen pictures of each hand pointing at 12, turned about ([cx], [cy])."""
        attrs = {"Shape": "27", "Name": "hands", "X": 0, "Y": 0, "Width": W, "Height": H,
                 "HourHand_ImageName": self.add("hand_hour.png", hour), "HourImage_rotate_xc": cx, "HourImage_rotate_yc": cy,
                 "MinuteHand_Image": self.add("hand_minute.png", minute), "MinuteImage_rotate_xc": cx, "MinuteImage_rotate_yc": cy,
                 "HourHandCorrection_En": 1, "MinuteHandCorrection_En": 0}
        if second is not None:
            attrs.update({"SecondHand_Image": self.add("hand_second.png", second), "SecondImage_rotate_xc": cx, "SecondImage_rotate_yc": cy})

        def draw(v, im):
            turns = [(hour, (v[SRC_HOUR] % 12 + v[SRC_MINUTE] / 60) * 30), (minute, v[SRC_MINUTE] * 6)]
            if second is not None:
                turns.append((second, v[SRC_SECOND] * 6))
            for pic, deg in turns:
                im.alpha_composite(pic.rotate(-deg, resample=Image.BICUBIC, center=(cx, cy)))

        self.over.append((attrs, draw))

    def render(self, v):
        im = Image.new("RGBA", (W, H), (0, 0, 0, 255))
        for _, draw in self.widgets:
            draw(v, im)
        return im

    def fprj(self):
        lines = ['<?xml version="1.0" encoding="utf-8" ?>', f'<FaceProject DeviceType="{DEVICE_TYPE}">',
                 f'    <Screen Title={quoteattr(TITLES[self.key])} Bitmap="preview.png">']
        for attrs, _ in self.widgets:
            a = dict(attrs)
            a.setdefault("Alpha", 255)
            a.setdefault("Visible_Src", 0)
            lines.append("        <Widget " + " ".join(f"{k}={quoteattr(str(val))}" for k, val in a.items()) + " />")
        lines += ["    </Screen>", "</FaceProject>", ""]
        return "\r\n".join(lines)


# ---- pieces every face uses ---------------------------------------------------------------------

def screen_shape(p):
    """Black inside the screen's corners."""
    p.rrect(0, 0, W, H, CORNER, (0, 0, 0, 255))


def time_hm(face, hours, minutes, cx_or_left, baseline, align="center", colon=True, bg=None):
    """HH:MM from two digit sets, with a colon drawn on [bg]."""
    hw = hours.width(2, 0)
    colon_w = text_width(":", hours.f) if colon else 0
    total = hw * 2 + colon_w
    left = cx_or_left - total / 2 if align == "center" else cx_or_left
    face.number("hour", hours, SRC_HOUR, 2, left, baseline, blanking=False)
    face.number("minute", minutes, SRC_MINUTE, 2, left + hw + colon_w, baseline, blanking=False)
    if colon and bg is not None:
        bg.text(":", left + hw + colon_w / 2, baseline - hours.cap * 0.04, hours.f, C["white"], anchor="ms")


def word_list(face, name, src, words, keys, size, fill, align="right", weight="semibold"):
    """Pictures of words, one width, for an image list on [src]."""
    f = font(weight, size)
    w = math.ceil(max(text_width(s, f) for s in words)) + 1
    cap = math.ceil(-f.getbbox("MONDEC", anchor="ls")[1] / SS)
    h = cap + 2
    out = []
    for k, s in zip(keys, words):
        p = Pic(w, h)
        x = {"right": w, "left": 0, "center": w / 2}[align]
        p.text(s, x, 1 + cap, f, fill, anchor={"right": "rs", "left": "ls", "center": "ms"}[align])
        out.append((k, p.done()))
    return out, w, cap


def date_parts(face, bg, x, baseline, size=26, align="left", month=False):
    """The weekday in the accent, then the day (and the month): left from [x], or centred on it."""
    week, ww, cap = word_list(face, "week", SRC_WEEKDAY, WEEKDAYS, range(7), size, C["accent"])
    day = Digits(face, "day", "medium", size, C["text"])
    gap = round(size * 0.28)
    months = None
    if month:
        months, mw, _ = word_list(face, "month", SRC_MONTH, MONTHS, range(1, 13), size, C["text"], align="left", weight="medium")
    total = ww + gap + day.width(2, 0) + ((gap + mw) if month else 0)
    left = x - total / 2 if align == "center" else x
    face.pictures("week", SRC_WEEKDAY, week, round(left), round(baseline - cap - 1))
    if month:
        face.number("day", day, SRC_DAY, 2, left + ww + gap + day.width(2, 0), baseline, align="right")
        face.pictures("month", SRC_MONTH, months, round(left + ww + gap * 2 + day.width(2, 0)), round(baseline - cap - 1))
    else:
        face.number("day", day, SRC_DAY, 2, left + ww + gap, baseline)


def digit_keys(n_max=5):
    return [(0, 1)] + [(10 ** (n - 1), n) for n in range(2, n_max + 1)]


def icon_then_number(face, name, src, d, icon, icon_w, gap, x, baseline, n, right=False, keys=None):
    """An icon just before a number of 1..n digits: left-aligned from [x], or ending at [x] ([right]).
    Right-aligned, the icon moves with the number's length: an image list on the same source."""
    if not right:
        face.number(name, d, src, n, x + icon_w + gap, baseline)
        p = Pic(icon_w, icon_w)
        icon(p, 0, 0, icon_w)
        face.add(f"{name}_icon.png", p.done())
        return [(x, baseline - d.cap / 2 - icon_w / 2, f"{name}_icon.png")]
    face.number(name, d, src, n, x, baseline, align="right")
    widest = d.width(n, 0)
    span = widest + gap + icon_w
    entries = []
    for k, digits in (keys or digit_keys(n)):
        if digits > n:
            continue
        p = Pic(math.ceil(span - d.width(1, 0)), icon_w)
        off = span - d.width(digits, 0) - gap - icon_w
        icon(p, off, 0, icon_w)
        entries.append((k, p.done()))
    face.pictures(f"{name}_icon", src, entries, round(x - span), round(baseline - d.cap / 2 - icon_w / 2))
    return []


def battery_icon(level):
    def draw(p, x, y, s):
        bw, bh = s, s * 0.54
        top = y + (s - bh) / 2
        p.d.rounded_rectangle(p.s(x, top, x + bw - 3, top + bh), radius=3.5 * SS, outline=C["muted"], width=round(2.2 * SS))
        p.rrect(x + bw - 2, top + bh * 0.3, x + bw + 0.6, top + bh * 0.7, 1.2, C["muted"])
        p.rrect(x + 3.5, top + 3.5, x + 3.5 + (bw - 10) * level / 100, top + bh - 3.5, 1.5, C["text"])
    return draw


def battery(face, d, x, baseline, right=False, size=26):
    """The battery on its side, filled by level in fifths, then the figure."""
    icon_w, gap = round(size * 1.15), round(size * 0.28)
    levels = [0, 20, 40, 60, 80, 100]
    if right:
        face.number("battery", d, SRC_BATTERY, 3, x, baseline, align="right")
        widest = d.width(3, 0)
        span = widest + gap + icon_w
        entries = []
        # A picture wherever the fill or the figure's length changes.
        for key in sorted(set(levels) | {k for k, _ in digit_keys(3)}):
            p = Pic(math.ceil(span - d.width(1, 0)), icon_w)
            battery_icon(max(lv for lv in levels if lv <= key))(p, span - d.width(len(str(key)), 0) - gap - icon_w, 0, icon_w)
            entries.append((key, p.done()))
        face.pictures("battery_icon", SRC_BATTERY, entries, round(x - span), round(baseline - d.cap / 2 - icon_w / 2))
    else:
        face.number("battery", d, SRC_BATTERY, 3, x + icon_w + gap, baseline)
        entries = []
        for lv in levels:
            p = Pic(icon_w, icon_w)
            battery_icon(lv)(p, 0, 0, icon_w)
            entries.append((lv, p.done()))
        face.pictures("battery_icon", SRC_BATTERY, entries, round(x), round(baseline - d.cap / 2 - icon_w / 2))


def medal_list(face, size, x, y):
    entries = []
    for k, t in tier_keys(face.goal):
        p = Pic(size, size)
        medal(p, size / 2, size / 2, size / 2, t)
        entries.append((k, p.done()))
    face.pictures("medal", SRC_STEPS, entries, round(x), round(y))


def centred_steps(face, d, msize, gap, baseline, cx=160):
    """The medal and the steps centred together on [cx] whatever the number's length: the number
    centred on a fixed point, the medal an image list on the steps (its colour and where it sits)."""
    num_cx = cx + (msize + gap) / 2
    face.number("steps", d, SRC_STEPS, 5, num_cx, baseline, align="center")
    keys = sorted(set(k for k, _ in tier_keys(face.goal)) | set(k for k, _ in digit_keys(5)))
    widest = msize + gap + d.width(5, 0)
    left_most = cx - widest / 2
    entries = []
    tkeys = tier_keys(face.goal)
    for k in keys:
        digits = len(str(max(k, 0)))
        group = msize + gap + d.width(digits, 0)
        off = (cx - group / 2) - left_most
        p = Pic(math.ceil(widest - d.width(1, 0) - gap), msize)
        medal(p, off + msize / 2, msize / 2, msize / 2, tier_at(tkeys, k))
        entries.append((k, p.done()))
    face.pictures("medal", SRC_STEPS, entries, round(left_most), round(baseline - d.cap / 2 - msize / 2))


def progress(face, name, w, h, x, y, draw):
    """An image list on the steps: one picture a frame (frames()), [draw] given the Lap."""
    entries = []
    for k, times in frames(face.goal):
        p = Pic(w, h)
        draw(p, Lap(times))
        entries.append((k, p.done()))
    face.pictures(name, SRC_STEPS, entries, x, y, under=True)


def pill(p, lap, l, t, r, b, vertical=False):
    rad = (r - l) / 2 if vertical else (b - t) / 2
    if lap.tier == "master":
        garnet_fill(p, l, t, r, b, rad, vertical)
        return
    p.rrect(l, t, r, b, rad, lap.base())
    if lap.share > 0:
        if vertical:
            hh = max((b - t) * lap.share, r - l)
            p.rrect(l, b - hh, r, b, rad, lap.fill())
        else:
            p.rrect(l, t, max(l + (r - l) * lap.share, l + (b - t)), b, rad, lap.fill())


def garnet_fill(p, l, t, r, b, rad, vertical=False):
    """Garnet in four bands from ruby to magenta, few colours, no glow."""
    mask = Image.new("L", p.im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(p.s(l, t, r, b), radius=rad * SS, fill=255)
    bands = Image.new("RGBA", p.im.size, (0, 0, 0, 0))
    bd = ImageDraw.Draw(bands)
    n = 4
    for i in range(n):
        col = mix(C["garnet"], C["garnet2"], i / (n - 1))
        if vertical:
            y0 = b - (b - t) * (i + 1) / n
            bd.rectangle(p.s(l, y0, r, b - (b - t) * i / n), fill=col)
        else:
            x0 = l + (r - l) * i / n
            bd.rectangle(p.s(x0, t, l + (r - l) * (i + 1) / n, b), fill=col)
    p.im.paste(bands, (0, 0), mask)


# ---- the four faces -----------------------------------------------------------------------------

def edge(goal):
    f = Face("edge", goal)
    bg = Pic(W, H)
    screen_shape(bg)
    time = Digits(f, "time", "bold", 90, C["white"], eleventh="0")
    time_hm(f, time, time, 160, 194, bg=bg)
    date_parts(f, bg, 160, 104, align="center")
    steps = Digits(f, "steps", "semibold", 42, C["white"])
    centred_steps(f, steps, 30, 10, 250)
    small = Digits(f, "small", "semibold", 26, C["text"])
    hearts = icon_then_number(f, "heart", SRC_HEART, small, lambda p, x, y, s: heart(p, x, y, s, C["heart"]), 25, 6, 150, 312, 3, right=True)
    battery(f, small, 172, 312)
    f.background(bg.done())
    stroke, inset = 14, 6
    c = inset + stroke / 2
    pts = outline_points(c, c, W - c, H - c, CORNER - c, n=1400)

    def ring(p, col):
        mask = Image.new("L", p.im.size, 0)
        md = ImageDraw.Draw(mask)
        md.rounded_rectangle(p.s(inset, inset, W - inset, H - inset), radius=(CORNER - inset) * SS, fill=255)
        o = inset + stroke
        md.rounded_rectangle(p.s(o, o, W - o, H - o), radius=(CORNER - o) * SS, fill=0)
        p.im.paste(Image.new("RGBA", p.im.size, col + (255,)), (0, 0), mask)

    def track(p, lap):
        if lap.tier == "master":
            ring(p, C["garnet"])
            n = len(pts) - 1
            for i in range(1, 4):  # three more bands toward magenta, clockwise from the top
                p.stroke(pts[i * n // 4:(i + 1) * n // 4 + 1], stroke, mix(C["garnet"], C["garnet2"], i / 3) + (255,))
            return
        ring(p, lap.base())
        if lap.share > 0:
            p.stroke(pts[:max(2, round((len(pts) - 1) * lap.share) + 1)], stroke, lap.fill() + (255,))
    progress(f, "track", W, H, 0, 0, track)
    return f, hearts


def cards(goal):
    f = Face("cards", goal)
    bg = Pic(W, H)
    screen_shape(bg)
    card = C["card"] + (255,)
    bg.rrect(12, 172, 308, 272, 26, card)
    bg.rrect(12, 280, 156, 410, 24, card)
    bg.rrect(164, 280, 308, 410, 24, card)
    heart(bg, 30, 296, 24, C["heart"])
    moon(bg, 182, 296, 24, C["sleep"])
    date_parts(f, bg, 30, 50)
    small = Digits(f, "small", "semibold", 26, C["text"])
    battery(f, small, 292, 50, right=True)
    time = Digits(f, "time", "bold", 94, C["white"], eleventh="0")
    time_hm(f, time, time, 160, 150, bg=bg)
    medal_list(f, 32, 28, 187)
    steps = Digits(f, "steps", "semibold", 44, C["white"])
    f.number("steps", steps, SRC_STEPS, 5, 70, 216)
    big = Digits(f, "big", "semibold", 46, C["white"])
    f.number("heart", big, SRC_HEART, 3, 30, 358)
    f.number("sleep", big, SRC_SLEEP, 3, 182, 358)
    f.background(bg.done())
    progress(f, "bar", 264, 16, 28, 238, lambda p, lap: pill(p, lap, 0, 0, 264, 16))
    return f, []


def ladder(goal):
    f = Face("ladder", goal)
    bg = Pic(W, H)
    screen_shape(bg)
    time = Digits(f, "time", "bold", 96, C["white"], eleventh="0")
    time_hm(f, time, time, 160, 128, bg=bg)
    date_parts(f, bg, 160, 176, align="center", month=True)
    steps = Digits(f, "steps", "semibold", 60, C["white"])
    centred_steps(f, steps, 38, 12, 254)
    small = Digits(f, "small", "semibold", 26, C["text"])
    hearts = icon_then_number(f, "heart", SRC_HEART, small, lambda p, x, y, s: heart(p, x, y, s, C["heart"]), 25, 6, 28, 340, 3)
    battery(f, small, 292, 340, right=True)
    f.background(bg.done())
    x0, x1, gap, first, h = 0, 268, 5, 104, 18
    seg = (x1 - x0 - first - gap * 4) / 4
    edges = [0.0] + TIMES

    def bar(p, lap):
        x = x0
        notch = None
        for i, t in enumerate(TIERS):
            w = first if i == 0 else seg
            top = 6
            if lap.tier == "master":
                p.rrect(x, top, x + w, top + h, h / 2, mix(C["garnet"], C["garnet2"], i / 4) + (255,))
            else:
                col = colour(t)
                p.rrect(x, top, x + w, top + h, h / 2, dim(col, 0.25) + (255,))
                share = min(1.0, max(0.0, (lap.times - edges[i]) / (edges[i + 1] - edges[i])))
                if share > 0:
                    fill = C["under"] if i == 0 and lap.times < 1 else col
                    p.rrect(x, top, max(x + w * share, x + h), top + h, h / 2, fill + (255,))
                    if share < 1:
                        notch = max(x + w * share, x + h)
            x += w + gap
        if notch is not None:
            p.rrect(min(notch - 2, x1 - 4), 0, min(notch + 2, x1), h + 12, 2, C["white"] + (255,))
    progress(f, "ladder", 268, 30, 26, 270, bar)
    return f, hearts


def stack(goal):
    f = Face("stack", goal)
    bg = Pic(W, H)
    screen_shape(bg)
    hours = Digits(f, "hours", "bold", 134, C["white"], eleventh="0")
    minutes = Digits(f, "minutes", "bold", 134, C["minutes"], eleventh="0")
    f.number("hour", hours, SRC_HOUR, 2, 22, 130, blanking=False)
    f.number("minute", minutes, SRC_MINUTE, 2, 22, 252, blanking=False)
    date_parts(f, bg, 28, 300)
    small = Digits(f, "small", "semibold", 26, C["text"])
    battery(f, small, 292, 300, right=True)
    medal_list(f, 28, 28, 350 - 13 - 14)
    steps = Digits(f, "steps", "semibold", 36, C["white"])
    f.number("steps", steps, SRC_STEPS, 5, 65, 350)
    mid = Digits(f, "mid", "semibold", 28, C["text"])
    icon_then_number(f, "heart", SRC_HEART, mid, lambda p, x, y, s: heart(p, x, y, s, C["heart"]), 26, 6, 292, 350, 3, right=True)
    f.background(bg.done())
    progress(f, "side", 30, 216, 262, 34, lambda p, lap: pill(p, lap, 0, 0, 30, 216, vertical=True))
    return f, []


FACES = {"edge": edge, "cards": cards, "ladder": ladder, "stack": stack}


def all_faces():
    """These four and the later ones (more_faces.py, which draws with this module's pieces)."""
    sys.modules.setdefault("make_faces", sys.modules[__name__])
    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import more_faces
    return {**FACES, **more_faces.FACES}


# ---- writing, the sheet, compiling --------------------------------------------------------------

def sample(goal, steps, h=9, m=41, s=12, battery=87, heart=72):
    return {SRC_HOUR: h, SRC_MINUTE: m, SRC_SECOND: s, SRC_HOUR_HI: h // 10, SRC_HOUR_LO: h % 10,
            SRC_MINUTE_HI: m // 10, SRC_MINUTE_LO: m % 10, SRC_DAY: 15, SRC_WEEKDAY: 1, SRC_MONTH: 12,
            SRC_BATTERY: battery, SRC_HEART: heart, SRC_WATCH_STEPS: round(steps * 0.8), SRC_WEATHER_AQI: steps,
            SRC_WEATHER_TEMP: 24, SRC_TODAY_HIGH: 29, SRC_TODAY_LOW: 17, SRC_SLEEP: 86, SRC_TEMP_INVALID: 0,
            SRC_WEATHER_ICON: 1}


# The sheet's four moments: the time, the steps as times the goal, the battery and the heart rate.
MOMENTS = [(7, 12, 0.62, 92, 64), (12, 47, 1.64, 68, 92), (18, 36, 2.38, 41, 128), (22, 58, 3.14, 14, 58)]


def write_project(face, extras, out):
    d = os.path.join(out, face.key)
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(os.path.join(d, "images"))
    os.makedirs(os.path.join(d, "output"))
    # Icons drawn beside a left-aligned number go on the background picture.
    if extras:
        bg = face.images["bg.png"]
        for x, y, name in extras:
            bg.alpha_composite(face.images[name], (round(x), round(y)))
    for name, im in face.images.items():
        im.save(os.path.join(d, "images", name))
    preview = face.render(sample(face.goal, round(face.goal * 1.64))).resize((180, 216), Image.LANCZOS)
    preview.quantize(colors=256, method=Image.Quantize.FASTOCTREE).convert("RGBA").save(os.path.join(d, "images", "preview.png"))
    with open(os.path.join(d, "face.fprj"), "w", encoding="utf-8", newline="") as fh:
        fh.write(face.fprj())
    return d


def sheet(faces, goal, path):
    pad = 16
    im = Image.new("RGBA", (pad + len(MOMENTS) * (W + pad), pad + len(faces) * (H + pad)), (0x2A, 0x2D, 0x33, 255))
    mask = Image.new("L", (W, H), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, W - 1, H - 1), radius=CORNER, fill=255)
    for r, face in enumerate(faces):
        for c, (h, m, x, battery, heart) in enumerate(MOMENTS):
            v = sample(goal, round(goal * x), h, m, 8 + 11 * c, battery, heart)
            im.paste(face.render(v), (pad + c * (W + pad), pad + r * (H + pad)), mask)
    im.save(path)


def compile_face(project, compiler, wine, key):
    """Runs EasyFace's compiler on [project] (Windows paths, from the compiler's folder) and gives the
    face its own id. Returns the face file's path."""
    def win(p):
        return "Z:" + os.path.abspath(p).replace("/", "\\")
    cmd = wine + [os.path.abspath(compiler), "-b", win(os.path.join(project, "face.fprj")), win(os.path.join(project, "output")), "face.face", FACE_IDS[key]]
    here = os.path.dirname(os.path.abspath(compiler))
    # WINE_CWD: for a wrapper that runs wine in a sandbox and sets its own working folder.
    run = subprocess.run(cmd, cwd=here, env={**os.environ, "WINE_CWD": here}, capture_output=True, text=True)
    out = os.path.join(project, "output", "face.face")
    if "No Errors" not in run.stdout or not os.path.exists(out):
        sys.exit(f"{key}: the compiler failed\n{run.stdout[-2000:]}{run.stderr[-2000:]}")
    b = bytearray(open(out, "rb").read())
    give_id(b, FACE_IDS[key])
    check(bytes(b), key)
    dst = os.path.join(os.path.dirname(project), f"xrnfit-{key}.face")
    open(dst, "wb").write(b)
    return dst


def give_id(b, face_id):
    """The id is a digit string at 0x28, ended by a zero byte; it appears nowhere else in the file."""
    old = bytes(b[0x28:0x48]).split(b"\0")[0]
    if not old.isdigit() or len(face_id) != len(old) or bytes(b).count(old) != 1:
        sys.exit(f"unexpected id field {old!r}")
    b[0x28:0x28 + len(face_id)] = face_id.encode()


def check(b, key):
    """What xrnfit's FaceFile checks before it sends a face: built for this watch."""
    if b[:2] != b"\x5a\xa5":
        sys.exit(f"{key}: not a face file")
    at = struct.unpack_from("<I", b, 0x20)[0]
    kind, comp, _, w, h = struct.unpack_from("<BBHHH", b, at)
    face_id = b[0x28:0x48].split(b"\0")[0].decode()
    name = b[0x68:0xA8].split(b"\0")[0].decode()
    if (kind, comp, w, h) != (0x28, 0x0C, 180, 216):
        sys.exit(f"{key}: preview {kind:#x}/{comp:#x} {w}x{h}, not this watch's")
    print(f"{key}: id {face_id}, {name!r}, {len(b):,} bytes")


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--goal", type=int, required=True, help="the steps goal the colours are counted from")
    ap.add_argument("--out", required=True)
    faces = all_faces()
    ap.add_argument("--only", default=",".join(k for k in faces if k != "probe"), help="comma-separated: " + ", ".join(faces))
    ap.add_argument("--steps", choices=list(STEPS_FROM), default="xrnfit",
                    help="the steps the faces show: xrnfit's count (sent as the weather) or the watch's own")
    ap.add_argument("--compiler", help="EasyFace's Compiler.exe; without it, only the projects and the sheet")
    ap.add_argument("--wine", default="wine", help="the command that runs a Windows program (split on spaces)")
    a = ap.parse_args()
    global SRC_STEPS
    SRC_STEPS = STEPS_FROM[a.steps]
    if not 1000 <= a.goal <= 33000:
        sys.exit("the goal must be 1,000 to 33,000 (three times it fits in five digits)")
    os.makedirs(a.out, exist_ok=True)
    built = []
    for key in a.only.split(","):
        face, extras = faces[key](a.goal)
        project = write_project(face, extras, a.out)
        built.append(face)
        if a.compiler:
            compile_face(project, a.compiler, a.wine.split(), key)
    sheet(built, a.goal, os.path.join(a.out, "sheet.png"))
    print(f"sheet: {os.path.join(a.out, 'sheet.png')}")


if __name__ == "__main__":
    main()
