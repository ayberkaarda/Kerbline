// Water, green and the names of districts around the box of scripts/roads/query.overpassql, a fifth wider on each side
// so that the map does not end at the last street. Run it against the API:
//   curl --data-urlencode data@scripts/map/query.overpassql https://overpass-api.de/api/interpreter -o ground.json
[out:json][timeout:120][bbox:46.003,14.421,46.105,14.589];
(
  way["natural"="water"];
  relation["natural"="water"];
  way["waterway"~"^(river|canal)$"]["tunnel"!~"."];
  way["leisure"="park"];
  relation["leisure"="park"];
  way["landuse"="forest"];
  relation["landuse"="forest"];
  way["natural"="wood"];
  relation["natural"="wood"];
  node["place"~"^(suburb|quarter|neighbourhood)$"]["name"];
);
out geom;
