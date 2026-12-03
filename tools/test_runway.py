#!/usr/bin/env python3
"""C-010: runway.py on a fixture census.out and three tiny compiled classes (testdata/runway): W writes A.f, R reads A.f and A.g;
only A.f is written in the pre-work, so exactly one conflict. Run: python3 tools/test_runway.py"""
import io, os, sys
here = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, here)
import runway

d = os.path.join(here, "testdata", "runway")
buf = io.StringIO()
conflicts, unknown = runway.run(os.path.join(d, "census.out"), os.path.join(d, "classes"), buf)
out = buf.getvalue().strip().split("\n")
assert (conflicts, unknown) == (1, 0), out
assert out[0] == "zombie/A.f | Top.pre@5 | Top.calm@9", out
assert out[-1] == "RUNWAY: 1 conflicts", out
# no pre hits: clear
import tempfile
clear = os.path.join(tempfile.mkdtemp(), "clear.out")
t = open(os.path.join(d, "census.out")).read().replace(" 1\n0 SHARED", " 0\n0 SHARED").replace("invokestatic:zombie/W.write:()V 1", "invokestatic:zombie/W.write:()V 0")
open(clear, "w").write(t)
buf = io.StringIO()
assert runway.run(clear, os.path.join(d, "classes"), buf) == (0, 0) and buf.getvalue().strip() == "RUNWAY: clear"
print("test_runway ok")
