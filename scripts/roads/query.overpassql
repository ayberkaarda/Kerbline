// The streets of Ljubljana inside of the ring road. Run it at https://overpass-turbo.eu or against the API:
//   curl --data-urlencode data@scripts/roads/query.overpassql https://overpass-api.de/api/interpreter -o roads.json
[out:json][timeout:120][bbox:46.018,14.445,46.090,14.565];
way["highway"~"^(motorway|motorway_link|trunk|trunk_link|primary|primary_link|secondary|secondary_link|tertiary|tertiary_link|unclassified|residential|living_street|service|cycleway|pedestrian|track|path)$"]["area"!="yes"];
out body;
>;
out skel qt;
