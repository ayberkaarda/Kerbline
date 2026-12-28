import type { Point } from './projection';

/** Where a point is closest to a line: behind which corner, the point itself, and how many meters away. */
function closest(line: Point[], { x, y }: Point) {
  let best = { corner: 0, at: line[0] ?? { x, y }, away: Infinity };
  for (let i = 1; i < line.length; i++) {
    const a = line[i - 1] as Point;
    const b = line[i] as Point;
    const length = (b.x - a.x) ** 2 + (b.y - a.y) ** 2;
    const along =
      length === 0
        ? 0
        : Math.min(Math.max(((x - a.x) * (b.x - a.x) + (y - a.y) * (b.y - a.y)) / length, 0), 1);
    const at = { x: a.x + along * (b.x - a.x), y: a.y + along * (b.y - a.y) };
    const away = Math.hypot(x - at.x, y - at.y);
    if (away < best.away) best = { corner: i, at, away };
  }
  return best;
}

/** What is still ahead of somebody who rides along a line. */
export function ahead(line: Point[], place: Point): Point[] {
  if (line.length < 2) return line;
  const { corner, at } = closest(line, place);
  return [place, at, ...line.slice(corner)];
}

/** How many meters somebody is beside a line. */
export const beside = (line: Point[], place: Point): number =>
  line.length < 2 ? 0 : closest(line, place).away;
