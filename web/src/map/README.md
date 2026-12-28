# The map of the console

`ljubljana.map.json` contains information from [OpenStreetMap](https://www.openstreetmap.org/copyright), © OpenStreetMap contributors. This file, and every other database that is made from it, is available under the [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/). The MIT license of this repository does not apply to it.

The streets come from the road file of the server, so make this one again whenever that one is new. For another city, change the box in `scripts/map/query.overpassql` too. Then run:

```bash
curl --data-urlencode data@scripts/map/query.overpassql https://overpass-api.de/api/interpreter -o ground.json
python3 scripts/map/build.py geo/src/main/resources/maps/ljubljana.roads.gz ground.json web/src/map/ljubljana.map.json
```
