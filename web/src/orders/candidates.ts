import type { Assignment, Candidate, Courier, Order } from '../api/client';
import { clock, minutesBetween } from '../ui/time';
import { gaveUp, units } from '../ui/words';

/** What a minute of each kind counts in a plan (docs/adr/0008). The API gives minutes and the weighted total. */
export const WEIGHTS = { riding: 1, waiting: 0.5, delay: 0.5, tight: 2, late: 10 } as const;

export type Term = keyof typeof WEIGHTS;

export const TERMS: Record<Term, string> = {
  riding: 'Extra riding',
  waiting: 'Waiting',
  delay: 'Delay to others',
  tight: 'Tight promise',
  late: 'Late',
};

/** Minutes of one kind times their weight, so that a row adds up to its total. */
export const weighted = ({ cost }: Candidate, term: Term) => (cost ? cost[term] * WEIGHTS[term] : 0);

/** One decimal, and never a minus in front of a zero. */
export const points = (cost: number) => (Math.abs(cost) < 0.05 ? 0 : cost).toFixed(1);

export const isValid = ({ obstacle, cost }: Candidate) => obstacle === null && cost !== null;

const isTooSmall = (courier: Courier | undefined, { size }: Order) =>
  courier !== undefined && courier.capacity < size;

/**
 * A dispatcher can insist on everything that is possible (docs/adr/0011). Somebody without a signal can be right at the
 * shop, and the server says nothing about them but that.
 */
export const canBeChosen = ({ obstacle, cost }: Candidate, order: Order, courier?: Courier) =>
  obstacle === 'SIGNAL_LOST' ? !isTooSmall(courier, order) : obstacle !== 'TOO_BIG' && cost !== null;

const capital = (text: string) => text.charAt(0).toUpperCase() + text.slice(1);
const whole = (minutes: number) => Math.max(Math.round(minutes), 1);
const min = (minutes: number) =>
  Math.round(minutes) === 0 && minutes > 0 ? 'under 1 min' : `${Math.round(minutes)} min`;

/** Late by the clock: an arrival at 19:15 for a promise until 19:13 is 2 minutes late, whatever the seconds say. */
const lateBy = ({ deliveryAt, obstacleMinutes }: Candidate, order: Order) =>
  deliveryAt ? Math.max(minutesBetween(order.dueUntil, deliveryAt), 1) : whole(obstacleMinutes);

/**
 * Why somebody is out, in a few words. The minutes of BREAKS_PROMISE are only those that this order adds, because the
 * other one may have been late before.
 */
export function obstacle(candidate: Candidate, order: Order, courier?: Courier): string | null {
  switch (candidate.obstacle) {
    case null:
      return null;
    case 'TOO_BIG':
      return courier ? `Holds ${courier.capacity}, needs ${order.size}` : 'Too small';
    case 'TOO_LATE':
      return `${lateBy(candidate, order)} min late`;
    case 'BREAKS_PROMISE':
      return candidate.obstacleOrderId === null
        ? 'Breaks a promise'
        : `#${candidate.obstacleOrderId} late by ${whole(candidate.obstacleMinutes)} min more`;
    case 'SHIFT_ENDS':
      return `Shift ends ${whole(candidate.obstacleMinutes)} min too early`;
    case 'REFUSED':
      return 'Had it and gave it up';
    case 'SIGNAL_LOST':
      return courier && isTooSmall(courier, order)
        ? `Signal lost, holds ${courier.capacity}, needs ${order.size}`
        : 'Signal lost';
  }
}

/** What stands on the map next to a courier. */
export function onMap(candidate: Candidate, order: Order): string {
  switch (candidate.obstacle) {
    case null:
      return candidate.cost ? `cost ${points(candidate.cost.total)}` : 'unknown';
    case 'TOO_BIG':
      return 'too small';
    case 'TOO_LATE':
      return `${lateBy(candidate, order)} min late`;
    case 'BREAKS_PROMISE':
      return 'breaks a promise';
    case 'SHIFT_ENDS':
      return 'shift ends';
    case 'REFUSED':
      return 'gave it up';
    case 'SIGNAL_LOST':
      return 'signal lost';
  }
}

/** The parts of a cost as a sentence: 7 min of extra riding, and other orders arrive 5 min later. */
function parts({ cost }: Candidate): string {
  if (!cost) return '';
  const said: string[] = [];
  if (cost.riding >= 0.05) said.push(`${min(cost.riding)} of extra riding`);
  if (cost.waiting >= 0.5) said.push(`${min(cost.waiting)} of waiting at a door`);
  if (cost.delay >= 0.5) said.push(`other orders arrive ${min(cost.delay)} later`);
  if (cost.tight >= 0.5) said.push(`${min(cost.tight)} short of 5 min spare`);
  if (cost.late >= 0.05) said.push(`${min(cost.late)} after the promise`);
  if (said.length === 0) return 'It is on the way anyway.';
  const last = said.pop() as string;
  const text = said.length === 0 ? last : `${said.join(', ')}, and ${last}`;
  return `${capital(text)}.`;
}

/** Why somebody was chosen, or why not, in one or two sentences. */
export function explained(
  candidate: Candidate,
  all: Candidate[],
  order: Order,
  assignments: Assignment[] = [],
  courier?: Courier,
): string {
  const valid = all.filter(isValid);
  const total = candidate.cost?.total ?? 0;
  switch (candidate.obstacle) {
    case 'TOO_BIG':
      return courier
        ? `It holds ${units(courier.capacity)} and the order has ${order.size}.`
        : `It cannot carry ${units(order.size)}.`;
    case 'TOO_LATE':
      return `Breaks the promise. It would arrive at ${candidate.deliveryAt ? clock(candidate.deliveryAt) : 'an unknown time'}, ${lateBy(candidate, order)} min late.`;
    case 'BREAKS_PROMISE':
      return `Breaks a promise. ${candidate.obstacleOrderId === null ? 'Another order' : `#${candidate.obstacleOrderId}`} would be late by ${whole(candidate.obstacleMinutes)} min more than without this order.`;
    case 'SHIFT_ENDS':
      return `It would be done ${whole(candidate.obstacleMinutes)} min after the end of the shift.`;
    case 'REFUSED': {
      const last = assignments.find(
        ({ courierId, endedAt }) => courierId === candidate.courierId && endedAt !== null,
      );
      const what = !last?.ending
        ? 'Had it and gave it up.'
        : last.ending === 'UNASSIGNED'
          ? 'A dispatcher took it away.'
          : capital(gaveUp({ courierId: '', ending: last.ending }).trim());
      return `${what} The plan does not ask again for ten minutes.`;
    }
    case 'SIGNAL_LOST':
      return 'Its last position is older than 60 s, so nobody knows how far it is.';
    case null:
      break;
  }
  if (!candidate.cost) return 'Nobody knows what it would cost.';
  const lowest = Math.min(...valid.map(({ cost }) => cost?.total ?? Infinity));
  const chosen = all.find((each) => each.chosen);
  if (total <= lowest + 0.05) return `Lowest valid cost. ${parts(candidate)}`;
  if (candidate.chosen) {
    return `${parts(candidate)} Somebody else would cost less for this order alone, but a round looks at all orders together.`;
  }
  const difference = total - (chosen?.cost?.total ?? lowest);
  return difference < 0.05
    ? `Costs the same. ${parts(candidate)}`
    : `Costs ${points(difference)} more. ${parts(candidate)}`;
}
