#!/usr/bin/env python3
"""Builds the three outline maps the TigerDuck Web sign-in page draws.

    python3 tools/maps/build_web_login_maps.py SOURCE_DIR

SOURCE_DIR holds the four Natural Earth files below, at the pinned release.
Fetch them with --download (to SOURCE_DIR, which must not exist yet), or get
them yourself; either way each file's SHA-256 must match its pin, or nothing
is written. The files are data: they are only read as JSON, never run.

Natural Earth is public domain (https://www.naturalearthdata.com/about/terms-of-use/).

Writes, under app/src/main/assets/maps/:
  world.tdmap      every country's outline, from the 1:110m countries; and
                   Taiwan's islands beyond its main island's box there,
                   Kinmen, Matsu and Penghu among them, each as its box from
                   the sources taiwan.tdmap uses.
  east_asia.tdmap  the countries around Taiwan, from the 1:50m countries, cut
                   to the region any East Asia window shows; and Taiwan's
                   islands, from the same file but for those it leaves out,
                   Matsu's and Penghu's among them, which come from the
                   sources taiwan.tdmap uses.
  taiwan.tdmap     Taiwan's counties and cities, from the 1:10m states and
                   provinces; Taiwan's islands those leave out, Matsu's among
                   them, from the 1:10m minor islands by country; over its
                   neighbors' coasts from the 1:50m countries, cut to the
                   region around Taiwan.
Taiwan's rings come last in each file, so they are drawn over any neighbor's
coarser coast.

The format (read by WebLoginMapData.kt), all integers unsigned LEB128
varints unless named otherwise:
  "TDM1"                    4 bytes
  scale                     units per degree
  ring count
  per ring:
    kind                    1 byte: 0 land, 1 a Taiwan county or city, 2 a neighbor,
                            3 an island of Taiwan's with no county border: on
                            taiwan.tdmap one no county ring holds, on the
                            others each of Taiwan's islands, the main one too
    point count             at least 3; a ring closes on its first point
    points                  zigzag varints: longitude then latitude times scale,
                            the first from 0, each after from the one before

Stdlib only, Python 3.9 or newer.
"""
import argparse
import hashlib
import json
import math
import os
import sys
import urllib.request

RELEASE = "v5.1.2"
BASE_URL = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/" + RELEASE + "/geojson/"
SOURCES = {
    "ne_110m_admin_0_countries.geojson":
        "6866c877d39cba9c357620878839b336d569f8c662d3cfab4cb1dbe2d39c977f",
    "ne_50m_admin_0_countries.geojson":
        "3e458fc036ad0a66411f2c1e6cac49c5d7bfb81cb1123bc513b22511a2b7fdeb",
    "ne_10m_admin_1_states_provinces.geojson":
        "22d0e3ad85eb3e27f17cabf8ba2d50e554fbc27a87796ff891d958185da62fb5",
    "ne_10m_admin_0_scale_rank_minor_islands.geojson":
        "33894061cb11124bcb14b998a7b92b5b60cf4fbf4cdf215829880589d0984c1b",
}

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT_DIR = os.path.join(REPO, "app", "src", "main", "assets", "maps")

LAND, COUNTY, NEIGHBOR, ISLAND = 0, 1, 2, 3

# The world view: every country, about 5 km to a unit, which no phone-wide
# world map can show; the 110m data has no detail finer than that anyway.
WORLD_SCALE = 20
WORLD_TOLERANCE = 0.05

# Taiwan's view: about 100 m to a unit. The neighbors are cut to a box wider
# than any view of Taiwan the page draws (WebLoginMapArea.kt).
TAIWAN_SCALE = 1000
COUNTY_TOLERANCE = 0.002
NEIGHBOR_TOLERANCE = 0.005
TAIWAN_REGION = (115.0, 19.0, 125.5, 29.0)  # west, south, east, north

