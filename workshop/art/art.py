# /// script
# requires-python = ">=3.11"
# dependencies = ["fonttools", "uharfbuzz", "playwright"]
# ///
"""Workshop and README art for Butter Smooth Frames ("butter") and Light as Lightning ("light").

  uv run art.py butter [--only chart] [--svg-only]
  uv run art.py light --out ~/Projects/coding/pz-luajit/packaging/workshop/art [--only chart]

Writes animated SVG masters, then GIF + PNG (Steam) and WebP (web) through the installed Chrome and ffmpeg.
The chart reads DIR/chart.json; "placeholder": true stamps it as sample data, a null value prints TBD.
All motion is CSS, so it plays in <img>; with "reduce motion" on, the finished picture is shown.
"""
import argparse, json, math, random, subprocess, tempfile
from functools import cache
from html import escape
from pathlib import Path

import uharfbuzz as hb
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

HERE = Path(__file__).resolve().parent
W, FPS, LOOP = 1272, 12.5, 5.76          # 1272 = twice the width of a Steam description; LOOP = 72 frames
BG, PANEL, LINE = "#0f1115", "#14161b", "#2a2e37"
INK, INK2, MUTED = "#f5f3ec", "#b9bcc4", "#8a8f99"
YEL, YEL_HI, YEL_LO, NAVY, RED = "#ffd23f", "#fff0a8", "#e09a12", "#1b2a66", "#d3122e"
SERIES = {2: ["#7d828c", "#c98a00"], 3: ["#7d828c", "#3987e5", "#c98a00"]}  # context gray, rival, ours


# ---- building blocks -------------------------------------------------------------------------------------------
@cache
def font(name):
    path = HERE / "fonts" / f"{name}.ttf"
    tt = TTFont(path)
    return tt, tt.getGlyphSet(), hb.Font(hb.Face(hb.Blob.from_file_path(str(path))))


def text(s, size, x, y, fill=INK, face="BlackOpsOne", anchor="start", fit=None, extra=""):
    """Text as an outline, so the viewer needs no font. fit: scale to this width instead of size. Returns (svg, width)."""
    tt, glyphs, hbf = font(face)
    buf = hb.Buffer()
    buf.add_str(s)
    buf.guess_segment_properties()
    hb.shape(hbf, buf)
    adv = sum(p.x_advance for p in buf.glyph_positions)
    k = fit / adv if fit else size / tt["head"].unitsPerEm
    width = adv * k
    x -= {"start": 0, "middle": width / 2, "end": width}[anchor]
    pen, cx = SVGPathPen(glyphs, ntos=lambda v: f"{v:.1f}".rstrip("0").rstrip(".")), 0
    for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
        t = (k, 0, 0, -k, x + (cx + pos.x_offset) * k, y - pos.y_offset * k)
        glyphs[tt.getGlyphName(info.codepoint)].draw(TransformPen(pen, t))
        cx += pos.x_advance
    return f'<path d="{pen.getCommands()}" fill="{fill}" {extra}/>', width


class Doc:
    def __init__(self, w, h, title, loop=LOOP):
        self.w, self.h, self.title, self.loop, self.css, self.body = w, h, title, loop, [], []

    def add(self, *parts):
        self.body += parts

    def anim(self, frames, dur=None, ease="linear"):
        """frames: {percent: css}. Returns the attribute for an element, whose own look is the finished state."""
        n = f"a{len(self.css)}"
        steps = "".join(f"{p:g}%{{{c}}}" for p, c in frames.items())
        self.css.append(f"@keyframes {n}{{{steps}}}.{n}{{animation:{n} {dur or self.loop}s {ease} infinite}}")
        return f'class="{n}"'

    def svg(self):
        return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {self.w} {self.h}" width="{self.w}" '
                f'height="{self.h}" role="img"><title>{escape(self.title)}</title><style>{"".join(self.css)}'
                f'@media(prefers-reduced-motion:reduce){{*{{animation:none!important}}}}</style>'
                + "".join(self.body) + "</svg>\n")


def poly(pts, close=True):
    return "M" + "L".join(f"{x:.1f} {y:.1f}" for x, y in pts) + ("Z" if close else "")


# ---- butter props ----------------------------------------------------------------------------------------------
MOD = 8  # gear module: pitch radius = teeth * MOD / 2


