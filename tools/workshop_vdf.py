#!/usr/bin/env python3
"""Write the steamcmd workshop_build_item file for Butter Smooth Frames.

  workshop_vdf.py --id ID --content DIR --title-file F --desc-file F --out FILE [--version V] [--preview FILE] [--note TEXT | --note-file F] [--appid N]

--id is the published file id of the existing Workshop item (never 0: the first upload is done in the game).
Without --preview the item keeps its picture. --version goes behind the title.
--note-file holds commit messages: AI credit lines are dropped and the text is cut to Steam's 8000 bytes.
steamcmd does not unescape: line breaks stay real, and a double quote would end the value, so it becomes a single one.
"""
import argparse
import os
import re
import sys


def esc(s):
    return s.replace("\\", "\\\\").replace('"', "'").replace("\r", "")


def change_note(text, limit=8000):
    text = re.sub(r"(?im)^(co-authored-by:.*(claude|anthropic)|.*generated with \[claude code\]).*$\n?", "", text)
    text = re.sub(r"\n{3,}", "\n\n", text).strip()
    if len(text.encode()) > limit:   # whole lines only, the oldest commits fall off
        text = text.encode()[:limit - 4].decode(errors="ignore").rsplit("\n", 1)[0] + "\n..."
    return text


def vdf(fields):
    return 'workshopitem\n{\n' + ''.join('\t"%s"\t\t"%s"\n' % (k, esc(v)) for k, v in fields) + '}\n'


def main(argv):
    p = argparse.ArgumentParser()
    p.add_argument("--id", required=True)
    p.add_argument("--content", required=True)
    p.add_argument("--preview")
    p.add_argument("--version", default="")
    p.add_argument("--title-file", required=True)
    p.add_argument("--desc-file", required=True)
    p.add_argument("--note", default="")
    p.add_argument("--note-file")
    p.add_argument("--out", required=True)
    p.add_argument("--appid", default="108600")
    a = p.parse_args(argv)
    if not a.id.isdigit() or int(a.id) == 0:
        sys.exit("workshop_vdf: --id must be the existing Workshop item's id (upload once in the game first)")
    for path in (a.content, a.preview, a.title_file, a.desc_file):
        if path is not None and not os.path.exists(path):
            sys.exit("workshop_vdf: missing " + path)
    title = open(a.title_file, encoding="utf-8").read().strip()
    desc = open(a.desc_file, encoding="utf-8").read().strip()
    if not title or not desc:
        sys.exit("workshop_vdf: empty title or description")
    if a.note_file:
        a.note = change_note(open(a.note_file, encoding="utf-8").read())
    fields = [("appid", a.appid), ("publishedfileid", a.id),
              ("contentfolder", os.path.abspath(a.content)), *([("previewfile", os.path.abspath(a.preview))] if a.preview else []),
              ("title", (title + " " + a.version).strip()), ("description", desc), ("changenote", a.note)]
    open(a.out, "w", encoding="utf-8").write(vdf(fields))


if __name__ == "__main__":
    main(sys.argv[1:])