# East Asia's view: about 1 km to a unit. Its windows run from about 10 degrees
# wide (just west of Xiamen) to 55 (the far corners of East Asia's box), so a
# coast is kept to 2 km, a pixel or two at the closest. Taiwan's own islands keep every
# turn a unit shows. The neighbors are cut to a box a degree past every window
# an East Asia point gets (WebLoginMapArea.kt).
EAST_ASIA_SCALE = 100
EAST_ASIA_TOLERANCE = 0.02
EAST_ASIA_TAIWAN_TOLERANCE = 0.005
EAST_ASIA_REGION = (78.0, -2.0, 159.0, 52.0)  # west, south, east, north


def download(directory):
    os.makedirs(directory)
    for name in SOURCES:
        with urllib.request.urlopen(BASE_URL + name) as response, open(os.path.join(directory, name), "wb") as out:
            out.write(response.read())


def load(directory, name):
    with open(os.path.join(directory, name), "rb") as f:
        data = f.read()
    digest = hashlib.sha256(data).hexdigest()
    if digest != SOURCES[name]:
        sys.exit("%s: SHA-256 %s, pinned %s" % (name, digest, SOURCES[name]))
    return json.loads(data.decode("utf-8"))


def outer_rings(geometry):
    """Each polygon's outer ring; holes (lakes) are left out of an outline map."""
    if geometry["type"] == "Polygon":
        return [geometry["coordinates"][0]]
    if geometry["type"] == "MultiPolygon":
        return [polygon[0] for polygon in geometry["coordinates"]]
    return []


def simplify(points, tolerance):
    """Douglas-Peucker on an open polyline, the ends kept."""
    if len(points) < 3:
        return points
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        first, last = stack.pop()
        (ax, ay), (bx, by) = points[first], points[last]
        dx, dy = bx - ax, by - ay
        length = (dx * dx + dy * dy) ** 0.5
        farthest, index = 0.0, None
        for i in range(first + 1, last):
            px, py = points[i]
            if length == 0:
                d = ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
            else:
                d = abs(dy * px - dx * py + bx * ay - by * ax) / length
            if d > farthest:
                farthest, index = d, i
        if index is not None and farthest > tolerance:
            keep[index] = True
            stack.append((first, index))
            stack.append((index, last))
    return [p for p, k in zip(points, keep) if k]


def simplify_ring(ring, tolerance):
    """A closed ring simplified as two halves, so its start is no corner it must keep alone."""
    points = [tuple(p[:2]) for p in ring]
    if len(points) > 1 and points[0] == points[-1]:
        points = points[:-1]
    if len(points) < 4:
        return points
    middle = len(points) // 2
    first = simplify(points[:middle + 1], tolerance)
    second = simplify(points[middle:] + points[:1], tolerance)
    return first[:-1] + second[:-1]


def clip(ring, box):
    """Sutherland-Hodgman against [box]: a filled ring cut to it, its cut edges along the box."""
    west, south, east, north = box
    edges = (
        (lambda p: p[0] >= west, lambda a, b: cross_x(a, b, west)),
        (lambda p: p[0] <= east, lambda a, b: cross_x(a, b, east)),
        (lambda p: p[1] >= south, lambda a, b: cross_y(a, b, south)),
        (lambda p: p[1] <= north, lambda a, b: cross_y(a, b, north)),
    )
    points = ring
    for inside, cross in edges:
        if not points:
            break
        out = []
        previous = points[-1]
        for point in points:
            if inside(point):
                if not inside(previous):
                    out.append(cross(previous, point))
                out.append(point)
            elif inside(previous):
                out.append(cross(previous, point))
            previous = point
        points = out
    return points


def cross_x(a, b, x):
    t = (x - a[0]) / (b[0] - a[0])
    return (x, a[1] + t * (b[1] - a[1]))


def cross_y(a, b, y):
    t = (y - a[1]) / (b[1] - a[1])
    return (a[0] + t * (b[0] - a[0]), y)