def gear(teeth, holes, phase, fill="#c9ced8"):
    r = teeth * MOD / 2
    ro, ri, step = r + MOD * .9, r - MOD * 1.1, math.tau / teeth
    pts = [(rad * math.cos(phase + step * (i + f)), rad * math.sin(phase + step * (i + f)))
           for i in range(teeth) for f, rad in ((-.27, ri), (-.13, ro), (.13, ro), (.27, ri))]
    circ = lambda x, y, q: f"M{x - q:.1f} {y:.1f}a{q:.1f} {q:.1f} 0 1 0 {2 * q:.1f} 0a{q:.1f} {q:.1f} 0 1 0 {-2 * q:.1f} 0Z"
    d = [poly(pts), circ(0, 0, r * .17)]
    d += [circ(r * .56 * math.cos(math.tau * i / holes), r * .56 * math.sin(math.tau * i / holes), r * (.2 if holes > 3 else .25))
          for i in range(holes)]
    return f'<path d="{"".join(d)}" fill="{fill}" fill-rule="evenodd"/>'


def gears(doc, cx, cy):
    """Three meshing gears. Every one moves 16 teeth a loop: stuttering until the oil lands, then smoothly."""
    out, train = [], [(24, 6, cx, cy, 0.0, 1)]
    for teeth, holes, deg in ((16, 4, 140), (12, 3, 215)):
        th, dist = math.radians(deg), (24 + teeth) * MOD / 2
        p1 = th / (math.tau / 24) % 1                        # where the big gear's tooth sits at the contact point
        phase = th + math.pi - (.5 - p1) * math.tau / teeth  # so that a tooth meets a gap
        train.append((teeth, holes, cx + dist * math.cos(th), cy + dist * math.sin(th), phase, -1))
    for teeth, holes, x, y, phase, sgn in train:
        a = lambda n: f"transform:rotate({sgn * n * 360 / teeth:.3f}deg)"
        spin = doc.anim({0: a(0), 5: a(0), 7: a(1.3), 13: a(1.3), 15: a(1.9), 22: a(1.9), 24: a(3.2), 31: a(3.2), 100: a(16)})
        out.append(f'<g transform="translate({x:.1f} {y:.1f})"><g {spin}>{gear(teeth, holes, phase)}</g></g>')
    return "".join(out)


def can(x, y, scale=1.0, tilt=8):
    """The WD-40 can, drawn from scratch. Local origin: middle of the can's bottom."""
    t1, _ = text("WD-40", 0, 0, -194, "#12308f", anchor="middle", fit=96)
    t2, _ = text("STOPS SQUEAKS", 15, 0, -104, INK, "Barlow", "middle")
    t3, _ = text("AND STUTTERS", 15, 0, -84, INK, "Barlow", "middle")
    return (f'<g transform="translate({x} {y}) rotate({tilt}) scale({scale})">'
            '<path d="M-22-292L-168-262" stroke="#ff4b55" stroke-width="5" stroke-linecap="round"/>'
            '<path d="M-40-262Q-44-306-6-310L30-310Q42-306 40-262Z" fill="#e8323f"/>'
            '<path d="M-40-262Q-44-306-6-310L4-310Q-22-300-20-262Z" fill="#ff6a70"/>'
            '<path d="M-36-264H36L56-240H-56Z" fill="#aab0bb"/>'
            '<path d="M-56-240H56V-8Q56 0 48 0H-48Q-56 0-56-8Z" fill="#1c3aa8"/>'
            '<path d="M-56-240H-34V0H-48Q-56 0-56-8Z" fill="#3558d6"/><path d="M34-240H56V-8Q56 0 48 0H34Z" fill="#13277a"/>'
            '<path d="M-56-236H56V-176Q0-140-56-176Z" fill="#ffdf1f"/>' + t1 +
            '<path d="M-56-140H56V-126H-56Z" fill="#e8323f"/>' + t2 + t3 +
            '<path d="M-56-12H56V-8Q56 0 48 0H-48Q-56 0-56-8Z" fill="#8a909c"/></g>')


