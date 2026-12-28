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


def text(s, size, x, y, fill=INK, face="BlackOpsOne", anchor="start", fit=None, extra="", track=0):
    """Text as an outline, so the viewer needs no font. fit: scale to this width instead of size. Returns (svg, width)."""
    tt, glyphs, hbf = font(face)
    buf = hb.Buffer()
    buf.add_str(s)
    buf.guess_segment_properties()
    hb.shape(hbf, buf)
    adv = sum(p.x_advance for p in buf.glyph_positions)
    k = fit / adv if fit else size / tt["head"].unitsPerEm
    width = adv * k + track * len(buf.glyph_infos)
    x -= {"start": 0, "middle": width / 2, "end": width}[anchor]
    pen, cx = SVGPathPen(glyphs, ntos=lambda v: f"{v:.1f}".rstrip("0").rstrip(".")), 0
    for info, pos in zip(buf.glyph_infos, buf.glyph_positions):
        t = (k, 0, 0, -k, x + (cx + pos.x_offset) * k, y - pos.y_offset * k)
        glyphs[tt.getGlyphName(info.codepoint)].draw(TransformPen(pen, t))
        cx += pos.x_advance + (track / k if track else 0)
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


def drips(doc, spots, y, color=YEL):
    """Rounded runs (x, width, length) hanging from y that grow in, stay, and draw back at the end of the loop."""
    out = []
    for i, (x, w, h) in enumerate(spots):
        up, down, s = f"transform:translateY(-{h + w}px)", "transform:translateY(0)", i * 3
        a = doc.anim({0: up, s: up, s + 30: down, 92: down, 100: up}, ease="ease-in-out")
        out.append(f'<svg x="{x - w:.1f}" y="{y}" width="{2 * w}" height="{h + w}" overflow="hidden"><g {a}>'
                   f'<path d="M{w / 2}-60H{w * 1.5}V{h}a{w / 2} {w / 2} 0 0 1-{w} 0Z" fill="{color}"/></g></svg>')
    return "".join(out)


