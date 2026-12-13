#!/usr/bin/env python3
"""Where Project Zomboid (Steam app 108600) is installed: the Steam library that holds its app manifest.

CLI: pzdir.py [game|workshop|library]  prints that folder (default: game). The scripts' PZ_DIR / PZ_GAME defaults
come from here, so a game moved to another library (2026-12-13: ~/Samsung/SteamLibrary) needs no edits.
"""
import os
import re
import sys

APP = "108600"
VDF = os.path.expanduser("~/.steam/steam/steamapps/libraryfolders.vdf")


def library(vdf=VDF):
    with open(vdf, encoding="utf-8") as f:
        paths = re.findall(r'"path"\s+"([^"]+)"', f.read())
    for p in paths:
        if os.path.isfile(os.path.join(p, "steamapps", "appmanifest_%s.acf" % APP)):
            return p
    sys.exit("pzdir: Project Zomboid (app %s) is in none of the Steam libraries listed in %s" % (APP, vdf))


def game(vdf=VDF):
    return os.path.join(library(vdf), "steamapps", "common", "ProjectZomboid")


def workshop(vdf=VDF):
    return os.path.join(library(vdf), "steamapps", "workshop", "content", APP)


if __name__ == "__main__":
    what = sys.argv[1] if len(sys.argv) > 1 else "game"
    print({"game": game, "workshop": workshop, "library": library}[what]())