def pat(x, y):
    """A pat of butter in its own puddle."""
    return (f'<g transform="translate({x} {y})">'
            f'<path d="M-84 14C-96-8-58-26-20-24C30-40 92-26 92-2C98 16 62 20 58 32C50 46 26 34 6 32C-24 40-74 36-84 14Z" fill="{YEL_LO}"/>'
            f'<path d="M-80 8C-90-12-56-28-20-28C30-42 88-28 88-6C92 10 58 14 54 24C46 36 24 28 6 26C-24 34-70 28-80 8Z" fill="{YEL}"/>'
            f'<path d="M-46-34L10-50L56-32L56-6L-2 12L-46-8Z" fill="#f0ab1e"/><path d="M-46-34L-2-16V12L-46-8Z" fill="#ffc52e"/>'
            f'<path d="M-46-34L10-50L56-32L-2-16Z" fill="{YEL_HI}"/></g>')


def drips(doc, spots, y, color=YEL, start=0):
    """Rounded runs (x, width, length) hanging from y that grow in, stay, and draw back at the end of the loop."""
    out = []
    for i, (x, w, h) in enumerate(spots):
        up, down, s = f"transform:translateY(-{h + w}px)", "transform:translateY(0)", start + i * 3
        a = doc.anim({0: up, s: up, s + 30: down, 92: down, 100: up}, ease="ease-in-out")
        out.append(f'<svg x="{x - w:.1f}" y="{y}" width="{2 * w}" height="{h + w}" overflow="hidden"><g {a}>'
                   f'<path d="M{w / 2}-60H{w * 1.5}V{h}a{w / 2} {w / 2} 0 0 1-{w} 0Z" fill="{color}"/></g></svg>')
    return "".join(out)


def knife():
    """Butter knife, tip at the origin, handle up and to the right."""
    return ('<g transform="rotate(-62)"><path d="M-4 0C-4-16 10-20 30-20H150V16H20C6 16-4 12-4 0Z" fill="#d7dbe3"/>'
            '<path d="M-4 0C-4 12 6 16 20 16H150V6H16Q2 6-4 0Z" fill="#9aa1ae"/>'
            '<path d="M150-12H168V10H150Z" fill="#7d828c"/><rect x="166" y="-18" width="128" height="34" rx="15" fill="#6a3d22"/>'
            '<rect x="176" y="-13" width="106" height="8" rx="4" fill="#8c5733"/></g>')


# ---- lightning props -------------------------------------------------------------------------------------------
BOLT = [(151, 18), (62, 143), (122, 143), (100, 239), (197, 104), (135, 104)]  # the shape of the first preview.png


def bolt(doc, x, y, s, arcs=3, seed=4, fill=YEL):
    """A solid geometric bolt with electricity running over its edges. x, y: top left of a 256-unit box, scaled by s."""
    rnd, edge = random.Random(seed), []
    for (ax, ay), (bx, by) in zip(BOLT, BOLT[1:] + BOLT[:1]):
        n = max(2, round(math.dist((ax, ay), (bx, by)) / 13))
        edge += [(ax + (bx - ax) * i / n, ay + (by - ay) * i / n) for i in range(n)]
    out = [f'<g transform="translate({x} {y}) scale({s})">', f'<path d="{poly(BOLT)}" fill="{fill}"/>',
           '<path d="M151 18L62 143H78L144 49Z" fill="#fff" fill-opacity=".35"/>']
    for v in range(arcs):                                    # each variant is one jagged outline; they take turns
        d = poly([(px + rnd.uniform(-8, 8), py + rnd.uniform(-8, 8)) for px, py in edge])
        on = {100 * k / arcs: f"opacity:{int(k % arcs == v)}" for k in range(arcs + 1)}
        flick = doc.anim(on, .48, "steps(1,end)")
        run = doc.anim({0: "stroke-dashoffset:0", 100: "stroke-dashoffset:-100"}, doc.loop / 2)
        still = "" if v == 0 else ' style="opacity:0"'
        for width, col, op in ((9, "#59c8ff", .35), (3, "#e9fbff", 1)):
            out.append(f'<g {flick}{still}><path {run} d="{d}" pathLength="100" fill="none" stroke="{col}" stroke-opacity="{op}" '
                       f'stroke-width="{width}" stroke-linejoin="round" stroke-linecap="round" stroke-dasharray="15 18.3333"/></g>')
    return "".join(out) + "</g>"


def crate(w, h, label):
    t, _ = text(label, 30, 0, 11, "#2b1a0d", anchor="middle")
    x, y = w / 2, h / 2
    return (f'<rect x="{-x}" y="{-y}" width="{w}" height="{h}" rx="3" fill="#a8743f"/>'
            f'<path d="M{-x} {12 - y}H{x}M{-x} {y - 12}H{x}M{14 - x} {-y}V{y}M{x - 14} {-y}V{y}" stroke="#7a4f27" stroke-width="5"/>' + t)


