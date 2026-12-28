# The streets of Ljubljana

`ljubljana.roads.gz` contains information from [OpenStreetMap](https://www.openstreetmap.org/copyright), © OpenStreetMap contributors. This file, and every other database that is made from it, is available under the [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/). The MIT license of this repository does not apply to it.

The second line of the file says when the data was taken. To make it again, or for another city, change the box in `scripts/roads/query.overpassql` and run:

```bash
curl --data-urlencode data@scripts/roads/query.overpassql https://overpass-api.de/api/interpreter -o roads.json
python3 scripts/roads/build.py roads.json geo/src/main/resources/maps/ljubljana.roads.gz
```
