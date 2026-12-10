#!/usr/bin/env python3
"""render_mods_scan: which installed mods touch the render path, and could their per-frame prep run on a worker (C-262 step 1).

  render_mods_scan.py JAR_LIST [-o out.tsv]

JAR_LIST: lines `group<TAB>mod<TAB>path-to-jar` (the list the Lua risk scanner's resolve step writes). For every ZombieBuddy
@Patch class in each jar it reads the advice with javap and prints one TSV line per (target, class):

  mod, target class.method, advice class, class, evidence

class: gl (touches LWJGL or the game's GL/shader wrappers: stays on the render side), records-draws (calls SpriteRenderer / IndieGL /
TextureDraw on the game thread: stays), writes-state (putfield/putstatic on game classes: not provably pure), pure-cpu (only reads and
computes: a candidate for a worker), unknown (nothing readable). Targets outside the render packages are listed as `other` and skipped
unless --all. Mod folders with shader files (media/shaders, .vert/.frag/.glsl) get a `shader-files` line. Reads class files only.
"""
import os
import re
import subprocess
import sys
import zipfile

JP = os.path.join(os.environ.get("JDK", "/usr/lib/jvm/java-25-openjdk"), "bin", "javap")
RENDER = ("zombie.iso.fboRenderChunk", "zombie.iso.sprite", "zombie.iso.IsoLightSource", "zombie.core.skinnedmodel", "zombie.core.SpriteRenderer",
          "zombie.core.textures", "zombie.core.opengl", "zombie.iso.weather", "zombie.lighting", "zombie.core.rendering")
# any other class counts only when the METHOD is render work by name (IsoCell.render, IsoObject.renderFloorTile, IsoZombie.DoRender ...)
RENDER_METHOD = re.compile(r"render|draw|light|shadow|cutaway|alpha|fade|sprite|updateAnimPlayer|animationplayer|texture|model|zombieOnly", re.I)
GL = re.compile(r"org/lwjgl/|zombie/core/opengl/|zombie/core/Shader|zombie/core/skinnedmodel/shader/|zombie/core/rendering/|GL\d\d")
DRAWS = re.compile(r"zombie/core/SpriteRenderer|zombie/IndieGL|zombie/core/textures/TextureDraw|zombie/core/textures/Texture\.render|IndieGL")
WRITES = re.compile(r"(putfield|putstatic)\s+#\d+\s+// Field zombie/")
PATCH = re.compile(r'Patch\((?:[^)]*?)className="([^"]+)"(?:[^)]*?)methodName="([^"]+)"|Patch\((?:[^)]*?)methodName="([^"]+)"(?:[^)]*?)className="([^"]+)"')
SHADER_EXT = (".vert", ".frag", ".glsl", ".vs", ".fs")


def patch_classes(jar):
    out = []
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if n.endswith(".class") and b"zombie_buddy/Patch" in z.read(n):
                out.append(n[:-6].replace("/", "."))
    return out


def classify(text):
    if GL.search(text):
        return "gl", GL.search(text).group(0)
    if DRAWS.search(text):
        return "records-draws", DRAWS.search(text).group(0)
    if WRITES.search(text):
        return "writes-state", WRITES.search(text).group(0)
    return ("pure-cpu", "no GL, no draw calls, no game-field writes") if "Code:" in text else ("unknown", "no code")


def scan_jar(mod, jar, show_all):
    rows = []
    classes = patch_classes(jar)
    if not classes:
        return rows
    out = subprocess.run([JP, "-v", "-p", "-c", "-cp", jar] + classes, capture_output=True, text=True).stdout
    for block in re.split(r"(?m)^Classfile ", out)[1:]:
        this = re.search(r"this_class: #\d+\s+// (\S+)", block)
        this = this[1].replace("/", ".") if this else "?"
        targets = []
        for m in PATCH.finditer(block):
            cls, meth = (m[1], m[2]) if m[1] else (m[4], m[3])
            targets.append(f"{cls}.{meth}")
        if not targets:
            m = re.search(r'className="([^"]+)"', block)
            targets = [m[1] + ".*"] if m else ["?"]
        kind, ev = classify(block)
        for t in sorted(set(targets)):
            render = t.startswith(RENDER) or bool(RENDER_METHOD.search(t.rsplit(".", 1)[-1]))
            if render or show_all:
                rows.append((mod, t, this, kind if render else "other", ev))
    return rows


def shader_mods(jar_list):
    seen, rows = set(), []
    for _, mod, path in jar_list:
        m = re.search(r"(.*?/mods/[^/]+)/", path)
        root = m[1] if m else None
        if not root or root in seen:
            continue
        seen.add(root)
        hits = [f for d, _, fs in os.walk(root) for f in fs if f.lower().endswith(SHADER_EXT)]
        if hits:
            rows.append((mod, "-", "-", "shader-files", f"{len(hits)} files, first {hits[0]}"))
    return rows


def main(argv):
    show_all = "--all" in argv
    argv = [a for a in argv if a != "--all"]
    dest = argv[argv.index("-o") + 1] if "-o" in argv else None
    lst = [l.rstrip("\n").split("\t") for l in open(argv[0]) if l.strip()]
    rows = []
    for _, mod, path in lst:
        if not os.path.isfile(path):
            rows.append((mod, "-", "-", "missing-jar", path))
            continue
        try:
            rows += scan_jar(mod, path, show_all)
        except Exception as e:  # one bad jar must not stop the scan
            rows.append((mod, "-", "-", "error", str(e)[:120]))
    rows += shader_mods(lst)
    text = "\n".join("\t".join(r) for r in rows) + "\n"
    if dest:
        open(dest, "w").write(text)
    counts = {}
    for r in rows:
        counts[r[3]] = counts.get(r[3], 0) + 1
    print("render_mods_scan:", ", ".join(f"{k} {v}" for k, v in sorted(counts.items())) or "no rows", file=sys.stderr)
    if not dest:
        sys.stdout.write(text)


if __name__ == "__main__":
    main(sys.argv[1:])
