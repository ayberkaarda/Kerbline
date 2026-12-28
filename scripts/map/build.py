#!/usr/bin/env python3
"""Makes the map that the console draws. Needs only Python 3.

    python3 scripts/map/build.py geo/src/main/resources/maps/ljubljana.roads.gz ground.json \
        web/src/map/ljubljana.map.json

The streets come from the road file that the server rides on, so a way always follows a street of the map. Water, green
and the names of districts come from the answer of query.overpassql.

The result is JSON. Places are whole hundred-thousandths of a degree, which is about a meter. A line is one list of
numbers: latitude and longitude of its first point, then the difference of each point to the one before.
"""
import gzip
import json
import math
import sys

UNIT = 100_000
METERS = 1.11  # one unit of latitude
KINDS = {
    "motorway": "major", "trunk": "major", "primary": "major",
    "secondary": "main", "tertiary": "main",
    "unclassified": "minor", "residential": "minor", "living_street": "minor", "pedestrian": "minor",
    "service": "small", "cycleway": "small", "track": "small", "path": "small",
}
SMALLEST_GREEN, SMALLEST_WATER = 12_000, 3_000  # square meters
BEYOND = 0.2  # of the box of the streets, on each side


def read_roads(path):
    """The pieces between two junctions, as (kind, from, to, points)."""
    with gzip.open(path, "rt", encoding="utf-8") as file:
        assert file.readline().strip() == "kerbline-roads 1"
        source = file.readline().strip()
        nodes = [tuple(map(int, file.readline().split())) for _ in range(int(file.readline()))]
        pieces = []
        for _ in range(int(file.readline())):
            start, end, kind, _, *steps = file.readline().split()
            here = nodes[int(start)]
            points = [here]
            for north, east in zip(steps[::2], steps[1::2]):
                here = here[0] + int(north), here[1] + int(east)
                points.append(here)
            points.append(nodes[int(end)])
            pieces.append((KINDS[kind], int(start), int(end), points))
    return source, nodes, pieces


def heading(a, b):
    return math.atan2((b[1] - a[1]) * math.cos(math.radians(a[0] / 1e6)), b[0] - a[0])


def chains(pieces):
    """Puts pieces of one kind together as long as the street goes on, always the straightest way."""
    at = {}
    for number, (_, start, end, _) in enumerate(pieces):
        at.setdefault(start, []).append(number)
        at.setdefault(end, []).append(number)
    used = [False] * len(pieces)

    def go_on(points, node):
        while True:
            back = heading(points[-1], points[-2])
            best = None
            for number in at[node]:
                if used[number]:
                    continue
                _, start, end, more = pieces[number]
                if start != node:
                    more = more[::-1]
                turn = abs(math.remainder(heading(more[0], more[1]) - back, math.tau))
                if best is None or turn > best[0]:
                    best = turn, number, more, end if start == node else start
            if best is None or best[0] < math.pi / 3:
                return points
            used[best[1]] = True
            points = points + best[2][1:]
            node = best[3]

    for number, (_, start, end, points) in enumerate(pieces):
        if not used[number]:
            used[number] = True
            yield go_on(go_on(points, end)[::-1], start)


