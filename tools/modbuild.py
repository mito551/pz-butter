"""Shared by mod/*/tools/build_*.py: `edit(rel, fn)` rewrites one installed file with asserted replacements."""
import os


def make_edit(src, dst, after_write=None):
    """edit(rel, fn): fn(rep, between) edits <src>/<rel> and returns a header; the result lands in <dst>/<rel>.
    after_write(orig_path, rel, new_text) runs after each write."""
    def edit(rel, fn):
        p = os.path.join(src, rel)
        t = open(p, encoding="utf-8").read()

        def rep(old, new, count=1):
            nonlocal t
            n = t.count(old)
            assert n == count, f"{rel}: expected {count} got {n}: {old[:70]!r}"
            t = t.replace(old, new)

        def between(start, end, new):
            nonlocal t
            assert t.count(start) == 1, f"{rel}: start {start[:50]!r} x{t.count(start)}"
            a = t.index(start)
            b = t.index(end, a)
            t = t[:a] + new + t[b:]

        t = fn(rep, between) + t
        out = os.path.join(dst, rel)
        os.makedirs(os.path.dirname(out), exist_ok=True)
        open(out, "w", encoding="utf-8", newline="").write(t)
        print("wrote", rel, len(t.splitlines()), "lines")
        if after_write:
            after_write(p, rel, t)
    return edit
