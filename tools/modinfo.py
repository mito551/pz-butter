"""modinfo: shared parser for Project Zomboid mod.info and modlist (default.txt) files.

Stdlib only. Shared across fixmods.py, ki5scan.py, luagraph.py, modlist.py, and owners.py.
"""

import os
import re


def read_info(path, first_wins=False):
    """Parse key=value pairs from a mod.info file (skipping # comments). Raises OSError if unreadable."""
    info = {}
    with open(path, encoding="utf-8", errors="replace") as f:
        for line in f:
            stripped = line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            key, sep, value = stripped.partition("=")
            if not sep:
                continue
            k, v = key.strip(), value.strip()
            if first_wins:
                info.setdefault(k, v)
            else:
                info[k] = v
    return info


def read_dir(directory, first_wins=True):
    """Read <directory>/mod.info; returns {} when missing or unreadable."""
    try:
        return read_info(os.path.join(directory, "mod.info"), first_wins=first_wins)
    except OSError:
        return {}


def split_ids(value):
    """Split a comma-separated require=/loadModAfter= value into cleaned mod ids."""
    if not value:
        return []
    return [p for p in (part.strip().lstrip("\\").strip() for part in value.split(",")) if p]


def active_ids(path):
    """Ordered unique mod ids from a default.txt / modlist.used.txt file (empty list if missing)."""
    ids = []
    seen = set()
    try:
        with open(path, encoding="utf-8", errors="replace") as f:
            for line in f:
                m = re.match(r"^\s*mod\s*=\s*([^,\n}]+)", line)
                if not m:
                    continue
                mid = m.group(1).strip().lstrip("\\")
                if mid and mid not in seen:
                    seen.add(mid)
                    ids.append(mid)
    except OSError:
        pass
    return ids


def version_dirs(folder):
    """Mod version dirs best first: 42, then 42.x desc, then common, then folder itself."""
    def key(v):
        if v == "42":
            return (2, 99.0)
        if re.fullmatch(r"42\.\d+", v):
            return (2, float(v[3:]))
        if v == "common":
            return (1, 0.0)
        return (0, 0.0)

    try:
        names = os.listdir(folder)
    except OSError:
        return []
    vers = [n for n in names if os.path.isfile(os.path.join(folder, n, "mod.info"))]
    vers.sort(key=key, reverse=True)
    return [os.path.join(folder, v) for v in vers] + ([folder] if os.path.isfile(os.path.join(folder, "mod.info")) else [])
