"""Builds the place data that ships in the app (app/src/main/assets/geo).

    python3 -I build_geo.py SOURCES FYLKER_OG_KOMMUNER OUTPUT

SOURCES holds:
- ne_50m_admin_0_countries.json, ne_10m_admin_1_states_provinces.json, ne_10m_urban_areas.json:
  Natural Earth as GeoJSON, public domain
- ct/cities15000.txt, no/NO.txt: GeoNames, CC BY 4.0
FYLKER_OG_KOMMUNER is a checkout of github.com/robhop/fylker-og-kommuner, made from Kartverket's
borders, CC BY 4.0.

Needs shapely 2. The files are read by com.xqus.locationr.geo.GeoReader; keep the two in step.
"""

import json
import math
import sys
from pathlib import Path

from shapely import STRtree, contains_xy, make_valid
from shapely.geometry import MultiPolygon, Point, shape
import numpy as np

SCALE = 10_000  # 1e-4 degrees, about 11 m
CELL_DEGREES = 324 / 111_195  # keep in step with com.xqus.locationr.geo.Grid

# The 193 members of the United Nations, the Vatican and Palestine.
COUNTED = set(
    """AF AL DZ AD AO AG AR AM AU AT AZ BS BH BD BB BY BE BZ BJ BT BO BA BW BR BN BG BF BI CV KH CM CA
    CF TD CL CN CO KM CG CD CR CI HR CU CY CZ DK DJ DM DO EC EG SV GQ ER EE SZ ET FJ FI FR GA GM GE DE
    GH GR GD GT GN GW GY HT HN HU IS IN ID IR IQ IE IL IT JM JP JO KZ KE KI KP KR KW KG LA LV LB LS LR
    LY LI LT LU MG MW MY MV ML MT MH MR MU MX FM MD MC MN ME MA MZ MM NA NR NP NL NZ NI NE NG MK NO OM
    PK PW PA PG PY PE PH PL PT QA RO RU RW KN LC VC WS SM ST SA SN RS SC SL SG SK SI SB SO ZA SS ES LK
    SD SR SE CH SY TJ TZ TH TL TG TO TT TN TR TM TV UG UA AE GB US UY UZ VU VE VN YE ZM ZW VA PS""".split()
)

# In the order of com.xqus.locationr.geo.Continent. 0 is none, for Antarctica.
CONTINENTS = ["", "Africa", "Asia", "Europe", "North America", "South America", "Oceania"]


def continent_of(properties):
    """Natural Earth has some islands in the open ocean, but their region says where they belong."""
    for value in (properties.get("CONTINENT"), properties.get("REGION_UN"), properties.get("region")):
        if value in CONTINENTS[1:]:
            return CONTINENTS.index(value)
    return 0


# De syv fjell. Heights from Bergen kommune:
# bergen.kommune.no/omkommunen/fakta-om-bergen/kuriosa/bergens-fjell-hvor-hoye-er-de
# Positions from Wikipedia, and Fløyfjellet from GeoNames.
SEVEN = [
    ("Ulriken", 60.37747, 5.38713, 643),
    ("Fløyfjellet", 60.39841, 5.34489, 400),
    ("Løvstakken", 60.36086, 5.31911, 477),
    ("Damsgårdsfjellet", 60.37492, 5.29275, 317),
    ("Lyderhorn", 60.37392, 5.24196, 396),
    ("Sandviksfjellet", 60.40948, 5.34058, 417),
    ("Rundemanen", 60.41121, 5.36135, 568),
]


class Writer:
    def __init__(self):
        self.out = bytearray()

    def uint(self, value):
        while value > 127:
            self.out.append(value & 127 | 128)
            value >>= 7
        self.out.append(value)

    def int(self, value):
        self.uint(value * 2 if value >= 0 else -value * 2 - 1)

    def text(self, value):
        data = value.encode()
        self.uint(len(data))
        self.out += data

    def position(self, lon, lat):
        self.int(round(lon * SCALE))
        self.int(round(lat * SCALE))

    def shape(self, geometry):
        rings = []
        for polygon in polygons(geometry):
            for ring in [polygon.exterior, *polygon.interiors]:
                points = []
                for lon, lat, *_ in ring.coords:
                    point = (round(lon * SCALE), round(lat * SCALE))
                    if not points or points[-1] != point:
                        points.append(point)
                if len(points) >= 4:
                    rings.append(points[:-1])
        # The box and the length come first, so the app can skip outlines it does not need.
        self.uint(len(rings))
        if not rings:
            return
        xs = [x for points in rings for x, _ in points]
        ys = [y for points in rings for _, y in points]
        for value in (min(xs), min(ys), max(xs), max(ys)):
            self.int(value)
        body = Writer()
        for points in rings:
            body.uint(len(points))
            x = y = 0
            for px, py in points:
                body.int(px - x)
                body.int(py - y)
                x, y = px, py
        self.uint(len(body.out))
        self.out += body.out


