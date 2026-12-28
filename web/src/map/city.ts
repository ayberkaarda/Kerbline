import url from './ljubljana.map.json?url';
import { type Box, type Place, type Point, projection } from './projection';

type Line = number[];

/** What scripts/map/build.py writes. */
export interface CityFile {
  source: string;
  box: [south: number, west: number, north: number, east: number];
  places: { name: string; kind: string; at: [latitude: number, longitude: number] }[];
  water: Line[][];
  rivers: Line[];
  green: Line[][];
  streets: Record<StreetKind, Line[]>;
}

export type StreetKind = 'major' | 'main' | 'minor' | 'small';

/** Lines that are close to each other, so that only what is on the screen has to be drawn. */
export interface Tile {
  box: Box;
  path: Path2D;
}

export interface District {
  name: string;
  rank: number;
  at: Point;
}

export interface City {
  project: (place: Place) => Point;
  box: Box;
  districts: District[];
  water: Tile[];
  rivers: Tile[];
  green: Tile[];
  streets: Record<StreetKind, Tile[]>;
}

const UNIT = 100_000;
const TILE = 1_200;
const RANKS = ['suburb', 'quarter', 'neighbourhood'];

/** The points of a line that is stored as steps. */
export function unpacked(line: Line, project: City['project']): Point[] {
  const points: Point[] = [];
  let latitude = 0;
  let longitude = 0;
  for (let i = 0; i + 1 < line.length; i += 2) {
    latitude += line[i] as number;
    longitude += line[i + 1] as number;
    points.push(project({ latitude: latitude / UNIT, longitude: longitude / UNIT }));
  }
  return points;
}

function draw(path: Path2D, points: Point[], box: Box) {
  points.forEach(({ x, y }, i) => {
    if (i === 0) path.moveTo(x, y);
    else path.lineTo(x, y);
    box.left = Math.min(box.left, x);
    box.right = Math.max(box.right, x);
    box.top = Math.min(box.top, y);
    box.bottom = Math.max(box.bottom, y);
  });
}

const emptyTile = (): Tile => ({
  path: new Path2D(),
  box: { left: Infinity, top: Infinity, right: -Infinity, bottom: -Infinity },
});

export function readCity(file: CityFile): City {
  const [south, west, north, east] = file.box;
  const project = projection(north, west);
  const end = project({ latitude: south, longitude: east });

  const tiles = (lines: Line[]): Tile[] => {
    const found = new Map<string, Tile>();
    for (const line of lines) {
      const points = unpacked(line, project);
      const middle = points[points.length >> 1] as Point;
      const key = `${Math.floor(middle.x / TILE)} ${Math.floor(middle.y / TILE)}`;
      let tile = found.get(key);
      if (!tile) found.set(key, (tile = emptyTile()));
      draw(tile.path, points, tile.box);
    }
    return [...found.values()];
  };
  const areas = (all: Line[][]): Tile[] =>
    all.map((rings) => {
      const tile = emptyTile();
      for (const ring of rings) draw(tile.path, unpacked(ring, project), tile.box);
      return tile;
    });

  return {
    project,
    box: { left: 0, top: 0, right: end.x, bottom: end.y },
    districts: file.places.map(({ name, kind, at: [latitude, longitude] }) => ({
      name,
      rank: Math.max(RANKS.indexOf(kind), 0),
      at: project({ latitude, longitude }),
    })),
    water: areas(file.water),
    rivers: tiles(file.rivers),
    green: areas(file.green),
    streets: {
      major: tiles(file.streets.major),
      main: tiles(file.streets.main),
      minor: tiles(file.streets.minor),
      small: tiles(file.streets.small),
    },
  };
}

let loading: Promise<City> | null = null;

/** The map is the same for the whole time that the console is open. */
export function loadCity(): Promise<City> {
  loading ??= fetch(url)
    .then((response) => {
      if (!response.ok) throw new Error(`The map could not be loaded (${response.status}).`);
      return response.json() as Promise<CityFile>;
    })
    .then(readCity)
    .catch((error: unknown) => {
      loading = null;
      throw error;
    });
  return loading;
}

/** The district that somebody is in or near, for a person who knows the city. */
export function districtOf(city: City, place: Place): string | null {
  const { x, y } = city.project(place);
  let best: District | null = null;
  let away = 1_500;
  for (const district of city.districts) {
    // Neighbourhoods are often single blocks that few people know by name.
    if (district.rank > 1) continue;
    const distance = Math.hypot(district.at.x - x, district.at.y - y);
    if (distance < away) {
      best = district;
      away = distance;
    }
  }
  return best?.name ?? null;
}
