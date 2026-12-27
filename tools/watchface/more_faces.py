"""xrnfit's later faces, drawn with make_faces.py's pieces (see there for how a face is built).

Each shows the day's steps in the app's colours, and each changes with something besides:

- horizon:  a sky that follows the hour; a sun that rises toward the goal, then takes the colour reached.
- dial:     analog hands; the date at 3; a ring of the day's colour at 6; the hour's mark lit.
- gauge:    one dial, the goal half way round and three times it at the end; heart rate and battery.
- spoken:   the time in words, tinted by the part of the day; the full stop in the day's colour.
- ink:      the time whose digits fill with the day's colour like a waterline.
- prism:    a gem whose facets light toward the goal, then turn to the colour reached, one by one.
- stars:    a trail of stars lit toward the goal, then recoloured; a moon that wanes with the battery.
- lantern:  a flame that grows toward the goal, then takes the colour; oil for the battery; a glow at night.
- marquee:  dot-matrix time; twenty dots, each a twentieth of the goal, then each recoloured.
- probe:    not for keeping: shows what the watch gives a face (the weather's number, its own
            steps, seconds, analog hands), to check on the watch before the others go on it.

Everything a face may change is an image list on one source (make_faces.Face.pictures), a digit set,
or the hands; a list's frames are all one size.
"""
import math
import random

from PIL import Image, ImageDraw

import make_faces as mf
from make_faces import C, CORNER, H, SS, TIMES, TIERS, W, Digits, Face, Lap, Pic, colour, font, frames, mix, text_width

WHITE, BLACK = (255, 255, 255), (0, 0, 0)
AMBER = (0xFF, 0xB0, 0x20)


# ---- drawing ------------------------------------------------------------------------------------

def tc(tier):
    return C["under"] if tier == "under" else colour(tier)


def garnet(t):
    return mix(C["garnet"], C["garnet2"], max(0.0, min(1.0, t)))


def rgba(c):
    return c if len(c) == 4 else c + (255,)


def blank(w, h):
    return Image.new("RGBA", (w, h), (0, 0, 0, 0))


def poly(p, pts, fill, ox=0, oy=0):
    p.d.polygon([((x - ox) * SS, (y - oy) * SS) for x, y in pts], fill=rgba(fill))


def outline(p, pts, width, col, ox=0, oy=0):
    q = pts + [pts[0]]
    p.d.line([((x - ox) * SS, (y - oy) * SS) for x, y in q], fill=rgba(col), width=max(1, round(width * SS)), joint="curve")


def glow(p, cx, cy, r, col, strength):
    """A soft round glow of radius [r], strongest in the middle."""
    g = Image.radial_gradient("L").point(lambda v: int(255 * strength * max(0.0, 1 - v / 181) ** 1.8))
    size = max(1, int(2 * r * SS))
    g = g.resize((size, size), Image.BICUBIC)
    layer = Image.new("RGBA", (size, size), col + (0,))
    layer.putalpha(g)
    full = Image.new("RGBA", p.im.size, (0, 0, 0, 0))
    full.paste(layer, (int((cx - r) * SS), int((cy - r) * SS)))
    p.im.alpha_composite(full)


def arc(p, cx, cy, r, width, a0, a1, col):
    """A round-capped arc from [a0] to [a1] degrees, 0 at 12 o'clock, clockwise."""
    if a1 <= a0:
        return
    n = max(2, int((a1 - a0) * 3))
    pts = [(cx + r * math.cos(math.radians(a0 + (a1 - a0) * i / n - 90)), cy + r * math.sin(math.radians(a0 + (a1 - a0) * i / n - 90)))
           for i in range(n + 1)]
    p.stroke(pts, width, rgba(col))


def garnet_arc(p, cx, cy, r, width, a0, a1, n=16):
    for i in range(n):
        arc(p, cx, cy, r, width, a0 + (a1 - a0) * i / n, a0 + (a1 - a0) * (i + 1) / n, garnet(i / (n - 1)))


def line(p, x0, y0, x1, y1, width, col, n=None):
    """A round-capped line, stamped every quarter pixel or closer."""
    n = max(n or 0, int(math.hypot(x1 - x0, y1 - y0) * 4), 2)
    p.stroke([(x0 + (x1 - x0) * k / n, y0 + (y1 - y0) * k / n) for k in range(n + 1)], width, rgba(col))


def sparkle(p, cx, cy, r, col, inner=0.3):
    pts = []
    for i in range(8):
        rr = r if i % 2 == 0 else r * inner
        a = math.radians(i * 45 - 90)
        pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    poly(p, pts, col)


def battery_glyph(p, x, y, w, h, level, col):
    p.d.rounded_rectangle(p.s(x, y, x + w, y + h), radius=3 * SS, outline=rgba(col), width=round(2 * SS))
    p.rrect(x + w + 1, y + h * 0.3, x + w + 4, y + h * 0.7, 1, rgba(col))
    p.rrect(x + 3, y + 3, x + 3 + (w - 6) * max(0.08, level / 100), y + h - 3, 1.5, rgba(col))


def battery_colour(level, normal):
    return C["heart"] if level < 10 else AMBER if level < 20 else normal


def times_keys(goal, n):
    """[n] steps from nothing to the goal, then [n] steps within each colour, then three times the goal:
    (key, Lap, how many of n are done)."""
    out = [(round(goal * k / n), Lap(k / n), k) for k in range(n)]
    for i in range(4):
        lo, hi = TIMES[i], TIMES[i + 1]
        out += [(round(goal * (lo + (hi - lo) * j / n)), Lap(lo + (hi - lo) * j / n), j) for j in range(n)]
    out.append((goal * 3, Lap(3.0), n))
    return out


def progress_list(f, name, w, h, x, y, keys, draw, under=True):
    """An image list on the steps, a picture for each (key, Lap, done) of [keys]."""
    entries = []
    for k, lap, done in keys:
        p = Pic(w, h)
        draw(p, lap, done)
        entries.append((k, p.done()))
    f.pictures(name, mf.SRC_STEPS, entries, x, y, under=under)


def top_to_baseline(d, top):
    return top + d.cap


