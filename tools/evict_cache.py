#!/usr/bin/env python3
"""R-334: drop the given folders' files from the OS page cache (posix_fadvise DONTNEED, no root) and print how much stayed cached.
usage: evict_cache.py DIR [DIR...]   (e.g. the Workshop content folder, ~/Zomboid/mods)"""
import os, sys, subprocess

def files(roots):
    for r in roots:
        for d, _, fs in os.walk(r):
            for f in fs:
                p = os.path.join(d, f)
                if os.path.isfile(p) and not os.path.islink(p):
                    yield p

def cached(paths):
    """bytes resident in the page cache, via fincore (util-linux)"""
    tot = 0
    for i in range(0, len(paths), 500):
        out = subprocess.run(["fincore", "-b", "-n", "-o", "RES"] + paths[i:i + 500], capture_output=True, text=True).stdout
        tot += sum(int(x) for x in out.split() if x.isdigit())
    return tot

paths = list(files(sys.argv[1:]))
before = cached(paths)
for p in paths:
    try:
        fd = os.open(p, os.O_RDONLY)
        os.posix_fadvise(fd, 0, 0, os.POSIX_FADV_DONTNEED)
        os.close(fd)
    except OSError:
        pass
after = cached(paths)
print(f"evict_cache: {len(paths)} files, cached before {before/2**20:.0f} MiB, after {after/2**20:.0f} MiB ({100*after/max(before,1):.1f} % stayed)")