# ---- pieces ----------------------------------------------------------------------------------------------------
def butter_header(_):
    doc = Doc(W, 590, "Butter Smooth Frames. Does the bare minimum to give you the absolute maximum.")
    doc.add(f'<rect width="{W}" height="590" fill="{BG}"/>')
    b, _ = text("BUTTER", 0, 48, 236, YEL, fit=744)
    s, _ = text("SMOOTH FRAMES", 0, 48, 334, INK, fit=744)
    t1, w1 = text("DOES THE BARE MINIMUM TO GIVE YOU THE ", 33, 50, 388, INK2, "Barlow")
    t2, w2 = text("ABSOLUTE MAXIMUM", 33, 50 + w1, 388, YEL, "Barlow")
    assert w1 + w2 <= 744, w1 + w2
    doc.add(gears(doc, 1000, 232), can(1158, 402))
    for start in (8, 17, 26):                                # oil drops from the straw onto the big gear
        hide, fall = "transform:translateY(0);opacity:0", "transform:translateY(44px);opacity:"
        a = doc.anim({0: hide, start: hide, start + 1: "transform:translateY(0);opacity:1", start + 6: fall + "1", start + 7: fall + "0", 100: fall + "0"}, ease="ease-in")
        doc.add(f'<g transform="translate(1024 126)"><path {a} opacity="0" d="M0-12C6-2 9 2 9 7a9 9 0 0 1-18 0C-9 2-6-2 0-12Z" fill="#e9b44c"/></g>')
    doc.add(b, drips(doc, [(98, 26, 34), (356, 20, 24), (572, 24, 40)], 232, start=30), s, t1, t2, pat(170, 78))
    # frame times: spikes, then the knife spreads butter over them
    rnd, x, pts = random.Random(42), 48, []
    while x < 1224:
        pts.append((x, 532 - (rnd.uniform(56, 82) if len(pts) % 7 == 3 else rnd.uniform(0, 20))))
        x += 14
    pts.append((1224, 526))
    doc.add(f'<path d="{poly(pts, False)}" fill="none" stroke="{MUTED}" stroke-width="4" stroke-linejoin="round"/>')
    top = "".join(f"S{x + 58} {444 + (5 if i % 2 else -5)} {x + 98} {446 + (4 if i % 2 else -3)}" for i, x in enumerate(range(48, 1224, 98)))
    none, full = "clip-path:inset(0 100% 0 0);opacity:", "clip-path:inset(0 0 0 0);opacity:"
    wipe = doc.anim({0: none + "1", 36: none + "1", 74: full + "1", 94: full + "1", 99: full + "0", 100: none + "0"})
    label, _ = text("SMOOTH", 46, 1204, 508, "#7a4d00", anchor="end")
    doc.add(f'<g {wipe}><path d="M48 450{top}V536Q1224 546 1214 546H58Q48 546 48 536Z" fill="{YEL}"/>'
            f'<path d="M48 528H1224V536Q1224 546 1214 546H58Q48 546 48 536Z" fill="{YEL_LO}"/>'
            f'<path d="M80 466H420M450 466H510M700 464H960" stroke="{YEL_HI}" stroke-width="7" stroke-linecap="round"/>{label}</g>')
    at = lambda px, o: f"transform:translateX({px}px);opacity:{o}"
    slide = doc.anim({0: at(0, 0), 31: at(0, 0), 34: at(0, 1), 36: at(0, 1), 74: at(1176, 1), 79: at(1240, 0), 100: at(1240, 0)})
    doc.add(f'<g transform="translate(48 512)"><g {slide} opacity="0">{knife()}</g></g>')
    return doc