def clock(f, d, x, baseline, colon_fill, align="center", spacing=0):
    """HH:MM from one digit set, the colon a picture of its own (the background may be a list)."""
    hw = d.width(2, spacing)
    cw = text_width(":", d.f)
    left = x - (2 * hw + cw) / 2 if align == "center" else x
    f.number("hour", d, mf.SRC_HOUR, 2, left, baseline, spacing=spacing, blanking=False)
    f.number("minute", d, mf.SRC_MINUTE, 2, left + hw + cw, baseline, spacing=spacing, blanking=False)
    p = Pic(math.ceil(cw) + 2, d.h)
    p.text(":", (cw + 2) / 2, d.pad + d.cap - d.cap * 0.04, d.f, rgba(colon_fill), anchor="ms")
    f.image("colon", p.done(), left + hw - 1, baseline - d.cap - d.pad)
    return left, 2 * hw + cw


def date_words(f, x, baseline, size, week_fill, day_fill, align="left", weight="medium"):
    """The weekday then the day: from [x], or centred on it."""
    week, ww, cap = mf.word_list(f, "week", mf.SRC_WEEKDAY, mf.WEEKDAYS, range(7), size, week_fill, weight=weight)
    day = Digits(f, "day", weight, size, day_fill)
    gap = round(size * 0.28)
    total = ww + gap + day.width(2, 0)
    left = x - total / 2 if align == "center" else x
    f.pictures("week", mf.SRC_WEEKDAY, week, round(left), round(baseline - cap - 1))
    f.number("day", day, mf.SRC_DAY, 2, left + ww + gap, baseline)


def low_battery(f, x, y):
    """A battery only when it runs low: amber under 20, red under 10, nothing otherwise."""
    entries = []
    for k, col in ((0, C["heart"]), (10, AMBER), (20, None)):
        p = Pic(32, 18)
        if col:
            battery_glyph(p, 1, 2, 26, 14, k + 5, col)
        entries.append((k, p.done()))
    f.pictures("lowbattery", mf.SRC_BATTERY, entries, x, y)


def solid(w, h, col):
    return Image.new("RGBA", (w, h), rgba(col))


# ---- horizon ------------------------------------------------------------------------------------

SKY = {0: ("04060E", "151C36"), 5: ("0B1230", "3A3F78"), 6: ("1A1F4A", "C46A6A"), 8: ("1B3A6B", "E89A5C"),
       11: ("0E3A66", "2F86B8"), 16: ("12355C", "4C8FA8"), 18: ("2A2350", "E0874A"), 19: ("17163A", "A9456E"), 21: None}
HORIZON = 282


def hexc(s):
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4))


def sky_picture(top, low):
    """The sky to the horizon and its darker mirror below, a colour a row: at most 256 colours, no dither."""
    im = Image.new("RGBA", (W, H))
    d = ImageDraw.Draw(im)
    steps = 150
    for y in range(HORIZON):
        d.line([(0, y), (W, y)], fill=rgba(mix(top, low, round(y / (HORIZON - 1) * (steps - 1)) / (steps - 1))))
    wt, wb = mix(low, BLACK, 0.62), mix(top, BLACK, 0.55)
    for y in range(HORIZON, H):
        d.line([(0, y), (W, y)], fill=rgba(mix(wt, wb, (y - HORIZON) / (H - HORIZON - 1))))
    d.line([(0, HORIZON), (W, HORIZON)], fill=rgba(mix(low, WHITE, 0.25)))
    return im


def sun(p, lap, oy):
    """The sun for [lap], in a picture whose top is [oy] on the screen."""
    r = 56
    cy = (338 - 112 * lap.share if lap.tier == "under" else 226) - oy
    hz = HORIZON - oy
    col = garnet(0.5) if lap.tier == "master" else tc(lap.tier)
    if lap.tier != "under" or lap.share > 0.04:
        layer = Pic(p.w, p.h)
        glow(layer, 160, cy, 120, col, 0.30 if lap.tier != "under" else 0.12 + 0.18 * lap.share)
        layer.d.rectangle([0, hz * SS, p.w * SS, p.h * SS], fill=(0, 0, 0, 0))
        p.im.alpha_composite(layer.im)
    disc = Pic(p.w, p.h)
    box = [(160 - r) * SS, (cy - r) * SS, (160 + r) * SS, (cy + r) * SS]
    if lap.tier == "master":
        for i in range(int(2 * r * SS)):
            disc.d.line([(0, (cy - r) * SS + i), (p.w * SS, (cy - r) * SS + i)], fill=rgba(garnet(1 - i / (2 * r * SS))))
    elif lap.tier == "under":
        for i in range(int(2 * r * SS)):
            disc.d.line([(0, (cy - r) * SS + i), (p.w * SS, (cy - r) * SS + i)],
                        fill=rgba(mix(mix(C["under"], WHITE, 0.35), C["under"], min(1, i / (r * SS)))))
    else:
        disc.d.rectangle([0, 0, p.w * SS, p.h * SS], fill=rgba(tc(lap.tier)))
        disc.d.rectangle([0, (cy + r - 2 * r * lap.share) * SS, p.w * SS, p.h * SS], fill=rgba(tc(lap.next)))
    mask = Image.new("L", disc.im.size, 0)
    ImageDraw.Draw(mask).ellipse(box, fill=255)
    ImageDraw.Draw(mask).rectangle([0, hz * SS, p.w * SS, p.h * SS], fill=0)
    p.im.paste(disc.im, (0, 0), mask)
    seen = max(0.0, min(1.0, (hz - (cy - r)) / (2 * r)))
    if seen > 0:
        for yy, ww in ((10, 70), (20, 46), (30, 24)):
            w2 = ww * (0.35 + 0.65 * seen)
            p.rrect(160 - w2 / 2, hz + yy, 160 + w2 / 2, hz + yy + 2.5, 1.2, rgba(mix(BLACK, col, 0.35 + 0.5 * seen)))