def polygons(geometry):
    if geometry is None or geometry.is_empty:
        return []
    if geometry.geom_type == "Polygon":
        return [geometry]
    return [p for part in getattr(geometry, "geoms", []) for p in polygons(part)]


def simplified(geometry, tolerance):
    parts = polygons(make_valid(geometry))
    # Tiny islands would vanish; keep them as they are.
    return MultiPolygon([p for part in parts for p in polygons(part.simplify(tolerance)) or [part]])


def features(path):
    return [(f["properties"], shape(f["geometry"])) for f in json.loads(path.read_text())["features"]]


def cell_width(row):
    band = math.floor((row + 0.5) * CELL_DEGREES)
    return CELL_DEGREES / math.cos(math.radians(min(abs(band + 0.5), 89)))


def count_cells(geometry):
    west, south, east, north = geometry.bounds
    total = 0
    for row in range(math.floor(south / CELL_DEGREES), math.floor(north / CELL_DEGREES) + 1):
        width = cell_width(row)
        columns = np.arange(math.floor(west / width), math.floor(east / width) + 1)
        total += int(contains_xy(geometry, (columns + 0.5) * width, (row + 0.5) * CELL_DEGREES).sum())
    return max(total, 1)


def geonames(path, wanted):
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            row = line.rstrip("\n").split("\t")
            if wanted(row):
                yield row


