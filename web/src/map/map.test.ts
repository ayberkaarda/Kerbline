import { describe, expect, it } from 'vitest';
import { type Label, place, spotsAround, spotsOnPost } from './labels';
import { around, fit, projection, toCity, toScreen, within, zoomed } from './projection';
import { ahead, beside } from './way';

const city = { left: 0, top: 0, right: 9_000, bottom: 8_000 };
const size = { width: 1_200, height: 700 };

describe('projection', () => {
  const project = projection(46.09, 14.44);

  it('counts meters to the east and to the south', () => {
    expect(project({ latitude: 46.09, longitude: 14.44 })).toEqual({ x: 0, y: 0 });
    const { x, y } = project({ latitude: 46.08, longitude: 14.45 });
    // One hundredth of a degree is 1.11 km, and in Ljubljana only 0.77 km from west to east.
    expect(y).toBeCloseTo(1_112, 0);
    expect(x).toBeGreaterThan(765);
    expect(x).toBeLessThan(778);
  });

  it('finds the way back from the screen', () => {
    const view = { x: 4_000, y: 3_000, scale: 0.2 };
    const point = { x: 4_321, y: 2_987 };
    const back = toCity(view, size, toScreen(view, size, point));
    expect(back.x).toBeCloseTo(point.x);
    expect(back.y).toBeCloseTo(point.y);
  });

  it('has no box around nothing', () => {
    expect(around([])).toBeNull();
  });
});

describe('the view', () => {
  it('shows a whole box and leaves room at the edges', () => {
    const box = { left: 3_000, top: 3_000, right: 5_000, bottom: 4_000 };
    const padding = { top: 60, right: 70, bottom: 60, left: 70 };
    const view = fit(box, size, padding, city);
    const from = toScreen(view, size, { x: box.left, y: box.top });
    const to = toScreen(view, size, { x: box.right, y: box.bottom });
    expect(Math.min(from.x, from.y)).toBeGreaterThanOrEqual(60 - 0.01);
    expect(to.x).toBeLessThanOrEqual(size.width - 70 + 0.01);
    expect(to.y).toBeLessThanOrEqual(size.height - 60 + 0.01);
  });

  it('shows both ends of the city, however wide the map is', () => {
    const wide = { width: 1_900, height: 420 };
    const box = { left: 4_000, top: 100, right: 4_100, bottom: 7_900 };
    const view = fit(box, wide, { top: 0, right: 0, bottom: 0, left: 0 }, city);
    expect(toScreen(view, wide, { x: box.left, y: box.top }).y).toBeGreaterThanOrEqual(0);
    expect(toScreen(view, wide, { x: box.right, y: box.bottom }).y).toBeLessThanOrEqual(wide.height);
  });

  it('never leaves the city', () => {
    const far = within({ x: 90_000, y: -5_000, scale: 0.5 }, size, city);
    expect(far.x + size.width / 2 / far.scale).toBeCloseTo(city.right);
    expect(far.y - size.height / 2 / far.scale).toBeCloseTo(city.top);
  });

  it('keeps the point under the mouse where it is', () => {
    const view = { x: 4_000, y: 4_000, scale: 0.3 };
    const mouse = { x: 300, y: 200 };
    const before = toCity(view, size, mouse);
    const after = toCity(zoomed(view, size, mouse, 1.5, city), size, mouse);
    expect(after.x).toBeCloseTo(before.x);
    expect(after.y).toBeCloseTo(before.y);
  });
});

describe('a way', () => {
  const line = [
    { x: 0, y: 0 },
    { x: 100, y: 0 },
    { x: 100, y: 100 },
  ];

  it('begins at the courier and leaves out what is behind', () => {
    expect(ahead(line, { x: 60, y: 4 })).toEqual([
      { x: 60, y: 4 },
      { x: 60, y: 0 },
      { x: 100, y: 0 },
      { x: 100, y: 100 },
    ]);
  });
  it('knows how far somebody is beside it', () => {
    expect(beside(line, { x: 50, y: 30 })).toBe(30);
  });
});

describe('labels', () => {
  const label = (x: number, y: number, more: Partial<Label> = {}): Label => ({
    at: { x, y },
    forms: [{ width: 100, height: 24 }],
    spots: spotsAround(20),
    rank: 0,
    current: null,
    ...more,
  });

  it('go to another side if one is taken', () => {
    const taken = [{ left: 215, top: 80, right: 260, bottom: 120 }];
    expect(place([label(200, 100)], taken, size)[0]?.spot.name).toBe('left');
  });
  it('are left out if there is no room, the least important first', () => {
    const many = Array.from({ length: 30 }, (_, i) => label(200, 100, { rank: 30 - i }));
    const placed = place(many, [], size);
    expect(placed.at(-1)).not.toBeNull();
    expect(placed[0]).toBeNull();
  });
  it('stay where they are as long as they can', () => {
    const [first] = place([label(200, 100)], [{ left: 215, top: 80, right: 260, bottom: 120 }], size);
    expect(place([label(200, 100, { current: first ?? null })], [], size)[0]?.spot.name).toBe('left');
  });
  it('get a longer post if something stands in the way', () => {
    const sign = label(200, 300, { spots: spotsOnPost });
    const short = place([sign], [], size)[0];
    const long = place([sign], [{ left: 100, top: 250, right: 300, bottom: 276, soft: true }], size)[0];
    expect(long?.spot.y).toBeLessThan(short?.spot.y ?? 0);
  });
  it('cover a courier only if nobody must miss them', () => {
    const everywhere = [{ left: 0, top: 0, right: size.width, bottom: size.height }];
    const soft = everywhere.map((rect) => ({ ...rect, soft: true }));
    const sign = label(200, 300, { spots: spotsOnPost });
    expect(place([sign], soft, size)[0]).toBeNull();
    expect(place([{ ...sign, insists: true }], soft, size)[0]).not.toBeNull();
    expect(place([{ ...sign, insists: true }], everywhere, size)[0]).toBeNull();
  });
});