def light_header(_):
    doc = Doc(W, 590, "Light as Lightning. Your mod list: heavy. Your game: light.")
    doc.add(f'<rect width="{W}" height="590" fill="{BG}"/>')
    a, _ = text("LIGHT AS", 0, 48, 190, INK, fit=600)
    b, _ = text("LIGHTNING", 0, 48, 330, YEL, fit=744)
    t1, w1 = text("YOUR MOD LIST: HEAVY. ", 34, 50, 388, INK2, "Barlow")
    t2, _ = text("YOUR GAME: LIGHT.", 34, 50 + w1, 388, YEL, "Barlow")
    hit = 40                                                 # percent of the loop at which the bolt lands
    o = lambda v: f"opacity:{v}"
    glow = doc.anim({0: o(0), hit: o(0), hit + 3: o(.55), hit + 14: o(.16), 90: o(.16), 97: o(0), 100: o(0)})
    doc.add('<defs><radialGradient id="g"><stop offset="0" stop-color="#59c8ff"/><stop offset="1" stop-color="#59c8ff" stop-opacity="0"/></radialGradient></defs>'
            f'<ellipse {glow} opacity=".16" cx="1010" cy="200" rx="250" ry="250" fill="url(#g)"/>')
    p = lambda y, v: f"transform:translateY({y}px);opacity:{v}"
    drop = doc.anim({0: p(-420, 1), hit - 6: p(-420, 1), hit: p(0, 1), 93: p(0, 1), 98: p(0, 0), 99: p(-420, 0), 100: p(-420, 1)})
    doc.add(a, b, t1, t2, f"<g {drop}>{bolt(doc, 806, -10, 1.5)}</g>")
    # a line that sags under the crates until the bolt lands, then snaps flat (never exactly 0: that would not be drawn)
    q = lambda v: f"transform:scaleY({v})"
    sag = doc.anim({0: q(1), hit: q(1), hit + 4: q(-.25), hit + 8: q(.1), hit + 12: q(.04), 92: q(.04), 98: q(1), 100: q(1)}, ease="ease-out")
    doc.add(f'<g transform="translate(0 492)"><path {sag} style="{q(.04)}" d="M48 0H560C760 0 780 62 910 62H1130C1190 62 1200 0 1224 0" fill="none" stroke="{MUTED}" stroke-width="6" vector-effect="non-scaling-stroke"/></g>')
    rnd, d = random.Random(3), lambda v: f"stroke-dashoffset:{v}"
    zig = [(48, 492)] + [(x, 492 + rnd.uniform(-9, 9)) for x in range(62, 1212, 14)] + [(1224, 492)]
    run = doc.anim({0: d(12), hit + 12: d(12), 90: d(-100), 100: d(-100)})
    doc.add(f'<path {run} d="{poly(zig, False)}" pathLength="100" stroke-dasharray="10 200" stroke-dashoffset="12" fill="none" stroke="#bfefff" stroke-width="4" stroke-linejoin="round"/>')
    for i, (x, y) in enumerate([(970, 445), (1074, 445), (1022, 355)]):
        lift, tilt = -34 - 16 * i, (-3, 4, -2)[i]
        f = lambda dy, r=0: f"transform:translateY({dy}px) rotate({r}deg)"
        a = doc.anim({0: f(62), hit: f(62), hit + 10: f(lift - 14, tilt), hit + 22: f(lift + 4, tilt), hit + 36: f(lift - 6, tilt), 90: f(lift, tilt), 98: f(62), 100: f(62)}, ease="ease-in-out")
        doc.add(f'<g transform="translate({x} {y})"><g {a} style="{f(lift, tilt)}">{crate(100, 86, "MOD")}</g></g>')
    return doc