def simplified(points, tolerance):
    """Leaves out points that are less than some meters beside the line without them."""
    if len(points) < 3:
        return points
    east = math.cos(math.radians(points[0][0] / 1e6))
    flat = [(lat / 1e6 * 111_000, lon / 1e6 * 111_000 * east) for lat, lon in points]
    keep = {0, len(points) - 1}
    todo = [(0, len(points) - 1)]
    while todo:
        first, last = todo.pop()
        (ay, ax), (by, bx) = flat[first], flat[last]
        length = math.hypot(bx - ax, by - ay)
        far, where = tolerance, None
        for i in range(first + 1, last):
            y, x = flat[i]
            if length == 0:
                off = math.hypot(x - ax, y - ay)
            else:
                along = max(0, min(1, ((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / length ** 2))
                off = math.hypot(x - ax - along * (bx - ax), y - ay - along * (by - ay))
            if off > far:
                far, where = off, i
        if where is not None:
            keep.add(where)
            todo += [(first, where), (where, last)]
    return [points[i] for i in sorted(keep)]


def packed(points):
    """Whole units, and differences after the first point."""
    whole = []
    for lat, lon in points:
        here = round(lat / 1e6 * UNIT), round(lon / 1e6 * UNIT)
        if not whole or here != whole[-1]:
            whole.append(here)
    if len(whole) < 2:
        return None
    line = list(whole[0])
    for before, here in zip(whole, whole[1:]):
        line += [here[0] - before[0], here[1] - before[1]]
    return line


def rings(parts):
    """Puts the parts of a border together."""
    parts = [part for part in parts if len(part) > 1]
    while parts:
        ring = parts.pop()
        while ring[0] != ring[-1]:
            for i, part in enumerate(parts):
                if part[0] == ring[-1]:
                    ring = ring + part[1:]
                elif part[-1] == ring[-1]:
                    ring = ring + part[::-1][1:]
                else:
                    continue
                del parts[i]
                break
            else:
                break
        if ring[0] == ring[-1]:
            yield ring


def cut(ring, box):
    """What is left of an area inside the box."""
    south, west, north, east = box
    for axis, edge, sign in ((0, south, 1), (0, north, -1), (1, west, 1), (1, east, -1)):
        result = []
        for a, b in zip(ring, ring[1:] + ring[:1]):
            a_in, b_in = sign * (a[axis] - edge) >= 0, sign * (b[axis] - edge) >= 0
            if a_in:
                result.append(a)
            if a_in != b_in:
                part = (edge - a[axis]) / (b[axis] - a[axis])
                result.append((a[0] + part * (b[0] - a[0]), a[1] + part * (b[1] - a[1])))
        ring = result
        if not ring:
            return []
    return ring + ring[:1]


def wider(box):
    """The console shows a little more than the streets, and the green must not end with them."""
    south, west, north, east = box
    up, right = (north - south) * BEYOND, (east - west) * BEYOND
    return south - up, west - right, north + up, east + right


def size(ring):
    """Square meters."""
    twice = sum(a[1] * b[0] - b[1] * a[0] for a, b in zip(ring, ring[1:]))
    return abs(twice) / 2 / 1e12 * 111_000 ** 2 * math.cos(math.radians(ring[0][0] / 1e6))


def micro(geometry):
    return [(round(p["lat"] * 1e6), round(p["lon"] * 1e6)) for p in geometry]


def ground(elements, box):
    """Areas as lists of rings, where a ring inside of another one is a hole. Then rivers as lines, and names."""
    areas = {"water": [], "green": []}
    rivers, places = [], []
    for element in elements:
        tags = element["tags"]
        if element["type"] == "node":
            places.append({"name": tags["name"], "kind": tags["place"],
                           "at": [round(element["lat"], 5), round(element["lon"], 5)]})
            continue
        if "waterway" in tags:
            line = packed(simplified(micro(element["geometry"]), 3))
            if line:
                rivers.append(line)
            continue
        kind = "water" if tags.get("natural") == "water" else "green"
        if element["type"] == "way":
            borders = [micro(element["geometry"])]
        else:
            borders = [micro(m["geometry"]) for m in element["members"] if m["type"] == "way" and "geometry" in m]
        smallest = SMALLEST_WATER if kind == "water" else SMALLEST_GREEN
        inside = [cut(ring, box) for ring in rings(borders)]
        area = [packed(simplified(ring, 3)) for ring in inside if ring and size(ring) >= smallest]
        if any(area):
            areas[kind].append([ring for ring in area if ring])
    return areas["water"], areas["green"], rivers, sorted(places, key=lambda place: place["name"])


def main(roads, answer, target):
    source, nodes, pieces = read_roads(roads)
    box = (min(n[0] for n in nodes), min(n[1] for n in nodes), max(n[0] for n in nodes), max(n[1] for n in nodes))
    streets = {}
    for kind, tolerance in (("major", 1.5), ("main", 1.5), ("minor", 1.5), ("small", 2.5)):
        lines = chains([piece for piece in pieces if piece[0] == kind])
        streets[kind] = [line for line in (packed(simplified(points, tolerance)) for points in lines) if line]
    with open(answer, encoding="utf-8") as file:
        water, green, rivers, places = ground(json.load(file)["elements"], wider(box))
    city = {
        "source": source,
        "box": [round(edge / 1e6, 5) for edge in box],
        "places": places,
        "water": water, "rivers": rivers, "green": green,
        "streets": streets,
    }
    text = json.dumps(city, ensure_ascii=False, separators=(",", ":")) + "\n"
    with open(target, "w", encoding="utf-8", newline="\n") as file:
        file.write(text)
    print(", ".join(f"{len(lines)} {kind}" for kind, lines in streets.items()),
          f"streets, {len(water)} waters, {len(rivers)} rivers, {len(green)} greens, {len(places)} places,",
          f"{len(text) // 1024} KB, {len(gzip.compress(text.encode(), 6)) // 1024} KB compressed")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
