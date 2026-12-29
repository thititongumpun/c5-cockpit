#!/usr/bin/env python3
"""release-notes.py <versionName> <changelog.md>: the notes of that version as a JSON list for version.json.

One note per bullet of the `## <versionName>: ...` section: its bold lead, or the whole line when it has none.
The app reads the list with a regex (Updater.parse), so a note holds no quote, backslash or bracket.
"""
import json, re, sys

name, path = sys.argv[1], sys.argv[2]
notes, inside = [], False
for line in open(path, encoding="utf-8"):
    if line.startswith("## "):
        inside = line[3:].split(":")[0].strip() == name
    elif inside and line.startswith("- "):
        m = re.match(r"- \*\*([^*]+)\*\*", line)
        text = re.sub(r'["\\\[\]`*]', "", m.group(1) if m else line[2:])
        text = " ".join(text.split())
        if text:
            notes.append(text if len(text) <= 60 else text[:59].rstrip() + "…")
print(json.dumps(notes[:6], ensure_ascii=False, separators=(",", ":")))