def knife():
    """Butter knife, tip at the origin, handle along +x, the belly of the blade downwards."""
    return ('<path d="M1-2C3-14 16-17 36-16H158V8H98C84 8 80 19 58 19C30 20 3 12 1-2Z" fill="#b3c3cc"/>'
            '<path d="M1-2C3 12 30 20 58 19C80 19 84 8 98 8H158V4H95C82 5 76 14 57 14C32 15 8 9 1-2Z" fill="#d6dfe6"/>'
            '<path d="M5 6C16 17 36 20 58 19C80 19 84 8 98 8H158" fill="none" stroke="#7f868d" stroke-width="2.5"/>'
            '<path d="M158-16H249C267-16 267 8 249 8H158Z" fill="#274d70"/><path d="M158 1H261Q259 8 249 8H158Z" fill="#1f405d"/>'
            '<circle cx="167" cy="-9" r="3.5" fill="#b3c3cc"/><circle cx="177" cy="0" r="3.5" fill="#b3c3cc"/>')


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
    doc = Doc(W, 590, "Butter Smooth Frames. Does the bare minimum to give you the absolute maximum.", 10.0)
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
    doc.add(b, s, t1, t2, pat(170, 78))
    # frame times scroll like a monitor: spikes, until the knife spreads butter under them and they sink and smooth out.
    # One connected line: each frame is its own path, blending smooth into spiky just ahead of the knife.
    rnd = random.Random(42)
    base = [rnd.uniform(0, 20) for _ in range(42)]           # one period of 588 px; a loop scrolls two
    tall = [rnd.uniform(70, 82) for _ in range(6)]
    n, ramp = round(doc.loop * FPS), 60
    clamp = lambda v: min(1, max(0, v))

    def frame(f):
        t = 100 * f / n
        knife_x = 48 - ramp + ramp * clamp((t - 18) / 4) + 1176 * clamp((t - 22) / 48)
        back = clamp((t - 94) / 5)                           # the spikes grow back before the loop restarts
        shift, pts = 1176 * f / n, []
        for i in range(int(shift // 14), int(shift // 14) + 87):
            x = 48 + 14 * i - shift
            spiky = 475 - (tall[i % 42 // 7] if i % 7 == 3 else base[i % 42])
            calm = 490 + 4 * math.sin(math.tau * 14 * i / 196)
            w = max(back, clamp((x - knife_x) / ramp))
            pts.append((x, calm + (spiky - calm) * w))
        at = lambda x: next((x, ay + (by - ay) * (x - ax) / (bx - ax)) for (ax, ay), (bx, by) in zip(pts, pts[1:]) if ax <= x <= bx)
        cut = lambda left, right: [at(left), *(q for q in pts if left < q[0] < right), at(right)]
        front = min(1224, max(48, knife_x + ramp / 2))
        under = cut(48, front) if front > 48 else [at(48)] * 2
        butter = poly([(x, y + 6) for x, y in under] + [(front, 546), (48, 546)])
        return poly(cut(48, 1224), False), butter, front, (1 - back) * (front > 48)

    def play(css, rest):
        """One keyframe per frame; rest is the finished picture."""
        keys = {100 * f / n: css(*frame(f)) for f in range(n)}
        return doc.anim({**keys, 100: keys[0]}, ease="step-end")

    line, butter, _, _ = frame(int(n * .8))
    melt = play(lambda l, b, k, o: f"opacity:{o:.2f}", 1)
    spread = play(lambda l, b, k, o: f'd:path("{b}")', butter)
    strip = play(lambda l, b, k, o: f'd:path("M48 538H{k:.1f}V546H48Z")', None)
    shown = play(lambda l, b, k, o: f"clip-path:inset(0 {W - k:.1f}px 0 0) view-box", None)
    trace = play(lambda l, b, k, o: f'd:path("{l}")', line)
    label, _ = text("SMOOTH", 34, 1204, 540, "#7a4d00", anchor="end")
    doc.add(f'<g {melt}><path {spread} d="{butter}" fill="{YEL}"/><path {strip} d="M48 538H1224V546H48Z" fill="{YEL_LO}"/>'
            f'<g {shown}>{label}</g></g>',
            f'<path {trace} d="{line}" fill="none" stroke="{INK2}" stroke-width="4" stroke-linejoin="round"/>')
    at = lambda px, o: f"transform:translateX({px}px);opacity:{o}"
    slide = doc.anim({0: at(0, 0), 18: at(0, 0), 22: at(0, 1), 70: at(1176, 1), 76: at(1240, 0), 100: at(1240, 0)})
    doc.add(f'<g transform="translate(48 522)"><g {slide} opacity="0"><g transform="rotate(-28)">{knife()}</g></g></g>')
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
    """The tub lid: the words stand, the red strip unrolls, the claim smacks onto it, then a hand grabs the strip."""
    loop = 8.0
    doc = Doc(512, 512, "I can't believe it's not Butter! FREE FPS!", loop)
    doc.fps = 25
    at = lambda s: round(100 * s / loop, 3)          # seconds -> percent of the loop
    out = 7.7                                        # everything added goes again, so the loop starts clean
    move = lambda keys: {at(s): css for s, css in keys}
    doc.add('<defs><radialGradient id="g" cx=".5" cy=".42" r=".75"><stop offset="0" stop-color="#fffdf0"/><stop offset=".45" stop-color="#fff3b0"/>'
            '<stop offset=".7" stop-color="#ffd23f"/><stop offset="1" stop-color="#e09a12"/></radialGradient></defs>'
            '<rect x="-20" y="-20" width="552" height="552" fill="url(#g)"/>')
    # the whole lid jolts when the claim hits
    j = lambda x, y: f"transform:translate({x}px,{y}px)"
    jolt = doc.anim(move(((0, j(0, 0)), (2.19, j(0, 0)), (2.23, j(-9, 12)), (2.29, j(10, -7)), (2.35, j(-7, -4)), (2.41, j(5, 5)), (2.49, j(-3, -1)), (2.6, j(0, 0)), (8, j(0, 0)))))
    doc.add(f"<g {jolt}>")
    l1, _ = text("I can't believe", 0, 256, 96, NAVY, "Kaushan", "middle", fit=372)
    big, _ = text("Butter!", 0, 250, 326, NAVY, "Kaushan", "middle", fit=440)
    l2, _ = text("it's not", 76, 256, 180, NAVY, "Kaushan", "middle")
    doc.add(f'<g transform="rotate(-7 256 200)">{l1}{l2}{big}</g>')

    op = lambda v: f"opacity:{v}"
    fingers_at = [(352 + i * 34, dy) for i, dy in enumerate((14, 0, 3, 18))]
    nail, skin, shade = "#d8d3a8", "#7d9a58", "#5a7340"
    # behind the strip: the hand pops up
    t = lambda v: f"transform:translateY({v}px)"
    up = doc.anim(move(((0, t(200)), (3.25, t(200)), (3.55, t(-16)), (3.7, t(4)), (3.85, t(0)), (out, t(0)), (8, t(200)))), ease="ease-out")
    behind = "".join(f'<rect x="{x}" y="{322 + dy}" width="30" height="110" rx="15" fill="{skin}"/><rect x="{x + 7}" y="{329 + dy}" width="16" height="19" rx="7" fill="{nail}"/>'
                     f'<path d="M{x + 5} {362 + dy}h20" stroke="{shade}" stroke-width="4" stroke-linecap="round"/>' for x, dy in fingers_at)
    pop = doc.anim(move(((0, op(1)), (3.95, op(1)), (4.02, op(0)), (out, op(0)), (7.75, op(1)), (8, op(1)))))
    doc.add(f'<g {pop} style="opacity:0"><g {up}>{behind}</g></g>')

    # the strip: flat, then dented a little where the fingers hold it. It reaches past the lid on three sides,
    # so the jolt and the give never show yellow around it
    # the same commands in both, so the outline can move from one to the other
    flat = "M-30 392Q170 383 300 377C345 375 380 373 420 371C482 369 500 368 542 366V570H-30Z"
    dent = "M-30 392Q170 381 300 376C345 375 360 389 420 388C482 387 500 368 542 366V570H-30Z"
    wrinkles = "".join(f'<path d="{d}" stroke="#b30f28" stroke-width="3" fill="none" stroke-linecap="round"/>' for d in ("M346 390Q332 395 316 393", "M490 382Q500 390 511 391"))
    first, last, start, end = 1.0, 1.85, -30, 700          # seconds; where the edge is, then and when it has left
    steps = [first + (last - first) * i / 24 for i in range(25)]
    edge = lambda s: start + (end - start) * ((s - first) / (last - first)) ** 2.2
    clip = lambda x: f"clip-path:inset(0 {max(0, 100 - 100 * (x - start) / 572):.2f}% 0 0)"          # the strip is 572 wide from -30
    unroll = doc.anim(move(((0, clip(start)), *((s, clip(edge(s))) for s in steps), (8, clip(end)))))
    gone = doc.anim(move(((0, op(1)), (out, op(1)), (7.95, op(0)), (8, op(1)))))
    give = doc.anim(move(((0, t(0)), (2.2, t(0)), (2.26, t(16)), (2.4, t(-6)), (2.55, t(4)), (2.7, t(0)), (8, t(0)))))
    press = doc.anim(move(((0, f'd:path("{flat}")'), (3.95, f'd:path("{flat}")'), (4.15, f'd:path("{dent}")'), (out, f'd:path("{dent}")'), (7.96, f'd:path("{flat}")'), (8, f'd:path("{flat}")'))), ease="ease-out")
    folds = doc.anim(move(((0, op(0)), (3.95, op(0)), (4.15, op(1)), (out, op(1)), (7.96, op(0)), (8, op(0)))))
    band = f'<path {press} d="{dent}" fill="{RED}"/><g {folds}>{wrinkles}</g>'
    doc.add(f'<g {gone}><g {give}><g {unroll}>{band}</g></g></g>')
    # the unrolling edge is a page turning over: its lighter back curls up, with a soft shadow ahead of it
    r = lambda x, o: f"transform:translateX({x:.1f}px);opacity:{o}"
    run = doc.anim(move(((0, r(start, 0)), (first - 0.01, r(start, 0)), *((s, r(edge(s), 1)) for s in steps), (last + 0.02, r(end, 0)), (8, r(end, 0)))))
    doc.add('<defs><linearGradient id="pg" x1="0" y1="1" x2="1" y2="0"><stop offset="0" stop-color="#8f0a1f"/><stop offset=".6" stop-color="#c30f29"/><stop offset="1" stop-color="#ea3a50"/></linearGradient></defs>',
            f'<g {run} style="opacity:0"><path d="M0 385Q-96 440 -88 520Q-40 506 40 570H62Q30 455 0 385Z" fill="#3d0008" opacity=".16"/>'
            '<path d="M0 385Q-74 428 -74 500Q-28 492 34 570Q30 455 0 385Z" fill="url(#pg)"/>'
            '<path d="M0 385Q-74 428 -74 500Q-28 492 34 570" stroke="#f4667a" stroke-width="2.5" fill="none"/></g>')
    # the claim smacks on: flies in huge, squashes, bounces back
    s = lambda v, o=1: f"transform:scale({v});opacity:{o}"
    smack = doc.anim(move(((0, s(3.4, 0)), (1.99, s(3.4, 0)), (2.0, s(3.4, 0.2)), (2.2, s(0.82)), (2.34, s(1.17)), (2.48, s(0.94)), (2.62, s(1.04)), (2.74, s(1)), (out, s(1)), (7.95, s(1, 0)), (8, s(3.4, 0)))), ease="ease-in")
    burst = doc.anim(move(((0, s(0.3, 0)), (2.19, s(0.3, 0)), (2.22, s(0.8, 1)), (2.55, s(1.35, 0)), (8, s(1.35, 0)))))
    rays = "".join(f'<path d="M{256 + 246 * math.cos(a):.0f} {448 + 66 * math.sin(a):.0f}L{256 + 312 * math.cos(a):.0f} {448 + 104 * math.sin(a):.0f}" stroke="#fff" stroke-width="10" stroke-linecap="round"/>'
                   for a in (math.tau * i / 14 for i in range(14)))
    claim, _ = text("FREE FPS!", 0, 256, 478, "#fff", "Barlow", "middle", fit=330, track=5)
    origin = 'style="transform-origin:256px 448px;opacity:0"'
    doc.add(f'<g {burst} {origin}>{rays}</g>', f'<g {give}><g {smack} style="transform-origin:256px 448px">{claim}</g></g>')

    # in front of the strip: the fingers curl over its edge and squeeze, each with its shadow
    g = lambda dy, sy, o: f"transform:translateY({dy}px) scaleY({sy});opacity:{o}"
    grab = doc.anim(move(((0, g(-34, 0.5, 0)), (3.94, g(-34, 0.5, 0)), (3.96, g(-22, 0.7, 1)), (4.1, g(7, 1.12, 1)), (4.24, g(-4, 0.95, 1)), (4.36, g(0, 1, 1)), (out, g(0, 1, 1)), (7.85, g(-34, 0.5, 0)), (8, g(-34, 0.5, 0)))), ease="ease-out")
    sh = doc.anim(move(((0, op(0)), (3.96, op(0)), (4.12, op(0.2)), (out, op(0.2)), (7.85, op(0)), (8, op(0)))))
    front = ""
    for x, dy in fingers_at:
        y = 387 - (x - 344) * 0.046 + dy // 4
        length = 48 - dy // 3
        front += (f'<g transform="translate({x} {y:.0f})"><g {sh} style="opacity:.2"><rect x="4" y="-18" width="30" height="{length}" rx="15" fill="#2a0005"/></g>'
                  f'<g {grab} style="transform-origin:15px -30px"><rect x="0" y="-34" width="30" height="{length + 14}" rx="15" fill="{skin}" stroke="#445c30" stroke-width="3"/>'
                  f'<path d="M6 -16q9 -7 18 0M5 -6h20" stroke="{shade}" stroke-width="4" fill="none" stroke-linecap="round"/>'
                  f'<rect x="7" y="{length - 44}" width="16" height="20" rx="7" fill="{nail}" stroke="#8f8a66" stroke-width="2"/></g></g>')
    doc.add(f"{front}</g>")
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


# what a heading says under itself, in a card
UNDER = {("butter", "What mods does it patch?"):
         "The mods are split into two groups: those that require BSF because they are integrated tightly with it, "
         "and those that do not. The latter group can be enabled without BSF, and combined with other optimizers, "
         "just for the mods that you want!",
         ("butter", "For mod authors"):
         "If this mod patches your mod and you want it removed, or god forbid any of your code got in, tell me in "
         "the comments and I will remove it. Happy to share any optimization code so you can use it yourself.",
         ("butter", "Was AI used?"):
         "Yes. I work as a software developer, and I find AI extremely helpful to write code but extremely dumb to "
         "make decisions. So I'm telling it what to do and then I check its work :)"}
BIG = {("butter", "For mod authors"): dict(size=42, lead=62)}     # said loud: bigger, bold, white


def heading(mod, title):
    if (mod, title) in UNDER:                                # a heading with text is built like the other text boxes
        big = BIG.get((mod, title), {})
        return section(title, *cards([[(UNDER[mod, title], INK if big else INK2, 1 if big else 0)]], bullets=False, **big))
    doc = Doc(W, 112, title, 2.88)
    t, w = text(title.upper(), 52, 136, 72, INK)
    doc.add(f'<rect width="{W}" height="112" fill="{BG}"/>', t)
    if mod == "butter":
        doc = Doc(W, 105, title, 2.88)                        # 7 px less above the gear and the title
        doc.add(f'<rect width="{W}" height="105" fill="{BG}"/>', '<g transform="translate(0 -7)">', t)
        a = doc.anim({0: "transform:rotate(0deg)", 100: "transform:rotate(60deg)"})
        doc.add(f'<g transform="translate(66 54) scale(.4)"><g {a}>{gear(24, 6, 0, YEL)}</g></g>',
                f'<path d="M136 86H{136 + w:.0f}a5 5 0 0 1 0 10H136a5 5 0 0 1 0-10Z" fill="{YEL}"/>',
                drips(doc, [(136 + w * .22, 12, 6), (136 + w * .7, 10, 4)], 92), "</g>")
    else:
        x1, n, rnd = 136 + w, max(8, int(w / 12)), random.Random(title)
        zig = [(136, 93)] + [(136 + w * i / n, 93 + rnd.uniform(-7, 7)) for i in range(1, n)] + [(x1, 93)]
        a = doc.anim({0: "stroke-dashoffset:20", 70: "stroke-dashoffset:-100", 100: "stroke-dashoffset:-100"})
        doc.add(bolt(doc, 8, -4, .46), f'<path d="M136 93H{x1:.0f}" stroke="{YEL}" stroke-width="6" stroke-linecap="round"/>',
                f'<path {a} d="{poly(zig, False)}" pathLength="100" stroke-dasharray="18 200" stroke-dashoffset="20" fill="none" stroke="#bfefff" stroke-width="4" stroke-linejoin="round"/>')
    return doc


NEWLINE = None,


def cards(points, bullets=True, size=31, lead=46):
    """One card per point, each a list of (words, colour, weight) parts and NEWLINE. Returns (svg parts, height of the picture)."""
    left, right, track = 110 if bullets else 70, W - 52, 1.8
    space = text("n n", size, 0, 0, face="Barlow")[1] - text("nn", size, 0, 0, face="Barlow")[1]
    body, y = [], 150
    for point in points:
        x, top = left, y
        if bullets:
            body.append(f'<rect x="62" y="{y - 20}" width="18" height="18" rx="4" fill="{YEL}"/>')
        for part in point:
            if part is NEWLINE:
                x, y = left, y + lead + 6
                continue
            chunk, colour, weight = part
            face = ("BarlowRegular", "BarlowMedium", "Barlow")[weight]
            for word in chunk.split():
                wide = text(word, size, 0, 0, face=face, track=track)[1]
                if x + wide > right:
                    x, y = left, y + lead
                body.append(text(word, size, x, y, colour, face, track=track)[0])
                x += wide + space + track
        body.insert(0, f'<rect x="40" y="{top - 40}" width="{W - 80}" height="{y - top + 62}" rx="12" fill="{PANEL}" stroke="{LINE}" stroke-width="2"/>')
        y += lead + 40
    return body, y - 40


def covers(_):
    """The "what does it cover?" box: the heading and one card per area. A still picture."""
    area = lambda name, what: [(name, YEL, 2), (what, INK2, 0)]
    body, h = cards([
        area("Picture:", "frame pacing, lighting, ground and glass, see-through walls, roofs and trees, rain, puddles and fog, graphics card work, zombie and player animations, line of sight"),
        area("World:", "zombies, animals and vehicles (far-away things update less often), world loading while you walk and drive, sound"),
        area("Mods and Lua:", "a time budget per frame for other mods' scripts, a faster Lua engine"),
        area("Menus and loading:", "windows that did not change are not redrawn, faster game start, memory, CPU and GPU power"),
        [("Dedicated servers", YEL, 2)],
        area("Always on:", "fixes for crashes and small game bugs, and zombie visibility (fixing the vanilla vision cone)"),
    ])
    return section("What does it cover?", body, h)


def section(heading_text, body, h):
    """The heading (turning gear and yellow rule) over its cards."""
    pad = 6                                                  # keeps the gear away from the top edge
    doc = Doc(W, h + pad, heading_text, 2.88)
    title, w = text(heading_text.upper(), 52, 136, 70, INK)
    spin = doc.anim({0: "transform:rotate(0deg)", 100: "transform:rotate(60deg)"})
    doc.add(f'<rect width="{W}" height="{h + pad}" fill="{BG}"/>', f'<g transform="translate(0 {pad})">',
            f'<g transform="translate(66 46) scale(.4)"><g {spin}>{gear(24, 6, 0, YEL)}</g></g>', title,
            f'<path d="M136 82H{136 + w:.0f}a5 5 0 0 1 0 10H136a5 5 0 0 1 0-10Z" fill="{YEL}"/>', *body, "</g>")
    return doc


def install(_):
    """The "how do I install it?" box."""
    step = lambda words: [(words, INK2, 0)]
    body, h = cards([
        [("You only need ZombieBuddy.", YEL, 2), ("No extra programs, no files to copy.", INK, 1)],
        step("Project Zomboid Build 42.23 or later."),
        step("Subscribe to and enable ZombieBuddy and this mod."),
        step("On first start, approve it in ZombieBuddy and trust the author (all my Java packages are signed)."),
        step("Restart once for it to take effect."),
    ])
    return section("How do I install it?", body, h)


def about(_):
    """What the mod is: one block under the header, a sentence a line. A still picture."""
    line = lambda words, colour=INK2, weight=0: [(words, colour, weight), NEWLINE]
    body, h = cards([[
        *line("Butter Smooth Frames makes Project Zomboid Build 42 run smoother.", YEL, 2),
        *line("No custom UIs and no visual enhancements."),
        *line("Just optimizations, fixes and two settings files (PZButter.properties and LuaBudget.properties)."),
        *line("Over 600 individual optimizations and fixes to the game, Project Viewpoint and other mods.")[:1],
    ]], bullets=False)
    top = 90                                                 # cards() leaves this much for a heading
    doc = Doc(W, h - top + 20, "About Butter Smooth Frames")
    doc.add(f'<rect width="{W}" height="{h - top + 20}" fill="{BG}"/>', f'<g transform="translate(0 {20 - top})">', *body, "</g>")
    return doc


def why(_):
    """The "why bother?" box."""
    line = lambda words: [(words, INK2, 0)]
    body, h = cards([
        line("I feel iffy about allegations of stolen code in PZ_Optimization, so I made my own."),
        line("I dislike optimizers that ask for an outside install. ZombieBuddy is arguably one, but if you already use it, nothing extra is needed."),
        line("I wanted to optimize other mods too, where authors allow it."),
        line("Workshop optimizer fragmentation (yes, the xkcd comic: now 15 standards \u2014 hope this one earns its spot :)"),
    ])
    return section("Why bother?", body, h)


GITHUB_MARK = "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12"


def source(_):
    """The link to the repository: the page wraps this picture in the URL."""
    doc = Doc(W, 224, "Source code and full settings reference on GitHub")   # 40 around the box, as at its sides
    title, _w = text("SOURCE CODE ON GITHUB", 46, 176, 72, INK)
    under, _w = text("github.com/mito551/pz-butter  \u00b7  full settings reference", 30, 178, 116, YEL, "BarlowMedium", track=1.8)
    doc.add(f'<rect width="{W}" height="224" fill="{BG}"/>', f'<rect x="40" y="40" width="{W - 80}" height="144" rx="16" fill="{PANEL}" stroke="{LINE}" stroke-width="2"/>',
            '<g transform="translate(0 37)">', f'<g transform="translate(68 31) scale(3.7)"><path d="{GITHUB_MARK}" fill="#fff"/></g>', title, under,
            f'<path d="M1170 52l28 23-28 23" fill="none" stroke="{YEL}" stroke-width="9" stroke-linecap="round" stroke-linejoin="round"/>', "</g>")
    return doc


def warning(_):
    """The "read this before you install" box: a red head, one card per point, the dangerous words coloured. A still picture."""
    hot, plain = "#ff5a6e", INK2
    points = [
        [("This mod is early in development and testing.", YEL, 1), ("Tested for performance and stability, but in limited setups. Bug reports are welcome, with details about your setup and the error messages.", plain, 0),
         NEWLINE, ("I WILL IGNORE REPORTS THAT DO NOT INCLUDE DETAILS.", hot, 1)],
        [("Removing this mod or ZombieBuddy with wovenJar", hot, 1), ("enabled", hot, 2), ("stops the game from starting.", hot, 1),
         NEWLINE, ("Avoid it:", YEL, 1), ("first turn wovenJar off, start the game once, then remove.", plain, 0),
         NEWLINE, ("Already stuck:", YEL, 1), ("in Steam, right-click Project Zomboid, Properties, Installed Files, Verify integrity of game files.", plain, 0)],
        [("With aotUnsigned or wovenJar on, the game reports its files as unverified.", INK, 1), ("A server might refuse that.", plain, 0)],
        [("To host a co-op game from the menu you also need", plain, 0), ("ZombieBuddy Extensions.", YEL, 1), ("Nobody else needs it.", plain, 0)],
        [("Do not run it with other optimizer mods", YEL, 1), ("except the two Lugli mods: overlaps can conflict (modCompat=auto tries to step aside, not guaranteed).", plain, 0)],
        [("Results vary system by system. Better CPU gets more gains.", plain, 0)],
        [("If something looks or behaves wrong, let me know, and I'll investigate.", plain, 0)],
        [("Unsubscribing leaves cache files in", plain, 0), ("Zomboid/pzbutter;", YEL, 1), ("delete that folder by hand after uninstalling.", plain, 0)],
    ]
    body, h = cards(points)
    doc = Doc(W, h, "Read this before you install")
    title, w = text("READ THIS BEFORE YOU INSTALL", 52, 138, 70, "#fff")
    doc.add(f'<rect width="{W}" height="{h}" fill="{BG}"/>', f'<rect width="{W}" height="94" fill="{RED}"/>',
            f'<path d="M78 16L120 82H36Z" fill="{YEL}" stroke="{YEL}" stroke-width="8" stroke-linejoin="round"/>',
            f'<rect x="73" y="36" width="10" height="24" rx="5" fill="{BG}"/><circle cx="78" cy="71" r="6" fill="{BG}"/>', title, *body)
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
    h = top + rh * len(rows) + (96 if d.get("footnote2") else 62)
    loop = 34.0                                              # the numbers stand for 30 seconds
    k = LOOP / loop                                          # the build-up keeps its old speed
    doc = Doc(W, h, f'{" ".join(d["title"])} {d["subtitle"]}', loop)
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
            grow = doc.anim({0: none, start * k: none, (start + 12) * k: full, 100: full}, ease="ease-out")
            show = doc.anim({0: o(0), (start + 9) * k: o(0), (start + 13) * k: o(1), 100: o(1)})
            q = min(4, bw / 2)
            doc.add(f'<path {grow} d="M{x0} {by}h{bw - q:.1f}a{q} {q} 0 0 1 {q} {q}v{bar - 2 * q}a{q} {q} 0 0 1-{q} {q}H{x0}Z" fill="{colors[j]}">'
                    f'<title>{escape(d["series"][j])}: {label}</title></path>',
                    f'<g {show}>{text(label, 25, x0 + bw + 10, by + 19, INK if j == n - 1 else INK2, "Barlow")[0]}</g>')
        show = doc.anim({0: o(0), (18 + i * 5) * k: o(0), (23 + i * 5) * k: o(1), 100: o(1)})
        doc.add(f'<g {show}>{text(delta(d["delta"], r), 44, 1224, mid + 16, INK, anchor="end")[0]}</g>')
    doc.add(f'<path d="M48 {h - (113 if d.get("footnote2") else 79)}H1224" stroke="{LINE}" stroke-width="2"/>',
            text(d["footnote"] + " Each row has its own scale.", 24, 50, h - (68 if d.get("footnote2") else 34), MUTED, "Barlow")[0])
    if d.get("footnote2"):
        doc.add(text(d["footnote2"], 24, 50, h - 34, MUTED, "Barlow")[0])
    if d.get("placeholder"):
        t, w = text("SAMPLE DATA, NOT MEASURED", 28, 16, 32, "#fff", "Barlow")
        doc.add(f'<g transform="translate({1224 - w - 32:.0f} 150)"><rect width="{w + 32:.0f}" height="46" rx="4" fill="{RED}"/>{t}</g>')
    return doc


HEADINGS = {
    "butter": ["What does it cover?", "How does it compare?", "What mods does it patch?", "Read this first", "Optional switches",
               "Why bother?", "What's next?", "Was AI used?", "How do I install it?"],
    "light": ["What is it?", "What can you expect?", "How fast is it?", "How do you install it?", "How do you remove it?",
              "Found a problem?", "Was AI used?"],
}


def pieces(mod):
    yield "header", {"butter": butter_header, "light": light_header}[mod]
    yield "icon", {"butter": butter_icon, "light": light_icon}[mod]
    yield "chart", chart
    if mod == "butter":
        yield "warning", warning
        yield "covers", covers
        yield "install", install
        yield "about", about
        yield "why", why
        yield "source", source
        yield "mod-authors", lambda _: heading(mod, "For mod authors")   # its own file name: heading-for-mod-authors is the older picture without the text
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
        fps = getattr(doc, "fps", FPS)
        for i in range(round(doc.loop * fps)):
            page.evaluate("t=>document.getAnimations().forEach(a=>{a.pause();a.currentTime=t})", i * 1000 / fps + .01)
            page.screenshot(path=f"{tmp}/{i:03}.png")
        ff = ["ffmpeg", "-v", "error", "-y", "-framerate", str(fps), "-i", f"{tmp}/%03d.png"]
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
