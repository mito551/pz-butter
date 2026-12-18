#!/usr/bin/env python3
"""Reads one devToggle run (-Dpzbutter.devToggle=k1,k2): per key and per on-off-off-on block, fps and the frame log's
col5 p50 with the key on (the two outer segments) and off (the middle two), then the median of the per-block changes.
Usage: toggle_ab.py RUN_DIR [--skip-ms 2000]   (RUN_DIR holds marks.out and frames.out)"""
import sys, statistics as st

def load(d):
    marks = [l.split() for l in open(d + '/marks.out') if l.startswith('mark ')]
    frames = [(int(p[0]), float(p[4])) for p in (l.split() for l in open(d + '/frames.out') if l[0].isdigit()) if len(p) >= 5]
    return marks, frames

def window(frames, a, b, skip):
    xs = [ms for t, ms in frames if a + skip <= t < b]
    if len(xs) < 20: return None
    return len(xs) / ((b - a - skip) / 1000), st.median(xs)

def main():
    d = sys.argv[1].rstrip('/'); skip = int(sys.argv[sys.argv.index('--skip-ms') + 1]) if '--skip-ms' in sys.argv else 2000
    marks, frames = load(d)
    offs = {}
    for m in marks:
        if m[1].startswith('toggle.') and m[1].endswith('.off'): offs.setdefault(m[1][7:-4], []).append([int(m[2]), None])
        elif m[1].startswith('toggle.') and m[1].endswith('.on'): offs[m[1][7:-3]][-1][1] = int(m[2])
    end = max((int(m[2]) for m in marks if m[1] == 'scene.end'), default=None)
    print(f"{'key':32} blocks  fps on->off (median change)   col5 p50 on->off (median change)")
    for key, blocks in offs.items():
        dfps, dp50, fon, foff, pon, poff = [], [], [], [], [], []
        for t0, t1 in blocks:
            if t1 is None: continue
            p = (t1 - t0) // 2                                   # one segment
            if end is not None and t1 + p > end: continue        # the last block was cut by scene end
            a1, off, a2 = window(frames, t0 - p, t0, skip), window(frames, t0, t1, skip), window(frames, t1, t1 + p, skip)
            if not (a1 and off and a2): continue
            on_fps, on_p50 = (a1[0] + a2[0]) / 2, (a1[1] + a2[1]) / 2
            dfps.append(off[0] / on_fps - 1); dp50.append(off[1] / on_p50 - 1)
            fon.append(on_fps); foff.append(off[0]); pon.append(on_p50); poff.append(off[1])
        if not dfps: print(f'{key:32} no complete block'); continue
        print(f'{key:32} {len(dfps):6}  {st.mean(fon):5.1f} -> {st.mean(foff):5.1f} ({st.median(dfps)*100:+5.1f} %)'
              f'        {st.mean(pon):6.2f} -> {st.mean(poff):6.2f} ({st.median(dp50)*100:+5.1f} %)')
    print('off faster (fps up, p50 down) = the key costs; a gain shows as fps down when off. Trust a key at >= 3 blocks.')

if __name__ == '__main__':
    main()
