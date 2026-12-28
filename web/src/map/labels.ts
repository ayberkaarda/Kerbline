import type { Point, Size } from './projection';

/** One way to put a label next to its place: how far its top left corner is from there. */
export interface Spot extends Point {
  name: string;
}

export interface Label {
  at: Point;
  /** From the most to the least complete form. */
  forms: Size[];
  spots: (form: Size) => Spot[];
  /** Lower comes first and gets the better place. */
  rank: number;
  /** How many pixels it wants for itself on each side. */
  room?: number;
  /** Whether it may cover couriers and stops if there is no free place, because nobody must miss it. */
  insists?: boolean;
  /** Where it is now. It stays there if it can, so that nothing jumps around. */
  current: Placed | null;
}

export interface Placed {
  form: number;
  spot: Spot;
}

export interface Rect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

/** What is on the map already. Something soft can be covered by a label that insists. */
export interface Taken extends Rect {
  soft?: boolean;
}

const GAP = 3;

const overlaps = (a: Rect, b: Rect) =>
  a.left < b.right + GAP && b.left < a.right + GAP && a.top < b.bottom + GAP && b.top < a.bottom + GAP;

/** Beside, above and below something round. */
export const spotsAround =
  (radius: number) =>
  ({ width, height }: Size): Spot[] => [
    { name: 'right', x: radius, y: -height / 2 },
    { name: 'left', x: -radius - width, y: -height / 2 },
    { name: 'below', x: -width / 2, y: radius },
    { name: 'above', x: -width / 2, y: -radius - height },
    { name: 'below right', x: radius * 0.6, y: radius * 0.6 },
    { name: 'below left', x: -radius * 0.6 - width, y: radius * 0.6 },
    { name: 'above right', x: radius * 0.6, y: -radius * 0.6 - height },
    { name: 'above left', x: -radius * 0.6 - width, y: -radius * 0.6 - height },
  ];

/** On a post, which can be longer if the space above the place is taken. */
export const spotsOnPost = ({ width, height }: Size): Spot[] =>
  [22, 22 + height + 6, 22 + 2 * (height + 6)].flatMap((post) => [
    { name: `post ${post}`, x: -14, y: -post - height },
    { name: `post ${post}`, x: 14 - width, y: -post - height },
  ]);

/** Only right on the place, for names of districts. */
export const spotOnPlace = ({ width, height }: Size): Spot[] => [
  { name: 'on', x: -width / 2, y: -height / 2 },
];

/**
 * Finds a spot for each label where it covers nothing, or null if there is none. The order of the answers is the order
 * of the labels.
 */
export function place(labels: Label[], taken: Taken[], size: Size): (Placed | null)[] {
  const answers: (Placed | null)[] = labels.map(() => null);
  const rects: Taken[] = [...taken];
  const order = labels.map((_, i) => i).sort((a, b) => (labels[a]?.rank ?? 0) - (labels[b]?.rank ?? 0));
  for (const i of order) {
    const label = labels[i] as Label;
    const { at } = label;
    if (at.x < 0 || at.y < 0 || at.x > size.width || at.y > size.height) continue;
    const tries = label.forms.map((_, form) => ({ form, over: false }));
    if (label.insists) tries.push(...tries.map(({ form }) => ({ form, over: true })).reverse());
    find: for (const { form, over } of tries) {
      const box = label.forms[form] as Size;
      const spots = label.spots(box);
      const now = label.current;
      if (now?.form === form) {
        const same = spots.find(
          ({ name, x }) => name === now.spot.name && Math.sign(x) === Math.sign(now.spot.x),
        );
        if (same) spots.unshift(same);
      }
      for (const spot of spots) {
        const rect = {
          left: at.x + spot.x,
          top: at.y + spot.y,
          right: at.x + spot.x + box.width,
          bottom: at.y + spot.y + box.height,
        };
        if (rect.left < 4 || rect.top < 4 || rect.right > size.width - 4 || rect.bottom > size.height - 4) {
          continue;
        }
        const room = label.room ?? 0;
        const wide = {
          left: rect.left - room,
          top: rect.top - room / 2,
          right: rect.right + room,
          bottom: rect.bottom + room / 2,
        };
        // The post counts too, but it ends at a place where something may stand.
        const post = spot.name.startsWith('post')
          ? { left: at.x - 1, top: rect.bottom, right: at.x + 1, bottom: at.y - 12 }
          : null;
        if (
          rects.some(
            (other) =>
              (!(over && other.soft) && overlaps(wide, other)) ||
              (post !== null && !other.soft && overlaps(post, other)),
          )
        ) {
          continue;
        }
        rects.push(rect);
        if (post) rects.push(post);
        answers[i] = { form, spot };
        break find;
      }
    }
  }
  return answers;
}