def butter_icon(_):
    doc = Doc(512, 512, "I can't believe it's Butter! 42% more butter.")
    doc.add('<defs><radialGradient id="g" cx=".5" cy=".42" r=".75"><stop offset="0" stop-color="#fffdf0"/><stop offset=".45" stop-color="#fff3b0"/>'
            '<stop offset=".7" stop-color="#ffd23f"/><stop offset="1" stop-color="#e09a12"/></radialGradient></defs><rect width="512" height="512" fill="url(#g)"/>')
    l1, _ = text("I can't believe", 0, 256, 96, NAVY, "Kaushan", "middle", fit=372)
    l2, w2 = text("it's ", 76, 124, 180, NAVY, "Kaushan")
    l3, w3 = text("not", 76, 124 + w2, 180, NAVY, "Kaushan")
    big, _ = text("Butter!", 0, 250, 326, NAVY, "Kaushan", "middle", fit=440)
    x0, x1 = 124 + w2 - 6, 124 + w2 + w3 + 14
    clip = lambda right, left: f"clip-path:inset(0 {right}% 0 {left}%)"
    at = lambda px, o: f"transform:translateX({px:.0f}px);opacity:{o}"
    wipe = doc.anim({0: clip(100, 0), 14: clip(100, 0), 28: clip(0, 0), 94: clip(0, 0), 100: clip(0, 100)})
    slide = doc.anim({0: at(x0 - x1, 0), 10: at(x0 - x1, 0), 14: at(x0 - x1, 1), 28: at(0, 1), 94: at(0, 1), 100: at(30, 0)})
    # a knife smears butter over "not": uneven edges, so that it reads as a smear
    rnd, n = random.Random(8), 7
    xs = [x0 + (x1 - x0) * i / n for i in range(n + 1)]
    edge = lambda y, amp: [(x, y + rnd.uniform(-amp, amp)) for x in xs]
    curve = lambda pts: "".join(f"Q{ax:.0f} {ay:.0f} {(ax + bx) / 2:.0f} {(ay + by) / 2:.0f}" for (ax, ay), (bx, by) in zip(pts, pts[1:]))
    up, lo = edge(147, 6), edge(174, 7)[::-1]
    smear = lambda dy, c: f'<path transform="translate(0 {dy})" d="M{x0 - 10:.0f} 160{curve(up)}L{x1:.0f} 160{curve(lo)}Z" fill="{c}"/>'
    doc.add(f'<g transform="rotate(-7 256 200)">{l1}{l2}{l3}{big}<g {wipe}>{smear(5, YEL_LO)}{smear(0, YEL)}'
            f'<path d="M{x0 + 14:.0f} 156H{x1 - 44:.0f}M{x0 + 34:.0f} 166H{x1 - 20:.0f}" stroke="{YEL_HI}" stroke-width="4" stroke-linecap="round"/></g>'
            f'<g {slide}><g transform="translate({x1:.0f} 162) scale(.5) rotate(62)">{knife()}</g></g></g>')
    # zombie fingers over the edge of the red band
    t = lambda v: f"transform:translateY({v}px)"
    up = doc.anim({0: t(80), 40: t(80), 50: t(0), 88: t(0), 97: t(80), 100: t(80)}, ease="ease-out")
    fingers = "".join(f'<rect x="{352 + i * 34}" y="{338 + dy}" width="30" height="110" rx="15" fill="#7d9a58"/><rect x="{359 + i * 34}" y="{345 + dy}" width="16" height="19" rx="7" fill="#d8d3a8"/>'
                      f'<path d="M{357 + i * 34} {378 + dy}h20" stroke="#5a7340" stroke-width="4" stroke-linecap="round"/>' for i, dy in enumerate((14, 0, 3, 18)))
    band, _ = text("42% MORE BUTTER!", 0, 256, 488, "#fff", "Barlow", "middle", fit=448)
    doc.add(f"<g {up}>{fingers}</g>", f'<path d="M0 420Q256 414 512 396V512H0Z" fill="{RED}"/>', band)
    return doc


def light_icon(_):
    doc = Doc(512, 512, "I can't believe it's not Kahlua! 0% Kahlua, 100% LuaJIT.")
    doc.add('<defs><radialGradient id="g" cx=".5" cy=".42" r=".75"><stop offset="0" stop-color="#2b4a9e"/><stop offset=".6" stop-color="#15224f"/>'
            '<stop offset="1" stop-color="#0b1024"/></radialGradient></defs><rect width="512" height="512" fill="url(#g)"/>',
            bolt(doc, -10, -26, 2.02, fill=YEL))
    k = 'stroke="#0b1024" stroke-width="16" stroke-linejoin="round" paint-order="stroke"'
    l1, _ = text("I can't believe", 0, 256, 96, "#fff", "Kaushan", "middle", fit=372, extra=k)
    l2, _ = text("it's not", 76, 256, 180, "#fff", "Kaushan", "middle", extra=k)
    big, _ = text("Kahlua!", 0, 250, 326, "#fff", "Kaushan", "middle", fit=432, extra=k)
    band, _ = text("0% KAHLUA. 100% LUAJIT.", 0, 256, 484, "#0b1024", "Barlow", "middle", fit=460)
    doc.add(f'<g transform="rotate(-7 256 200)">{l1}{l2}{big}</g>', f'<path d="M0 420Q256 414 512 396V512H0Z" fill="{YEL}"/>', band)
    return doc