def quantized(points, scale):
    out = []
    for lon, lat in points:
        q = (int(round(lon * scale)), int(round(lat * scale)))
        if not out or out[-1] != q:
            out.append(q)
    if len(out) > 1 and out[0] == out[-1]:
        out.pop()
    return out if len(out) >= 3 else None


def varint(value):
    out = bytearray()
    while True:
        byte = value & 0x7F
        value >>= 7
        if value:
            out.append(byte | 0x80)
        else:
            out.append(byte)
            return bytes(out)


def zigzag(value):
    return (value << 1) if value >= 0 else ((-value << 1) - 1)


def write(name, scale, rings):
    body = bytearray(b"TDM1")
    body += varint(scale)
    body += varint(len(rings))
    for kind, points in rings:
        body.append(kind)
        body += varint(len(points))
        x, y = 0, 0
        for px, py in points:
            body += varint(zigzag(px - x)) + varint(zigzag(py - y))
            x, y = px, py
    os.makedirs(OUT_DIR, exist_ok=True)
    with open(os.path.join(OUT_DIR, name), "wb") as f:
        f.write(bytes(body))
    print("%s: %d rings, %d points, %d bytes" % (name, len(rings), sum(len(p) for _, p in rings), len(body)))


def is_taiwan(country):
    return country["properties"].get("ADM0_A3") == "TWN"


def world(countries, provinces, islands):
    rings, own = [], []
    for feature in countries["features"]:
        for ring in outer_rings(feature["geometry"]):
            points = quantized(simplify_ring(ring, WORLD_TOLERANCE), WORLD_SCALE)
            if points:
                (own if is_taiwan(feature) else rings).append(points)
    # The 1:110m Taiwan is the main island alone, and its coast here runs over Kinmen. Each island of
    # Taiwan's beyond the main island's box, Kinmen, Matsu and Penghu among them, is a speck at this
    # scale: it is drawn as its 1:10m box rounded outward to the grid, which rounding can neither drop
    # nor move off its land. One inside another's box is that one's.
    main = [box(ring) for feature in countries["features"] if is_taiwan(feature) for ring in outer_rings(feature["geometry"])]
    specks = set()
    for feature in taiwan_counties(provinces) + taiwan_islands(islands):
        for ring in outer_rings(feature["geometry"]):
            if not any(overlaps(box(ring), b) for b in main):
                specks.add(outward(box(ring), WORLD_SCALE))
    kept = sorted(s for s in specks if not any(t != s and holds(t, s) for t in specks))
    own += [[(west, south), (east, south), (east, north), (west, north)] for west, south, east, north in kept]
    return [(LAND, points) for points in rings] + [(ISLAND, points) for points in own]


def east_asia(countries, provinces, islands):
    rings = []
    for feature in countries["features"]:
        if is_taiwan(feature):
            continue
        for ring in outer_rings(feature["geometry"]):
            cut = clip(simplify_ring(ring, EAST_ASIA_TOLERANCE), EAST_ASIA_REGION)
            points = quantized(cut, EAST_ASIA_SCALE) if cut else None
            if points:
                rings.append((LAND, points))
    # The 1:50m Taiwan is the main island and Kinmen. The rest, Matsu and Penghu among them, come from
    # the 1:10m counties and minor islands: each ring whose middle no ring already taken holds.
    own = [ring for feature in countries["features"] if is_taiwan(feature) for ring in outer_rings(feature["geometry"])]
    for feature in taiwan_counties(provinces) + taiwan_islands(islands):
        for ring in outer_rings(feature["geometry"]):
            if not any(inside(middle(ring), taken) for taken in own):
                own.append(ring)
    found = []
    for ring in own:
        points = quantized(simplify_ring(ring, EAST_ASIA_TAIWAN_TOLERANCE), EAST_ASIA_SCALE)
        if points:
            found.append(points)
    rings.extend((ISLAND, points) for points in sorted(found))
    return rings