def horizon(goal):
    f = Face("horizon", goal)
    skies = {}
    entries = []
    for hour, pair in SKY.items():
        if pair is None:
            entries.append((hour, entries[0][1]))
            continue
        key = pair
        if key not in skies:
            skies[key] = sky_picture(hexc(pair[0]), hexc(pair[1]))
        entries.append((hour, skies[key]))
    f.pictures("sky", mf.SRC_HOUR, entries, 0, 0, under=True)
    oy = 100
    progress_list(f, "sun", W, 224, 0, oy, [(k, Lap(t), 0) for k, t in frames(goal)], lambda p, lap, _: sun(p, lap, oy))
    time = Digits(f, "time", "semibold", 96, WHITE, eleventh="0")
    clock(f, time, 160, top_to_baseline(time, 44), WHITE)
    date_words(f, 160, 152, 26, (0xE6, 0xE8, 0xF0), (0xE6, 0xE8, 0xF0), align="center")
    steps = Digits(f, "steps", "medium", 26, (0xC8, 0xCC, 0xD8))
    f.number("steps", steps, mf.SRC_STEPS, 5, 160, 350, align="center")
    low_battery(f, 144, 16)
    return f, []


# ---- dial ---------------------------------------------------------------------------------------

DIAL_C = (160, 192)
TRACK = (30, 30, 290, 355, 54)


def track_point(pts, angle, cx=DIAL_C[0], cy=DIAL_C[1]):
    """Where a ray from the centre at [angle] meets the rounded track, and its direction."""
    a = math.radians(angle - 90)
    ux, uy = math.cos(a), math.sin(a)
    best = max(pts, key=lambda q: ((q[0] - cx) * ux + (q[1] - cy) * uy) / (math.hypot(q[0] - cx, q[1] - cy) + 1e-9))
    dist = math.hypot(best[0] - cx, best[1] - cy)
    return cx + dist * ux, cy + dist * uy, ux, uy


def hand_picture(length, width, col, tail, outline_w=2, cap=None):
    p = Pic(W, H)
    cx, cy = DIAL_C
    if outline_w:
        line(p, cx, cy + tail, cx, cy - length, width + 2 * outline_w, BLACK)
    line(p, cx, cy + tail, cx, cy - length, width, col)
    if cap:
        p.circle(cx, cy, 8, fill=rgba(C["text"]))
        p.circle(cx, cy, 4, fill=rgba(cap))
    return p.done()