def main():
    sources, norway, output = map(Path, sys.argv[1:4])
    output.mkdir(parents=True, exist_ok=True)

    # Countries. A territory counts as the country it belongs to.
    raw = features(sources / "ne_50m_admin_0_countries.json")
    # Mainlands before territories with the same ISO code, then by name.
    raw.sort(key=lambda item: (item[0]["TYPE"] in ("Dependency", "Indeterminate"), item[0]["NAME_LONG"]))
    regions = features(sources / "ne_10m_admin_1_states_provinces.json")
    known = {p["ADM0_A3"] for p, _ in raw}
    names = [(p["ADM0_A3"], p["ISO_A2_EH"], p["SOV_A3"], p["NAME_LONG"], continent_of(p), g) for p, g in raw]
    for p, _ in regions:
        if p["adm0_a3"] not in known and p["iso_a2"] in COUNTED:
            known.add(p["adm0_a3"])
            names.append((p["adm0_a3"], p["iso_a2"], p["adm0_a3"], p["admin"], continent_of(p), None))
    index = {row[0]: i for i, row in enumerate(names)}
    iso_index = {}
    for i, row in enumerate(names):
        iso_index.setdefault(row[1], i)
    counted = {names[iso_index[iso]][0]: iso_index[iso] for iso in COUNTED}
    by_sovereign = {}
    for a3, iso, sovereign, *_ in names:
        if iso in COUNTED:
            by_sovereign.setdefault(sovereign, index[a3])
    assert len(counted) == 195
    w = Writer()
    w.uint(len(names))
    for a3, iso, sovereign, name, continent, geometry in names:
        belongs = counted.get(a3, by_sovereign.get(sovereign, -1))
        w.text(name)
        w.text(iso if len(iso) == 2 else "")
        w.uint(belongs + 1)
        w.uint(continent)
        w.shape(simplified(geometry, 0.04) if geometry is not None else None)
    (output / "countries.bin").write_bytes(w.out)
    norge = index["NOR"]

    # Regions: Norwegian fylker first, without a shape, because the kommuner carry it.
    fylker = sorted((p["fylkesnummer"], p["fylkesnavn"].split(" - ")[0]) for p, _ in features(norway / "Fylker-S.geojson"))
    kommuner = sorted(
        ((p["kommunenummer"], p["kommunenavn"].split(" - ")[0], make_valid(g)) for p, g in features(norway / "Kommuner-M.geojson")),
        key=lambda k: k[0],
    )
    assert (len(fylker), len(kommuner)) == (15, 357)
    kept = []
    for p, geometry in regions:
        country = index.get(p["adm0_a3"])
        name = p["name"] or p["gn_name"]
        if country is None or not name:
            continue
        if country == norge and name not in ("Svalbard", "Jan Mayen"):
            continue
        kept.append((name, country, country != norge, geometry))
    w = Writer()
    w.uint(len(fylker) + len(kept))
    for _, name in fylker:
        w.text(name)
        w.uint(norge)
        w.uint(1)
        w.shape(None)
    for name, country, counts, geometry in kept:
        w.text(name)
        w.uint(country)
        w.uint(int(counts))
        w.shape(simplified(geometry, 0.008))
    (output / "regions.bin").write_bytes(w.out)

    w = Writer()
    w.uint(len(kommuner))
    numbers = [number for number, _ in fylker]
    for number, name, geometry in kommuner:
        w.text(name)
        w.uint(numbers.index(number[:2]))
        w.shape(geometry)
    (output / "kommuner.bin").write_bytes(w.out)

    # Cities. The outline is the kommune in Norway and the built-up area elsewhere. A place in the
    # outline of a bigger one belongs to it. Without an outline it is a circle sized by population.
    rows = list(geonames(sources / "ct/cities15000.txt", lambda r: r[7] != "PPLX"))
    rows.sort(key=lambda r: -int(r[14]))
    outlines = [g for _, _, g in kommuner]
    urban = [make_valid(g) for _, g in features(sources / "ne_10m_urban_areas.json")]
    tree, urban_tree = STRtree(outlines), STRtree(urban)
    taken, cities = set(), []
    for row in rows:
        lat, lon, population = float(row[4]), float(row[5]), int(row[14])
        country = iso_index.get(row[8])
        if country is None:
            continue
        point = Point(lon, lat)
        found = None
        if row[8] == "NO":
            i = int(tree.query_nearest(point)[0])
            key, found = ("k", i), outlines[i]
        else:
            hits = [int(i) for i in urban_tree.query(point.buffer(0.02), predicate="intersects")]
            hits.sort(key=lambda i: urban[i].distance(point))
            key = ("u", hits[0]) if hits else None
            if hits:
                found = simplified(urban[hits[0]], 0.002)
        if key in taken and key is not None:
            continue
        taken.add(key)
        if found is None:
            radius = max(1.5, math.sqrt(max(population, 1) / 3000 / math.pi)) / 111.195
            circle = point.buffer(radius, quad_segs=4)
            stretch = 1 / math.cos(math.radians(min(abs(lat), 80)))
            found = shape({
                "type": "Polygon",
                "coordinates": [[(lon + (x - lon) * stretch, y) for x, y in circle.exterior.coords]],
            })
        cities.append((row[1], country, count_cells(found), found, lon, lat))
    w = Writer()
    w.uint(len(cities))
    for name, country, cells, geometry, lon, lat in cities:
        w.text(name)
        w.uint(country)
        w.uint(cells)
        w.position(lon, lat)
        w.shape(geometry)
    (output / "cities.bin").write_bytes(w.out)
    print("cities", len(cities), [(c[0], c[2]) for c in cities if c[0] in ("Bergen", "Oslo", "London")])

    # Names for stops: every populated place in Norway, towns elsewhere.
    places = [(r[1], float(r[5]), float(r[4])) for r in geonames(sources / "no/NO.txt", lambda r: r[6] == "P")]
    places += [(r[1], float(r[5]), float(r[4])) for r in geonames(sources / "ct/cities15000.txt", lambda r: r[8] != "NO")]
    w = Writer()
    w.uint(len(places))
    for name, lon, lat in places:
        w.text(name)
        w.position(lon, lat)
    (output / "places.bin").write_bytes(w.out)

    # Norwegian mountains. Heights are GeoNames' own, or else read from its terrain model.
    peaks = [(name, lon, lat, height, True, True) for name, lat, lon, height in SEVEN]
    seven = {name for name, *_ in SEVEN} | {"Små-Lyderhorn"}
    for r in geonames(sources / "no/NO.txt", lambda r: r[7] in ("MT", "PK")):
        name, lon, lat = r[1], float(r[5]), float(r[4])
        if name in seven and 60.2 < lat < 60.5 and 5.1 < lon < 5.5:
            continue
        if r[15] or int(r[16]) > 0:
            peaks.append((name, lon, lat, int(r[15] or r[16]), False, bool(r[15])))
    w = Writer()
    w.uint(len(peaks))
    for name, lon, lat, height, is_seven, exact in peaks:
        w.text(name)
        w.position(lon, lat)
        w.uint(height)
        w.uint(is_seven * 2 + exact)
    (output / "peaks.bin").write_bytes(w.out)
    for file in sorted(output.iterdir()):
        print(file.name, file.stat().st_size)


main()
