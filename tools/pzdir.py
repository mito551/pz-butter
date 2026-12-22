#!/usr/bin/env python3
"""Where Project Zomboid (Steam app 108600) is installed: the Steam library that holds its app manifest.

CLI: pzdir.py [game|root|zb|workshop|library]  prints that folder or file (default: game). The scripts' PZ_DIR / PZ_GAME defaults
come from here, so a game moved to another library (2026-12-13: ~/Samsung/SteamLibrary) needs no edits.
"""
import os
import re
import sys

APP = "108600"
VDF = os.path.expanduser("~/.steam/steam/steamapps/libraryfolders.vdf")


def library(vdf=VDF):
    if not os.path.isfile(vdf):   # no Steam here (CI): Steam's default library, so importing a tool does not fail
        return os.path.dirname(os.path.dirname(vdf))
    with open(vdf, encoding="utf-8") as f:
        paths = re.findall(r'"path"\s+"([^"]+)"', f.read())
    for p in paths:
        if os.path.isfile(os.path.join(p, "steamapps", "appmanifest_%s.acf" % APP)):
            return p
    sys.exit("pzdir: Project Zomboid (app %s) is in none of the Steam libraries listed in %s" % (APP, vdf))


def root(vdf=VDF):
    return os.path.join(library(vdf), "steamapps", "common", "ProjectZomboid")


def game(vdf=VDF):
    """The folder that holds projectzomboid.jar: the Steam root on the Windows build (what runs under Proton), root/projectzomboid on the
    Linux build (2026-12-14, the Steam install switched to it); root when neither has the jar yet (a download in progress)."""
    r = root(vdf)
    if not os.path.isfile(os.path.join(r, "projectzomboid.jar")) and os.path.isfile(os.path.join(r, "projectzomboid", "projectzomboid.jar")):
        return os.path.join(r, "projectzomboid")
    return r


def zombiebuddy(vdf=VDF):
    """ZombieBuddy.jar: beside projectzomboid.jar, else in the Steam root (the Linux layout keeps it there), else where it is expected."""
    g = game(vdf)
    for d in (g, os.path.dirname(g), root(vdf)):
        if os.path.isfile(os.path.join(d, "ZombieBuddy.jar")):
            return os.path.join(d, "ZombieBuddy.jar")
    return os.path.join(g, "ZombieBuddy.jar")


def workshop(vdf=VDF):
    return os.path.join(library(vdf), "steamapps", "workshop", "content", APP)


if __name__ == "__main__":
    what = sys.argv[1] if len(sys.argv) > 1 else "game"
    print({"game": game, "root": root, "zb": zombiebuddy, "workshop": workshop, "library": library}[what]())