def heading(mod, title):
    doc = Doc(W, 112, title, 2.88)
    t, w = text(title.upper(), 52, 136, 72, INK)
    doc.add(f'<rect width="{W}" height="112" fill="{BG}"/>', t)
    if mod == "butter":
        a = doc.anim({0: "transform:rotate(0deg)", 100: "transform:rotate(60deg)"})
        doc.add(f'<g transform="translate(66 54) scale(.4)"><g {a}>{gear(24, 6, 0, YEL)}</g></g>',
                f'<path d="M136 86H{136 + w:.0f}a5 5 0 0 1 0 10H136a5 5 0 0 1 0-10Z" fill="{YEL}"/>',
                drips(doc, [(136 + w * .22, 12, 6), (136 + w * .7, 10, 4)], 92))
    else:
        x1, n, rnd = 136 + w, max(8, int(w / 12)), random.Random(title)
        zig = [(136, 93)] + [(136 + w * i / n, 93 + rnd.uniform(-7, 7)) for i in range(1, n)] + [(x1, 93)]
        a = doc.anim({0: "stroke-dashoffset:20", 70: "stroke-dashoffset:-100", 100: "stroke-dashoffset:-100"})
        doc.add(bolt(doc, 8, -4, .46), f'<path d="M136 93H{x1:.0f}" stroke="{YEL}" stroke-width="6" stroke-linecap="round"/>',
                f'<path {a} d="{poly(zig, False)}" pathLength="100" stroke-dasharray="18 200" stroke-dashoffset="20" fill="none" stroke="#bfefff" stroke-width="4" stroke-linejoin="round"/>')
    return doc


def delta(kind, row):
    """How the last series compares with the first."""
    a, b = row["values"][0], row["values"][-1]
    if not a or not b:
        return ""
    if kind == "times":
        f = b / a if row.get("higher") else a / b
        return f"{f:.0f}x" if f >= 10 else f"{f:.1f}x"
    return f"{(b - a) / a * 100:+.0f}%"


def chart(out):
    d = json.loads((out / "chart.json").read_text())
    n, rows = len(d["series"]), d["rows"]
    for r in rows:
        assert len(r["values"]) == n, f'{r["label"]}: {len(r["values"])} values for {n} series'
    colors, bar, gap = SERIES[n], 20, 5
    rh = n * (bar + gap) - gap + 34
    top, x0, x1 = 232, 420, 1000                             # bars run from x0 to at most x1; values follow them
    h = top + rh * len(rows) + 62
    doc = Doc(W, h, f'{" ".join(d["title"])} {d["subtitle"]}')
    t1, w1 = text(d["title"][0], 56, 48, 84, INK)
    doc.add(f'<rect width="{W}" height="{h}" fill="{PANEL}"/>', t1, text(d["title"][1], 56, 48 + w1 + 22, 84, YEL)[0],
            text(d["subtitle"], 30, 50, 128, INK2, "Barlow")[0])
    x = 50
    for s, c in zip(d["series"], colors):
        t, w = text(s, 28, x + 30, 185, INK, "Barlow")
        doc.add(f'<rect x="{x:.0f}" y="165" width="20" height="20" rx="4" fill="{c}"/>', t)
        x += w + 66
    o = lambda v: f"opacity:{v}"
    for i, r in enumerate(rows):
        y, peak = top + i * rh, max((v for v in r["values"] if v), default=1)
        mid, sub = y + (n * (bar + gap) - gap) / 2, r.get("metric")
        doc.add(f'<path d="M48 {y - 17}H1224" stroke="{LINE}" stroke-width="2"/>',
                text(r["label"], 32, 50, mid + (0 if sub else 10), INK, "Barlow")[0])
        if sub:
            doc.add(text(sub, 23, 50, mid + 27, MUTED, "Barlow")[0])
        for j, v in enumerate(r["values"]):
            by, start = y + j * (bar + gap), 4 + i * 5 + j * 2
            if v is None:
                doc.add(text("TBD", 25, x0 + 10, by + 19, MUTED, "Barlow")[0])
                continue
            bw, label = max(4, (x1 - x0) * v / peak), f'{v:,} {r["unit"]}'
            none, full = "clip-path:inset(0 100% 0 0)", "clip-path:inset(0 0 0 0)"
            grow = doc.anim({0: none, start: none, start + 12: full, 100: full}, ease="ease-out")
            show = doc.anim({0: o(0), start + 9: o(0), start + 13: o(1), 100: o(1)})
            q = min(4, bw / 2)
            doc.add(f'<path {grow} d="M{x0} {by}h{bw - q:.1f}a{q} {q} 0 0 1 {q} {q}v{bar - 2 * q}a{q} {q} 0 0 1-{q} {q}H{x0}Z" fill="{colors[j]}">'
                    f'<title>{escape(d["series"][j])}: {label}</title></path>',
                    f'<g {show}>{text(label, 25, x0 + bw + 10, by + 19, INK if j == n - 1 else INK2, "Barlow")[0]}</g>')
        show = doc.anim({0: o(0), 18 + i * 5: o(0), 23 + i * 5: o(1), 100: o(1)})
        doc.add(f'<g {show}>{text(delta(d["delta"], r), 44, 1224, mid + 16, INK, anchor="end")[0]}</g>')
    doc.add(f'<path d="M48 {h - 79}H1224" stroke="{LINE}" stroke-width="2"/>',
            text(d["footnote"] + " Each row has its own scale.", 24, 50, h - 34, MUTED, "Barlow")[0])
    if d.get("placeholder"):
        t, w = text("SAMPLE DATA, NOT MEASURED", 28, 16, 32, "#fff", "Barlow")
        doc.add(f'<g transform="translate({1224 - w - 32:.0f} 150)"><rect width="{w + 32:.0f}" height="46" rx="4" fill="{RED}"/>{t}</g>')
    return doc


