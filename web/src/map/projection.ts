/** A place as the API gives it. */
export interface Place {
  latitude: number;
  longitude: number;
}

/** Meters to the east and to the south of a corner of the city. Flat is right enough for ten kilometers. */
export interface Point {
  x: number;
  y: number;
}

export interface Box {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

/** What part of the city is on the screen: the point in the middle, and pixels per meter. */
export interface View extends Point {
  scale: number;
}

export interface Size {
  width: number;
  height: number;
}

const METERS = 111_195;
/** Closer than this nothing new can be seen. */
export const CLOSEST = 1.6;

/** Turns degrees into meters, seen from the north-west corner of the map. */
export function projection(north: number, west: number) {
  const east = METERS * Math.cos(((north - 0.05) * Math.PI) / 180);
  return ({ latitude, longitude }: Place): Point => ({
    x: (longitude - west) * east,
    y: (north - latitude) * METERS,
  });
}

/** The box around some points, or null if there are none. */
export function around(points: Iterable<Point>): Box | null {
  const box = { left: Infinity, top: Infinity, right: -Infinity, bottom: -Infinity };
  for (const { x, y } of points) {
    box.left = Math.min(box.left, x);
    box.right = Math.max(box.right, x);
    box.top = Math.min(box.top, y);
    box.bottom = Math.max(box.bottom, y);
  }
  return box.left > box.right ? null : box;
}

export const toScreen = (view: View, size: Size, { x, y }: Point): Point => ({
  x: (x - view.x) * view.scale + size.width / 2,
  y: (y - view.y) * view.scale + size.height / 2,
});

export const toCity = (view: View, size: Size, { x, y }: Point): Point => ({
  x: (x - size.width / 2) / view.scale + view.x,
  y: (y - size.height / 2) / view.scale + view.y,
});

/** Keeps the view inside the city, so that nobody gets lost beyond the last street. */
export function within(view: View, size: Size, city: Box): View {
  const wide = size.width / (city.right - city.left);
  const high = size.height / (city.bottom - city.top);
  // A little more than the whole width, and on a wide map as far as it takes to see both ends of the city.
  const farthest = Math.min(0.72 * Math.max(wide, high), wide, high);
  const scale = Math.min(Math.max(view.scale, farthest), Math.max(CLOSEST, farthest));
  const between = (value: number, from: number, to: number, visible: number) =>
    to - from <= visible ? (from + to) / 2 : Math.min(Math.max(value, from + visible / 2), to - visible / 2);
  return {
    scale,
    x: between(view.x, city.left, city.right, size.width / scale),
    y: between(view.y, city.top, city.bottom, size.height / scale),
  };
}

export interface Padding {
  top: number;
  right: number;
  bottom: number;
  left: number;
}

/** The closest view that shows the whole box, with some room for signs at the edges. */
export function fit(box: Box, size: Size, padding: Padding, city: Box, closest = 0.55): View {
  const width = Math.max(size.width - padding.left - padding.right, 1);
  const height = Math.max(size.height - padding.top - padding.bottom, 1);
  const scale = Math.min(
    width / Math.max(box.right - box.left, 1),
    height / Math.max(box.bottom - box.top, 1),
    closest,
  );
  return within(
    {
      scale,
      x: (box.left + box.right) / 2 + (padding.right - padding.left) / 2 / scale,
      y: (box.top + box.bottom) / 2 + (padding.bottom - padding.top) / 2 / scale,
    },
    size,
    city,
  );
}

/** Zooms in or out around a point of the screen, which stays where it is. */
export function zoomed(view: View, size: Size, at: Point, factor: number, city: Box): View {
  const scale = within({ ...view, scale: view.scale * factor }, size, city).scale;
  const held = toCity(view, size, at);
  return within(
    {
      scale,
      x: held.x - (at.x - size.width / 2) / scale,
      y: held.y - (at.y - size.height / 2) / scale,
    },
    size,
    city,
  );
}
