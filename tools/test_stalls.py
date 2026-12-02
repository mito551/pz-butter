#!/usr/bin/env python3
"""Fixture test for stalls.py: python3 tools/test_stalls.py"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import stalls

D = os.path.join(os.path.dirname(os.path.abspath(__file__)), "testdata", "stalls")
frames = stalls.read(f"{D}/frames.out", 5)
host = stalls.read(f"{D}/host.log", 7)
rows, sm = stalls.analyse(frames, host)
assert sm["stalls"] == 2 and sm["worst"] == 900.0, sm
calm, pressed = rows
assert not calm[6] and calm[4] < 1, "the 400 ms stall has a calm host"
assert pressed[6] and pressed[4] > 5 and pressed[5] >= 800, "the 900 ms stall follows pressure and a swap fall"
assert sm["withHostPressure"] == 1 and sm["withoutHost"] == 1
assert stalls.analyse(frames, [])[1]["stalls"] == 2 and stalls.analyse([], host)[1]["stalls"] == 0, "no host log / no frames"
assert stalls.analyse(frames, host, over=500)[1]["stalls"] == 1, "threshold"
assert stalls.main([D]) == 0
print("test_stalls ok")