HEADINGS = {
    "butter": ["What does it cover?", "How does it compare?", "Does it speed up other mods?", "Read this first", "Optional switches",
               "Why bother?", "What's next?", "For mod authors", "How do I install it?"],
    "light": ["What is it?", "What can you expect?", "How fast is it?", "How do you install it?", "How do you remove it?",
              "Found a problem?", "Was AI used?"],
}


def pieces(mod):
    yield "header", {"butter": butter_header, "light": light_header}[mod]
    yield "icon", {"butter": butter_icon, "light": light_icon}[mod]
    yield "chart", chart
    for t in HEADINGS[mod]:
        slug = "".join(c if c.isalnum() else "-" for c in t.lower().replace("'", "")).strip("-")
        yield f"heading-{slug}", lambda _, t=t: heading(mod, t)


# ---- export ----------------------------------------------------------------------------------------------------
def export(page, doc, base):
    """Step the CSS clock frame by frame, so the result does not depend on how fast this machine draws."""
    page.set_viewport_size({"width": doc.w, "height": doc.h})
    page.emulate_media(reduced_motion="reduce")
    page.set_content(f"<style>body{{margin:0}}svg{{display:block}}</style>{doc.svg()}")
    page.screenshot(path=f"{base}.png")
    page.emulate_media(reduced_motion="no-preference")
    with tempfile.TemporaryDirectory() as tmp:
        for i in range(round(doc.loop * FPS)):
            page.evaluate("t=>document.getAnimations().forEach(a=>{a.pause();a.currentTime=t})", i * 1000 / FPS + .01)
            page.screenshot(path=f"{tmp}/{i:03}.png")
        ff = ["ffmpeg", "-v", "error", "-y", "-framerate", str(FPS), "-i", f"{tmp}/%03d.png"]
        subprocess.run(ff + ["-vf", "split[a][b];[a]palettegen=stats_mode=full[p];[b][p]paletteuse=dither=none:diff_mode=rectangle", "-loop", "0", f"{base}.gif"], check=True)
        subprocess.run(ff + ["-c:v", "libwebp_anim", "-quality", "82", "-loop", "0", f"{base}.webp"], check=True)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("mod", choices=HEADINGS)
    ap.add_argument("--out", type=Path, help="default: the folder named after the mod, next to this script")
    ap.add_argument("--only", default="", help="only pieces whose name starts with this")
    ap.add_argument("--svg-only", action="store_true")
    a = ap.parse_args()
    out = a.out or HERE / a.mod
    docs = [(name, make(out)) for name, make in pieces(a.mod) if name.startswith(a.only)]
    for name, doc in docs:
        (out / f"{name}.svg").write_text(doc.svg())
    if a.svg_only:
        return
    from playwright.sync_api import sync_playwright
    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome")
        for name, doc in docs:
            export(browser.new_page(), doc, out / name)
            print(name, *(f"{(out / f'{name}.{e}').stat().st_size // 1024}K {e}" for e in ("svg", "gif", "webp", "png")))
        browser.close()


if __name__ == "__main__":
    main()
