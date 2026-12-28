#!/usr/bin/env python3
"""Makes the road file of a city from the answer of query.overpassql. Needs only Python 3.

    python3 scripts/roads/build.py roads.json geo/src/main/resources/maps/ljubljana.roads.gz

The file is text, one thing per line:

    kerbline-roads 1
    <where the data is from, and from when>
    <number of nodes>
    <latitude> <longitude>             in millionths of a degree
    <number of roads>
    <from> <to> <class> <access> <latitude> <longitude> ...
                                       the points between, as differences to the point before

A road is the piece of a street between two junctions. Access is a sum: 1 motor vehicles from `from` to `to`,
2 motor vehicles back, 4 bicycles there, 8 bicycles back.
"""
import gzip
import io
import json
import sys

CAR_THERE, CAR_BACK, BIKE_THERE, BIKE_BACK = 1, 2, 4, 8

MOTOR = {
    "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link",
    "tertiary", "tertiary_link", "unclassified", "residential", "living_street", "service",
}
NO_BICYCLES = {"motorway", "motorway_link", "trunk", "trunk_link"}
ASK_FOR_BICYCLES = {"pedestrian", "path"}
NO = {"no", "private", "agricultural", "permit", "customers"}
YES = {"yes", "designated", "permissive", "destination"}
NOT_A_STREET = {"driveway", "parking_aisle", "drive-through", "emergency_access"}


def access(tags):
    """Who may ride here, and in which direction."""
    kind = tags["highway"]
    # Vehicles are bicycles too.
    everybody = tags.get("vehicle", tags.get("access")) not in NO
    motor = tags.get("motorcar", tags.get("motor_vehicle", tags.get("vehicle")))
    car = kind in MOTOR and (motor in YES or (motor not in NO and everybody))
    bicycle = tags.get("bicycle")
    if kind in NO_BICYCLES or bicycle in NO or bicycle in {"use_sidepath", "dismount"}:
        bike = False
    elif kind in ASK_FOR_BICYCLES:
        bike = bicycle in YES
    else:
        bike = bicycle in YES or everybody

    oneway = tags.get("oneway")
    if oneway is None and (kind == "motorway" or tags.get("junction") in {"roundabout", "circular"}):
        oneway = "yes"
    there, back = oneway != "-1", oneway not in {"yes", "true", "1"}
    of_bikes = tags.get("oneway:bicycle")
    if of_bikes is None and any(tags.get("cycleway" + side, "").startswith("opposite") for side in ("", ":left", ":right")):
        of_bikes = "no"
    bike_there, bike_back = {
        "no": (True, True), "yes": (True, False), "-1": (False, True)}.get(of_bikes, (there, back))
    return (car and there) * CAR_THERE | (car and back) * CAR_BACK \
        | (bike and bike_there) * BIKE_THERE | (bike and bike_back) * BIKE_BACK


def split(ways):
    """Cuts streets at junctions."""
    uses = {}
    for way in ways:
        nodes = way["nodes"]
        for node in nodes:
            uses[node] = uses.get(node, 0) + 1
        for node in (nodes[0], nodes[-1]):
            uses[node] += 1
    for way in ways:
        may, kind, piece = access(way["tags"]), way["tags"]["highway"].removesuffix("_link"), []
        for node in way["nodes"]:
            piece.append(node)
            if len(piece) > 1 and uses[node] > 1:
                yield piece[0], piece[-1], kind, may, piece[1:-1]
                piece = [node]


def turned(may):
    return (may & 5) << 1 | (may & 10) >> 1


def joined(roads):
    """Puts two pieces together where nothing else begins, so that a node is a junction."""
    at = {}
    pieces = dict(enumerate(roads))
    for number, (start, end, *_) in pieces.items():
        at.setdefault(start, set()).add(number)
        at.setdefault(end, set()).add(number)
    for node, numbers in at.items():
        if len(numbers) != 2:
            continue
        first, second = sorted(numbers)
        a, b = pieces[first], pieces[second]
        if a[0] == a[1] or b[0] == b[1]:
            continue
        if a[1] != node:
            a = (a[1], a[0], a[2], turned(a[3]), a[4][::-1])
        if b[0] != node:
            b = (b[1], b[0], b[2], turned(b[3]), b[4][::-1])
        if a[2:4] != b[2:4]:
            continue
        pieces[first] = (a[0], b[1], a[2], a[3], a[4] + [node] + b[4])
        del pieces[second]
        at[b[1]].discard(second)
        at[b[1]].add(first)
    return list(pieces.values())


def main(source, target):
    with open(source, encoding="utf-8") as file:
        answer = json.load(file)
    places = {e["id"]: (round(e["lat"] * 1e6), round(e["lon"] * 1e6)) for e in answer["elements"] if e["type"] == "node"}
    ways = [e for e in answer["elements"]
            if e["type"] == "way" and e["tags"].get("service") not in NOT_A_STREET and access(e["tags"])]
    roads = joined(list(split(ways)))

    numbers = {}
    for start, end, *_ in roads:
        numbers.setdefault(start, len(numbers))
        numbers.setdefault(end, len(numbers))
    text = io.StringIO()
    text.write("kerbline-roads 1\n")
    text.write(f"© OpenStreetMap contributors, ODbL 1.0, {answer['osm3s']['timestamp_osm_base']}\n")
    text.write(f"{len(numbers)}\n")
    for node in numbers:
        text.write("%d %d\n" % places[node])
    text.write(f"{len(roads)}\n")
    for start, end, kind, may, between in roads:
        text.write(f"{numbers[start]} {numbers[end]} {kind} {may}")
        before = places[start]
        for node in between:
            here = places[node]
            text.write(f" {here[0] - before[0]} {here[1] - before[1]}")
            before = here
        text.write("\n")
    with open(target, "wb") as file:
        # Without a name and a time in it, the same data is the same file.
        with gzip.GzipFile(filename="", fileobj=file, mode="wb", compresslevel=9, mtime=0) as packed:
            packed.write(text.getvalue().encode())
    print(f"{len(numbers)} nodes, {len(roads)} roads")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