def dial(goal):
    f = Face("dial", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    pts = mf.outline_points(*TRACK, n=2880)
    for i in range(60):
        if i % 5:
            x, y, _, _ = track_point(pts, i * 6)
            bg.circle(x, y, 1.6, fill=(0x3A, 0x3A, 0x42, 255))

    def index(p, i, lit):
        x, y, ux, uy = track_point(pts, i * 30)
        line(p, x, y, x - ux * 18, y - uy * 18, 5 if lit else 4, C["text"] if lit else C["faint"], n=12)

    f34 = font("semibold", 34)
    cap34 = -f34.getbbox("0", anchor="ls")[1] / SS

    def numeral(p, s, lit):
        if s == "12":
            p.text("12", 160, 40 + cap34, f34, rgba(C["text"] if lit else C["faint"]), anchor="ms")
        else:
            p.text("9", 46, 192 + cap34 / 2, f34, rgba(C["text"] if lit else C["faint"]), anchor="ls")

    for i in range(12):
        if i not in (0, 3, 9):
            index(bg, i, False)
    numeral(bg, "12", False)
    numeral(bg, "9", False)
    bg.rrect(228, 176, 276, 208, 8, rgba(C["card"]))
    f.background(bg.done())
    lit = []
    for i in range(12):
        p = Pic(W, H)
        if i == 0:
            numeral(p, "12", True)
        elif i == 9:
            numeral(p, "9", True)
        elif i == 3:
            p.d.rounded_rectangle(p.s(228, 176, 276, 208), radius=8 * SS, outline=rgba(C["text"]), width=2 * SS)
        else:
            index(p, i, True)
        lit.append(p.done())
    f.pictures("lit", mf.SRC_HOUR, [(h, lit[h % 12]) for h in range(24)], 0, 0)

    def ring(p, lap, _):
        cx = cy = 44
        if lap.tier == "master":
            garnet_arc(p, cx, cy, 37, 10, 0, 360)
            return
        arc(p, cx, cy, 37, 10, 0, 360, C["card"] if lap.tier == "under" else lap.base())
        if lap.share > 0.004:
            arc(p, cx, cy, 37, 10, 0, 360 * lap.share, lap.fill())
    progress_list(f, "ring", 88, 88, 116, 240, [(k, Lap(t), 0) for k, t in frames(goal)], ring)
    small = Digits(f, "small", "medium", 17, C["muted"])
    f.number("steps", small, mf.SRC_STEPS, 5, 160, 291, align="center")
    day = Digits(f, "date", "semibold", 24, C["text"])
    f.number("day", day, mf.SRC_DAY, 2, 252, 201, align="center")
    f.hands(hand_picture(78, 9, C["text"], 14), hand_picture(124, 7, C["text"], 14),
            hand_picture(132, 2.4, C["heart"], 24, outline_w=0, cap=C["heart"]), *DIAL_C)
    return f, []


# ---- gauge --------------------------------------------------------------------------------------

def gauge_angle(times):
    times = min(times, 3.0)
    return -120 + 120 * times if times <= 1 else 60 * (times - 1)


def gauge(goal):
    f = Face("gauge", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    cx, cy, R, w = 160, 268, 100, 12
    arc(bg, cx, cy, R, w, -120, 120, C["card"])
    for v, L, wd, col in ((0.25, 8, 2.4, C["faint"]), (0.5, 8, 2.4, C["faint"]), (0.75, 8, 2.4, C["faint"]),
                          (1.0, 16, 3.4, C["text"]), (1.5, 11, 2.8, C["muted"]), (2.0, 11, 2.8, C["muted"]),
                          (2.5, 11, 2.8, C["muted"]), (3.0, 16, 3.4, C["text"])):
        a = math.radians(gauge_angle(v) - 90)
        r0 = R - w / 2 - 6
        line(bg, cx + r0 * math.cos(a), cy + r0 * math.sin(a), cx + (r0 - L) * math.cos(a), cy + (r0 - L) * math.sin(a), wd, col, n=12)
    mf.heart(bg, 82, 334, 18, rgba(C["heart"]))
    f.background(bg.done())
    ox, oy = 40, 148

    def fill(p, lap, _):
        x, y = cx - ox, cy - oy
        end = gauge_angle(lap.times)
        if lap.tier == "master":
            garnet_arc(p, x, y, R, w, -120, 120)
        elif lap.times > 0.01:
            arc(p, x, y, R, w, -120, end, tc(lap.tier))
        a = math.radians(end - 90)
        line(p, x + (R - 15) * math.cos(a), y + (R - 15) * math.sin(a), x + (R + 15) * math.cos(a), y + (R + 15) * math.sin(a), 9, BLACK, n=16)
        line(p, x + (R - 13) * math.cos(a), y + (R - 13) * math.sin(a), x + (R + 13) * math.cos(a), y + (R + 13) * math.sin(a), 5, WHITE, n=16)
    progress_list(f, "gauge", 240, 190, ox, oy, [(k, Lap(t), 0) for k, t in frames(goal)], fill)
    time = Digits(f, "time", "bold", 84, C["text"], eleventh="0")
    clock(f, time, 160, top_to_baseline(time, 34), C["text"])
    date_words(f, 160, 136, 24, C["muted"], C["muted"], align="center")
    steps = Digits(f, "steps", "semibold", 44, C["text"])
    f.number("steps", steps, mf.SRC_STEPS, 5, 160, 282, align="center")
    small = Digits(f, "small", "medium", 26, C["text"])
    f.number("heart", small, mf.SRC_HEART, 3, 106, 350)
    entries = []
    for k in (0, 10, 20):
        p = Pic(30, 18)
        battery_glyph(p, 1, 2, 24, 13, k + 5 if k < 20 else 70, battery_colour(k, C["muted"]))
        entries.append((k, p.done()))
    f.pictures("battery_icon", mf.SRC_BATTERY, entries, 181, 334)
    f.number("battery", small, mf.SRC_BATTERY, 3, 214, 350)
    return f, []


# ---- spoken -------------------------------------------------------------------------------------

ONES = ("twelve one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen "
        "sixteen seventeen eighteen nineteen").split()
TENS = {2: "twenty", 3: "thirty", 4: "forty", 5: "fifty"}
TINT = {0: (0xB8, 0xC4, 0xE6), 5: (0xFF, 0xC9, 0xA3), 11: (0xF5, 0xF5, 0xF7), 17: (0xFF, 0xB2, 0x7A), 21: (0xB8, 0xC4, 0xE6)}
DAYS = ["sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"]


def minute_words(m):
    if m == 0:
        return ["o'clock"]
    if m < 10:
        return ["oh " + ONES[m]]
    if m < 20:
        return [ONES[m]]
    t, o = divmod(m, 10)
    return [TENS[t]] if o == 0 else [TENS[t] + "-", ONES[o]]


def tint(h):
    return TINT[max(k for k in TINT if k <= h)]


def spoken(goal):
    f = Face("spoken", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    f.background(bg.done())
    fh = font("bold", 60)
    asc = math.ceil(-fh.getbbox("hlt", anchor="ls")[1] / SS)
    desc = math.ceil(fh.getbbox("g", anchor="ls")[3] / SS)
    hours = []
    made = {}
    for h in range(24):
        word, col = ONES[h % 12 or 12], tint(h)
        if (word, col) not in made:
            p = Pic(260, asc + desc + 2)
            p.text(word, 0, 1 + asc, fh, rgba(col))
            made[(word, col)] = p.done()
        hours.append((h, made[(word, col)]))
    f.pictures("hourword", mf.SRC_HOUR, hours, 30, 112 - 1 - asc)
    # The minutes in words over a field of the day's colour: each picture is black but for its words
    # and a hole where the full stop goes, through which the colour shows.
    box = (30, 130, 260, 128)
    field = []
    for k, t in mf.tier_keys(goal):
        if t == "master":
            p = Pic(box[2], box[3])
            for i in range(box[3] * SS):
                p.d.line([(0, i), (box[2] * SS, i)], fill=rgba(garnet(i / (box[3] * SS))))
            field.append((k, p.done()))
        else:
            field.append((k, solid(box[2], box[3], tc(t))))
    f.pictures("stop", mf.SRC_STEPS, field, box[0], box[1])
    fm = font("semibold", 52)
    minutes = []
    for m in range(60):
        p = Pic(box[2], box[3], (0, 0, 0, 255))
        lines = minute_words(m)
        for i, word in enumerate(lines):
            p.text(word, 0, 46 + 60 * i, fm, rgba(C["text"]))
        x = text_width(lines[-1], fm) + 12
        y = 46 + 60 * (len(lines) - 1) - 7
        p.d.ellipse(p.s(x - 7.5, y - 7.5, x + 7.5, y + 7.5), fill=(0, 0, 0, 0))
        minutes.append((m, p.done()))
    f.pictures("minutewords", mf.SRC_MINUTE, minutes, box[0], box[1])

    def rule(p, lap, _):
        if lap.tier == "under":
            p.rrect(0, 0, 260, 4, 2, rgba(C["card"]))
            if lap.share > 0:
                p.rrect(0, 0, max(4, 260 * lap.share), 4, 2, rgba(C["under"]))
    progress_list(f, "rule", 260, 4, 30, 278, [(k, Lap(t), 0) for k, t in frames(goal)[:21]], rule, under=False)
    fd = font("medium", 24)
    up = math.ceil(-fd.getbbox("dhk", anchor="ls")[1] / SS)
    down = math.ceil(fd.getbbox("y", anchor="ls")[3] / SS)
    wide = math.ceil(max(text_width(d, fd) for d in DAYS)) + 1
    week = []
    for i, d in enumerate(DAYS):
        p = Pic(wide, up + down + 2)
        p.text(d, 0, 1 + up, fd, rgba(C["muted"]))
        week.append((i, p.done()))
    f.pictures("week", mf.SRC_WEEKDAY, week, 30, 330 - up - 1)
    day = Digits(f, "day", "medium", 24, C["muted"])
    f.number("day", day, mf.SRC_DAY, 2, 290, 330, align="right")
    return f, []


# ---- ink ----------------------------------------------------------------------------------------

def ink(goal):
    f = Face("ink", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    f.background(bg.done())
    date_words(f, 160, 96, 24, C["muted"], C["muted"], align="center")
    fb = font("bold", 108)
    cell = math.ceil(max(text_width(str(d), fb) for d in range(10)))
    cw = math.ceil(text_width(":", fb))
    cap = math.ceil(-fb.getbbox("0123456789", anchor="ls")[1] / SS)
    h = cap + 2
    total = 4 * cell + cw
    left = round(160 - total / 2)
    top = 150
    base = top + 1 + cap

    def level(p, lap, _):
        if lap.tier == "master":
            for i in range(h * SS):
                p.d.line([(0, i), (total * SS, i)], fill=rgba(garnet(1 - i / (h * SS))))
            return
        upper, lower = ((0xE4, 0xE4, 0xE8), C["under"]) if lap.tier == "under" else (tc(lap.tier), tc(lap.next))
        y = 1 + cap * (1 - lap.share)
        p.d.rectangle([0, 0, total * SS, y * SS], fill=rgba(upper))
        p.d.rectangle([0, y * SS, total * SS, h * SS], fill=rgba(lower))
    progress_list(f, "level", total, h, left, top, [(k, Lap(t), 0) for k, t in frames(goal)], level)

    def stencil(ch):
        """Black with a hole the shape of [ch], through which the level shows."""
        mask = Image.new("L", (cell * SS, h * SS), 255)
        ImageDraw.Draw(mask).text((cell * SS / 2, (1 + cap) * SS), ch, font=fb, fill=0, anchor="ms", features=["tnum"])
        im = Image.new("RGBA", mask.size, (0, 0, 0, 255))
        im.putalpha(mask)
        return im.resize((cell, h), Image.LANCZOS)

    glyphs = {str(d): stencil(str(d)) for d in range(10)}
    for name, src, n, x in (("h1", mf.SRC_HOUR_HI, 3, left), ("h2", mf.SRC_HOUR_LO, 10, left + cell),
                            ("m1", mf.SRC_MINUTE_HI, 6, left + 2 * cell + cw), ("m2", mf.SRC_MINUTE_LO, 10, left + 3 * cell + cw)):
        f.pictures(name, src, [(d, glyphs[str(d)]) for d in range(n)], x, top)
    p = Pic(cw, h, (0, 0, 0, 255))
    p.text(":", cw / 2, 1 + cap - cap * 0.04, fb, rgba(C["text"]), anchor="ms")
    f.image("colon", p.done(), left + 2 * cell, top)
    steps = Digits(f, "steps", "medium", 26, C["muted"])
    f.number("steps", steps, mf.SRC_STEPS, 5, 160, 300, align="center")
    return f, []


# ---- prism --------------------------------------------------------------------------------------

GIRDLE = [(68, 95), (114, 95), (160, 95), (206, 95), (252, 95)]
TABLE = [(112, 53), (144, 53), (176, 53), (208, 53)]
CULET = (160, 203)
LOW = [(x, y + 7) for x, y in GIRDLE]
SIDE_L, SIDE_R = (104.8, 138.2), (215.2, 138.2)
FACETS = [  # corners, shade (0 dark, 1 mid, 2 light)
    ([GIRDLE[0], TABLE[0], GIRDLE[1]], 1), ([TABLE[0], GIRDLE[1], TABLE[1]], 2), ([GIRDLE[1], TABLE[1], GIRDLE[2]], 1),
    ([TABLE[1], GIRDLE[2], TABLE[2]], 2), ([GIRDLE[2], TABLE[2], GIRDLE[3]], 1), ([TABLE[2], GIRDLE[3], TABLE[3]], 2),
    ([GIRDLE[3], TABLE[3], GIRDLE[4]], 0),
    ([LOW[0], LOW[1], SIDE_L], 0), ([LOW[1], CULET, SIDE_L], 1), ([LOW[1], LOW[2], CULET], 2), ([LOW[2], LOW[3], CULET], 1),
    ([LOW[3], SIDE_R, CULET], 0), ([LOW[3], LOW[4], SIDE_R], 0),
]
# Lit from the bottom up, as if filling.
ORDER = sorted(range(len(FACETS)), key=lambda i: -sum(q[1] for q in FACETS[i][0]) / 3)
SHADES = {
    "empty": [(0x12, 0x12, 0x16), (0x1C, 0x1C, 0x1F), (0x26, 0x26, 0x2B)],
    "under": [(0x2F, 0x6A, 0xD0), (0x5B, 0x9B, 0xFF), (0x9C, 0xC3, 0xFF)],
    "bronze": [(0x9C, 0x5A, 0x35), (0xD9, 0x89, 0x5A), (0xF0, 0xA9, 0x7F)],
    "silver": [(0x8E, 0x98, 0xA6), (0xD5, 0xDC, 0xE6), (0xFF, 0xFF, 0xFF)],
    "gold": [(0xB8, 0x89, 0x1A), (0xF7, 0xC8, 0x43), (0xFF, 0xE0, 0x8A)],
    "diamond": [(0x3F, 0xB5, 0xCC), (0x7F, 0xE9, 0xFF), (0xD6, 0xFA, 0xFF)],
    "master": [(0x9B, 0x12, 0x39), (0xD8, 0x1B, 0x4A), (0xE0, 0x4E, 0x9A)],
}


def gem(p, lap, done, ox, oy):
    n = len(FACETS)
    kinds = [None] * n
    for rank, i in enumerate(ORDER):
        if lap.tier == "under":
            kinds[i] = "under" if rank < done else "empty"
        elif lap.tier == "master":
            kinds[i] = "master"
        else:
            kinds[i] = lap.next if rank < done else lap.tier
    main = "under" if lap.tier == "under" else lap.tier
    if lap.tier != "under" or done:
        glow(p, 160 - ox, 128 - oy, 130, SHADES[main][1], 0.22 if lap.tier != "under" else 0.06 + 0.14 * done / n)
    for (pts, sh), k in zip(FACETS, kinds):
        poly(p, pts, SHADES[k][sh], ox, oy)
    band = kinds[ORDER[-1]] if lap.tier != "under" else ("under" if done >= n / 2 else "empty")
    poly(p, [GIRDLE[0], GIRDLE[4], LOW[4], LOW[0]], SHADES[band][1], ox, oy)
    for (pts, _), k in zip(FACETS, kinds):
        outline(p, pts, 1.1, (0x34, 0x34, 0x3A) if k == "empty" else mix(SHADES[k][2], WHITE, 0.35), ox, oy)
    if lap.times >= 2.5:
        for x, y, r in ((236, 60, 11), (84, 74, 7), (246, 150, 6)):
            sparkle(p, x - ox, y - oy, r, WHITE)


def prism(goal):
    f = Face("prism", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    f.background(bg.done())
    ox, oy = 28, 16
    progress_list(f, "gem", 264, 212, ox, oy, times_keys(goal, len(FACETS)), lambda p, lap, done: gem(p, lap, done, ox, oy))
    time = Digits(f, "time", "semibold", 92, C["text"], eleventh="0")
    clock(f, time, 160, top_to_baseline(time, 230), C["text"])
    date_words(f, 160, 340, 24, C["muted"], C["muted"], align="center")
    return f, []


# ---- stars --------------------------------------------------------------------------------------

NIGHT = (0x06, 0x0A, 0x18)
TRAIL = [(54, 336), (96, 316), (82, 280), (128, 266), (170, 286), (204, 256), (176, 226), (222, 214), (246, 236), (262, 186)]


def field_stars():
    rnd = random.Random(7)
    out = []
    while len(out) < 44:
        x, y = rnd.uniform(30, 300), rnd.uniform(20, 370)
        if (x < 230 and 30 < y < 150) or math.hypot(x - 266, y - 72) < 28:
            continue
        if min(math.hypot(x - a, y - b) for a, b in TRAIL) < 16:
            continue
        out.append((x, y, rnd.choice([0.9, 1.1, 1.4]), rnd.choice([(0x2A, 0x33, 0x54), (0x4A, 0x55, 0x78), (0x33, 0x3C, 0x60)])))
    return out


def trail(p, lap, done, ox, oy):
    cols = []
    for k in range(10):
        if lap.tier == "under":
            cols.append((0x9C, 0xC3, 0xFF) if k < done else None)
        elif lap.tier == "master":
            cols.append(garnet(k / 9))
        else:
            cols.append(tc(lap.next) if k < done else tc(lap.tier))
    for k in range(9):
        if cols[k] and cols[k + 1]:
            (x0, y0), (x1, y1) = TRAIL[k], TRAIL[k + 1]
            col = C["under"] if lap.tier == "under" else mix(cols[k + 1], NIGHT, 0.35)
            line(p, x0 - ox, y0 - oy, x1 - ox, y1 - oy, 2.2, col, n=40)
    for k, (x, y) in enumerate(TRAIL):
        if cols[k]:
            summit = k == 9
            glow(p, x - ox, y - oy, 22 if summit else 13, cols[k], 0.5)
            sparkle(p, x - ox, y - oy, 11 if summit else 6.5, cols[k], 0.36)
            p.circle(x - ox, y - oy, 2.6 if summit else 1.7, fill=rgba(WHITE))


def moon_picture(level):
    p = Pic(36, 36)
    col = battery_colour(level, (0xE8, 0xEC, 0xF8))
    p.circle(18, 18, 16, fill=rgba(col))
    # The shadow comes in from the left as the battery runs down.
    p.circle(18 - 32 * level / 100, 18, 16.4, fill=(0, 0, 0, 0))
    return p.done()


def stars(goal):
    f = Face("stars", goal)
    bg = Pic(W, H, rgba(NIGHT))
    for x, y, r, c in field_stars():
        bg.circle(x, y, r, fill=rgba(c))
    for k in range(9):
        (x0, y0), (x1, y1) = TRAIL[k], TRAIL[k + 1]
        for i in range(0, 41, 6):
            bg.circle(x0 + (x1 - x0) * i / 40, y0 + (y1 - y0) * i / 40, 0.8, fill=(0x22, 0x2A, 0x48, 255))
    for x, y in TRAIL:
        bg.circle(x, y, 3.2, outline=(0x3A, 0x44, 0x6A, 255), width=1.4)
    f.background(bg.done())
    ox, oy = 30, 160
    progress_list(f, "trail", 262, 200, ox, oy, times_keys(goal, 10), lambda p, lap, done: trail(p, lap, done, ox, oy))
    f.pictures("moon", mf.SRC_BATTERY, [(k, moon_picture(k)) for k in range(0, 101, 10)], 248, 54)
    time = Digits(f, "time", "medium", 80, (0xE8, 0xEC, 0xF8), eleventh="0")
    clock(f, time, 30, top_to_baseline(time, 40), (0xE8, 0xEC, 0xF8), align="left")
    date_words(f, 32, 138, 24, (0x8A, 0x93, 0xB0), (0x8A, 0x93, 0xB0))
    return f, []


# ---- lantern ------------------------------------------------------------------------------------

FLAME = {"under": ((0x5B, 0x9B, 0xFF), (0xDC, 0xE9, 0xFF)), "bronze": ((0xD9, 0x89, 0x5A), (0xFF, 0xE2, 0xC8)),
         "silver": ((0xD5, 0xDC, 0xE6), WHITE), "gold": ((0xF7, 0xC8, 0x43), (0xFF, 0xF4, 0xC2)),
         "diamond": ((0x7F, 0xE9, 0xFF), (0xE9, 0xFD, 0xFF)), "master": ((0xD8, 0x1B, 0x4A), (0xFF, 0xC2, 0xD6))}
GLASS = (200, 94, 64, 96)


def teardrop(cx, base, h, w, n=90):
    pts = []
    for i in range(n):
        t = 2 * math.pi * i / n
        pts.append((cx + math.sin(t) * (0.5 + 0.5 * math.cos(t)) ** 0.9 * w, base - (1 - math.cos(t)) / 2 * h))
    return pts


def flame(p, lap, _):
    outer, core = FLAME[lap.tier]
    size = (0.25 + 0.75 * lap.share) if lap.tier == "under" else 1.0
    cx, base = GLASS[2] / 2, 86
    glow(p, cx, 66, 46, outer, 0.35 * size + 0.1)
    fh, fw = 70 * size, 15 * size + 6
    poly(p, teardrop(cx, base, fh, fw), outer)
    if lap.tier not in ("under", "master") and lap.share > 0:
        poly(p, teardrop(cx, base, fh * (0.25 + 0.7 * lap.share), fw * (0.3 + 0.65 * lap.share)), FLAME[lap.next][0])
    poly(p, teardrop(cx, base - 2, fh * 0.32, fw * 0.36), core)


def lantern(goal):
    f = Face("lantern", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    f.background(bg.done())
    gx, gy, gw, gh = 82, 0, 238, 300
    glows = {}
    for strength in (0.55, 0.25, 0.0):
        p = Pic(gw, gh)
        if strength:
            glow(p, 232 - gx, 150 - gy, 150, (0x8A, 0x5A, 0x28), strength)
        glows[strength] = p.done()
    f.pictures("glow", mf.SRC_HOUR, [(0, glows[0.55]), (6, glows[0.25]), (8, glows[0.0]), (17, glows[0.25]), (19, glows[0.55])], gx, gy, under=True)
    x, y, w, h = GLASS
    f.image("glass", solid(w, h, (0x0E, 0x0E, 0x12)), x, y)
    progress_list(f, "flame", w, h, x, y, [(k, Lap(t), 0) for k, t in frames(goal)], flame, under=False)
    body = Pic(W, 240)
    body.rrect(231, 0, 233, 48, 1, (0x44, 0x44, 0x4C, 255))
    body.circle(232, 52, 6, outline=(0x6A, 0x6A, 0x72, 255), width=2)
    poly(body, [(212, 60), (252, 60), (280, 88), (184, 88)], (0x2A, 0x2A, 0x30))
    poly(body, [(212, 60), (252, 60), (256, 64), (208, 64)], (0x5E, 0x5E, 0x68))
    body.rrect(186, 88, 278, 94, 2, (0x3A, 0x3A, 0x42, 255))
    for px in (196, 264):
        body.rrect(px, 88, px + 4, 194, 1.5, (0x8E, 0x8E, 0x96, 255))
    body.rrect(196, 92, 268, 95, 1, (0x8E, 0x8E, 0x96, 255))
    poly(body, [(184, 192), (280, 192), (272, 236), (192, 236)], (0x2A, 0x2A, 0x30))
    body.rrect(184, 192, 280, 197, 2, (0x5E, 0x5E, 0x68, 255))
    body.rrect(204, 204, 260, 226, 4, (0x0E, 0x0E, 0x12, 255))
    f.image("body", body.done(), 0, 0)
    oils = []
    for k in range(0, 101, 10):
        p = Pic(56, 22)
        if k:
            top = 22 - 22 * k / 100
            p.rrect(0, top, 56, 22, 4, rgba(AMBER if k >= 20 else C["heart"]))
        else:
            p.rrect(0, 20, 56, 22, 1, rgba(C["heart"]))
        oils.append((k, p.done()))
    f.pictures("oil", mf.SRC_BATTERY, oils, 204, 204)
    date_words(f, 32, 244, 24, C["muted"], C["muted"])
    time = Digits(f, "time", "semibold", 88, (0xF5, 0xEB, 0xDD), eleventh="0")
    clock(f, time, 30, top_to_baseline(time, 262), (0xF5, 0xEB, 0xDD), align="left")
    return f, []


# ---- marquee ------------------------------------------------------------------------------------

BIG = {"0": "01110 10001 10011 10101 11001 10001 01110", "1": "00100 01100 00100 00100 00100 00100 01110",
       "2": "01110 10001 00001 00010 00100 01000 11111", "3": "11111 00010 00100 00010 00001 10001 01110",
       "4": "00010 00110 01010 10010 11111 00010 00010", "5": "11111 10000 11110 00001 00001 10001 01110",
       "6": "00110 01000 10000 11110 10001 10001 01110", "7": "11111 00001 00010 00100 01000 01000 01000",
       "8": "01110 10001 10001 01110 10001 10001 01110", "9": "01110 10001 10001 01111 00001 00010 01100"}
SMALL = {"0": "111 101 101 101 111", "1": "010 110 010 010 111", "2": "111 001 111 100 111", "3": "111 001 111 001 111",
         "4": "101 101 111 001 001", "5": "111 100 111 001 111", "6": "111 100 111 101 111", "7": "111 001 010 010 010",
         "8": "111 101 111 101 111", "9": "111 101 111 001 111",
         "A": "010 101 111 101 101", "D": "110 101 101 101 110", "E": "111 100 110 100 111", "F": "111 100 110 100 100",
         "H": "101 101 111 101 101", "I": "111 010 010 010 111", "M": "10001 11011 10101 10001 10001",
         "N": "1001 1101 1011 1001 1001", "O": "111 101 101 101 111", "R": "110 101 110 101 101",
         "S": "111 100 111 001 111", "T": "111 010 010 010 010", "U": "101 101 101 101 111",
         "W": "10001 10001 10101 10101 01010"}
UNLIT = (0x1F, 0x1F, 0x24)


def matrix(p, glyph, x, y, dot, pitch, on, off=None):
    rows = glyph.split()
    for j, row in enumerate(rows):
        for i, c in enumerate(row):
            cx, cy = x + i * pitch + dot / 2, y + j * pitch + dot / 2
            if c == "1":
                p.circle(cx, cy, dot / 2, fill=rgba(on))
            elif off:
                p.circle(cx, cy, dot / 2, fill=rgba(off))


def glyph_width(glyph, dot, pitch):
    return len(glyph.split()[0]) * pitch - (pitch - dot)


class MatrixDigits:
    """A digit set of dot-matrix pictures, standing in for make_faces.Digits."""

    def __init__(self, face, name, font_map, dot, pitch, on, off=None):
        self.cell = max(glyph_width(font_map[str(d)], dot, pitch) for d in range(10))
        self.cap = len(font_map["0"].split()) * pitch - (pitch - dot)
        self.pad = 0
        self.h = self.cap
        self.names = []
        for i in range(11):
            p = Pic(self.cell, self.h)
            g = font_map[str(i % 10)]
            matrix(p, g, (self.cell - glyph_width(g, dot, pitch)) / 2, 0, dot, pitch, on, off)
            self.names.append(face.add(f"{name}_{i:02d}.png", p.done()))

    def width(self, n, spacing):
        return n * self.cell + (n - 1) * spacing


def marquee(goal):
    f = Face("marquee", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    f.background(bg.done())
    big = MatrixDigits(f, "time", BIG, 8, 11, C["text"], UNLIT)
    f.number("hour", big, mf.SRC_HOUR, 2, 28, 46 + big.cap, spacing=13, blanking=False)
    f.number("minute", big, mf.SRC_MINUTE, 2, 175, 46 + big.cap, spacing=13, blanking=False)
    p = Pic(8, big.cap)
    matrix(p, "0 0 1 0 1 0 0", 0, 0, 8, 11, C["text"], UNLIT)
    f.image("colon", p.done(), 156, 46)
    dot, pitch = 4, 6
    small = MatrixDigits(f, "small", SMALL, dot, pitch, C["muted"])
    words = []
    ww = max(sum(glyph_width(SMALL[c], dot, pitch) for c in w) + pitch * 2 for w in mf.WEEKDAYS)
    for i, w in enumerate(mf.WEEKDAYS):
        p = Pic(ww, small.cap)
        x = ww - (sum(glyph_width(SMALL[c], dot, pitch) for c in w) + pitch * 2)
        for c in w:
            matrix(p, SMALL[c], x, 0, dot, pitch, C["muted"])
            x += glyph_width(SMALL[c], dot, pitch) + pitch
        words.append((i, p.done()))
    gap = 12
    total = ww + gap + small.width(2, pitch)
    left = 160 - total / 2
    f.pictures("week", mf.SRC_WEEKDAY, words, round(left), 136)
    f.number("day", small, mf.SRC_DAY, 2, left + ww + gap, 136 + small.cap, spacing=pitch)

    def grid(p, lap, done):
        for k in range(20):
            r, c = divmod(k, 5)
            if lap.tier == "under":
                col = C["under"] if k < done else C["card"]
            elif lap.tier == "master":
                col = garnet(k / 19)
            else:
                col = tc(lap.next) if k < done else tc(lap.tier)
            p.circle(12 + c * 36, 12 + r * 36, 12, fill=rgba(col))
    progress_list(f, "grid", 168, 132, 76, 186, times_keys(goal, 20), grid, under=False)
    f.number("steps", small, mf.SRC_STEPS, 5, 160, 334 + small.cap, align="center", spacing=pitch)
    return f, []


# ---- probe --------------------------------------------------------------------------------------

def probe(goal):
    """What the watch gives a face, each with a letter: A the weather's air quality figure (xrnfit's
    count), T its temperature, W the watch's own steps, S the seconds, H and L today's high and low,
    I the weather's condition; a list on A (its colour by size), one on the "temperature invalid"
    flag; and analog hands about the centre."""
    f = Face("probe", goal)
    bg = Pic(W, H)
    mf.screen_shape(bg)
    lf = font("medium", 22)
    for s, x, y in (("A", 30, 76), ("T", 30, 118), ("W", 30, 160), ("S", 30, 202), ("H", 30, 244),
                    ("L", 160, 244), ("I", 200, 118)):
        bg.text(s, x, y, lf, rgba(C["muted"]))
    for i in range(12):
        a = math.radians(i * 30 - 90)
        line(bg, 160 + 150 * math.cos(a), 192 + 150 * math.sin(a), 160 + 138 * math.cos(a), 192 + 138 * math.sin(a), 3, C["faint"], n=6)
    f.background(bg.done())
    f.hands(hand_picture(70, 6, C["heart"], 0, outline_w=0), hand_picture(120, 4, C["text"], 0, outline_w=0),
            hand_picture(135, 2, C["accent"], 0, outline_w=0, cap=C["accent"]), *DIAL_C)
    num = Digits(f, "num", "semibold", 34, C["text"])
    f.number("aqi", num, mf.SRC_WEATHER_AQI, 5, 60, 78)
    f.number("temp", num, mf.SRC_WEATHER_TEMP, 3, 60, 120)
    f.number("icon", num, mf.SRC_WEATHER_ICON, 2, 230, 120)
    f.number("watch", num, mf.SRC_WATCH_STEPS, 5, 60, 162)
    f.number("second", num, mf.SRC_SECOND, 2, 60, 204, blanking=False)
    f.number("high", num, mf.SRC_TODAY_HIGH, 3, 60, 246)
    f.number("low", num, mf.SRC_TODAY_LOW, 3, 190, 246)
    sizes = []
    for k, label, col in ((0, "0", C["faint"]), (100, "100", C["under"]), (1000, "1k", C["bronze"]),
                          (10000, "10k", C["gold"]), (20000, "20k", C["garnet"])):
        p = Pic(110, 34)
        p.rrect(0, 0, 110, 34, 17, rgba(col))
        p.text(label, 55, 25, font("semibold", 22), rgba(BLACK), anchor="ms")
        sizes.append((k, p.done()))
    f.pictures("size", mf.SRC_WEATHER_AQI, sizes, 30, 300)
    flags = []
    for k, label, col in ((0, "ok", C["under"]), (1, "bad", C["heart"])):
        p = Pic(70, 34)
        p.rrect(0, 0, 70, 34, 17, rgba(col))
        p.text(label, 35, 25, font("semibold", 22), rgba(BLACK), anchor="ms")
        flags.append((k, p.done()))
    f.pictures("invalid", mf.SRC_TEMP_INVALID, flags, 160, 300)
    return f, []


FACES = {"horizon": horizon, "dial": dial, "gauge": gauge, "spoken": spoken, "ink": ink, "prism": prism,
         "stars": stars, "lantern": lantern, "marquee": marquee, "probe": probe}
