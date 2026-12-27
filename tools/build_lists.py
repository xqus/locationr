"""Checks the place lists in lists/, and builds what the app downloads.

    python3 tools/build_lists.py            only checks
    python3 tools/build_lists.py OUTPUT     also writes OUTPUT/index.json and OUTPUT/<list>.csv

The format is explained in lists/README.md. The app reads the same files in
com.xqus.locationr.geo.PlaceList; keep the two in step.
"""

import csv
import hashlib
import json
import re
import sys
from pathlib import Path

LISTS = Path(__file__).resolve().parent.parent / "lists"
KINDS = ("peak", "landmark", "other")
NEEDED = ("name", "description", "kind", "source", "license")
ALLOWED = (*NEEDED, "country", "words", "start")
COLUMNS = ("name", "latitude", "longitude", "kind", "height", "within")
MAX_PLACES = 5_000
# Up to this many places the index holds each one, and else only the squares of about 1 km they are in.
MAX_EXACT = 200


def read(path):
    """Returns what the top of the file says, the places, and what is wrong with the file."""
    about, places, wrong = {}, [], []
    text = path.read_bytes()
    try:
        lines = text.decode("utf-8").splitlines()
    except UnicodeDecodeError:
        return about, places, ["is not saved as UTF-8"]
    top = 0
    while top < len(lines) and lines[top].startswith("#"):
        key, colon, value = lines[top][1:].partition(":")
        key = key.strip()
        if not colon or key not in ALLOWED:
            wrong.append(f"line {top + 1}: expected one of {', '.join(ALLOWED)}, followed by a colon")
        elif key in about:
            wrong.append(f"line {top + 1}: {key} is there twice")
        about[key] = value.strip()
        top += 1
    wrong += [f"the top does not say '# {key}: ...'" for key in NEEDED if not about.get(key)]
    if about.get("kind", "peak") not in KINDS:
        wrong.append(f"kind must be one of {', '.join(KINDS)}")
    if about.get("start", "on") != "on":
        wrong.append("start can only be 'on'")
    if about.get("country") and not re.fullmatch("[A-Z]{2}", about["country"]):
        wrong.append("country must be two capital letters, such as NO")
    if '"' in "".join(lines[top : top + 1]) or top == len(lines):
        return about, places, [*wrong, "there is no line with the names of the columns"]
    header = lines[top].split(",")
    if header[:3] != list(COLUMNS[:3]) or len(set(header)) != len(header) or not set(header) <= set(COLUMNS):
        return about, places, [*wrong, f"line {top + 1}: the columns must be name,latitude,longitude"
                                       " and may go on with kind, height and within"]
    seen = {}
    for number, line in enumerate(lines[top + 1 :], top + 2):
        if not line.strip():
            continue
        row = next(csv.reader([line]))
        where = f"line {number}"
        if len(row) != len(header):
            wrong.append(f"{where}: {len(row)} columns instead of {len(header)}")
            continue
        place = dict(zip(header, row))
        if not place["name"].strip() or place["name"] != place["name"].strip() or len(place["name"]) > 80:
            wrong.append(f"{where}: the name is empty, too long, or has spaces around it")
        try:
            latitude, longitude = float(place["latitude"]), float(place["longitude"])
        except ValueError:
            wrong.append(f"{where}: write the position as degrees with a point, such as 60.39755,5.32237")
            continue
        if not (-90 <= latitude <= 90 and -180 <= longitude <= 180):
            wrong.append(f"{where}: no such position")
        if place.get("kind") and place["kind"] not in KINDS:
            wrong.append(f"{where}: kind must be one of {', '.join(KINDS)}")
        if place.get("height") and not re.fullmatch(r"~?-?\d{1,4}", place["height"]):
            wrong.append(f"{where}: height must be whole meters, with ~ in front if it is not exact")
        if place.get("within") and not (place["within"].isdecimal() and 25 <= int(place["within"]) <= 1000):
            wrong.append(f"{where}: within must be 25 to 1000 meters")
        key = (place["name"].casefold(), round(latitude, 3), round(longitude, 3))
        if key in seen:
            wrong.append(f"{where}: the same place as in line {seen[key]}")
        seen[key] = number
        places.append((latitude, longitude))
    if not places:
        wrong.append("there are no places")
    if len(places) > MAX_PLACES:
        wrong.append(f"more than {MAX_PLACES} places; split it, for example by region")
    return about, places, wrong


def main():
    output = Path(sys.argv[1]) if len(sys.argv) > 1 else None
    index, names, failed = [], {}, False
    for path in sorted(LISTS.rglob("*.csv")):
        name = path.relative_to(LISTS).with_suffix("").as_posix()
        about, places, wrong = read(path)
        if not re.fullmatch("[a-z]{2,5}/[a-z0-9-]{1,60}", name):
            wrong.append("the file must be in a folder such as no/ and be named with a-z, 0-9 and - only")
        title = about.get("name", "").casefold()
        if title in names:
            wrong.append(f"has the same name as {names[title]}")
        names[title] = name
        for problem in wrong:
            failed = True
            print(f"::error file=lists/{name}.csv::{name}.csv: {problem}")
        if wrong:
            continue
        digits = 4 if len(places) <= MAX_EXACT else 2
        near = sorted({(round(latitude, digits), round(longitude, digits)) for latitude, longitude in places})
        data = path.read_bytes()
        index.append({
            "id": name,
            **{key: about.get(key, "") for key in ("name", "description", "kind", "country", "words")},
            "places": len(places),
            "bytes": len(data),
            "sha256": hashlib.sha256(data).hexdigest(),
            "near": [value for place in near for value in place],
        })
        if output:
            target = output / f"{name}.csv"
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
    if failed:
        sys.exit(1)
    if output:
        text = json.dumps({"format": 1, "lists": index}, ensure_ascii=False, separators=(",", ":"))
        (output / "index.json").write_text(text, encoding="utf-8")
    print(f"{len(index)} lists with {sum(entry['places'] for entry in index)} places are fine.")


main()