def taiwan_counties(provinces):
    """Taiwan's counties and cities, sorted by name, so the file is the same from one run to the next."""
    counties = [f for f in provinces["features"] if f["properties"].get("adm0_a3") == "TWN"]
    return sorted(counties, key=lambda f: f["properties"].get("name_en") or "")


def taiwan_islands(islands):
    return [f for f in islands["features"] if f["properties"].get("sr_adm0_a3") == "TWN"]


def taiwan(countries, provinces, islands):
    rings = []
    for feature in countries["features"]:
        if is_taiwan(feature):
            continue
        for ring in outer_rings(feature["geometry"]):
            cut = clip(simplify_ring(ring, NEIGHBOR_TOLERANCE), TAIWAN_REGION)
            points = quantized(cut, TAIWAN_SCALE) if cut else None
            if points:
                rings.append((NEIGHBOR, points))
    boxes = []
    for feature in taiwan_counties(provinces):
        for ring in outer_rings(feature["geometry"]):
            boxes.append(box(ring))
            points = quantized(simplify_ring(ring, COUNTY_TOLERANCE), TAIWAN_SCALE)
            if points:
                rings.append((COUNTY, points))
    # The counties leave out Lienchiang (Matsu) and a few islets; the minor islands name them
    # Taiwan's. One whose box meets a county's is that county's, already drawn.
    found = []
    for feature in taiwan_islands(islands):
        for ring in outer_rings(feature["geometry"]):
            if not any(overlaps(box(ring), b) for b in boxes):
                points = quantized(simplify_ring(ring, COUNTY_TOLERANCE), TAIWAN_SCALE)
                if points:
                    found.append(points)
    rings.extend((ISLAND, points) for points in sorted(found))
    return rings


def box(ring):
    xs = [p[0] for p in ring]
    ys = [p[1] for p in ring]
    return min(xs), min(ys), max(xs), max(ys)


def overlaps(a, b):
    return not (a[2] < b[0] or a[0] > b[2] or a[3] < b[1] or a[1] > b[3])


def outward(bounds, scale):
    """[bounds] in units of 1/[scale] degree, rounded outward."""
    west, south, east, north = bounds
    return (math.floor(west * scale), math.floor(south * scale), math.ceil(east * scale), math.ceil(north * scale))


def holds(a, b):
    """Whether box [a] holds box [b] whole."""
    return a[0] <= b[0] and a[1] <= b[1] and a[2] >= b[2] and a[3] >= b[3]


def middle(ring):
    """The mean of a ring's points, which lies inside it for any island but a crescent."""
    return sum(p[0] for p in ring) / len(ring), sum(p[1] for p in ring) / len(ring)


def inside(point, ring):
    """Whether [point] lies inside [ring], by the crossings of a ray east from it."""
    x, y = point
    crossings = False
    for a, b in zip(ring, ring[1:] + ring[:1]):
        if (a[1] > y) != (b[1] > y) and x < (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]) + a[0]:
            crossings = not crossings
    return crossings


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("source_dir")
    parser.add_argument("--download", action="store_true", help="fetch the pinned files into SOURCE_DIR first")
    args = parser.parse_args()
    if args.download:
        download(args.source_dir)
    countries_110m = load(args.source_dir, "ne_110m_admin_0_countries.geojson")
    countries_50m = load(args.source_dir, "ne_50m_admin_0_countries.geojson")
    provinces = load(args.source_dir, "ne_10m_admin_1_states_provinces.geojson")
    islands = load(args.source_dir, "ne_10m_admin_0_scale_rank_minor_islands.geojson")
    write("world.tdmap", WORLD_SCALE, world(countries_110m, provinces, islands))
    write("east_asia.tdmap", EAST_ASIA_SCALE, east_asia(countries_50m, provinces, islands))
    write("taiwan.tdmap", TAIWAN_SCALE, taiwan(countries_50m, provinces, islands))


if __name__ == "__main__":
    main()
