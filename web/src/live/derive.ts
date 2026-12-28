import type { Courier, Order, Stop } from '../api/client';
import { millis, minutesBetween } from '../ui/time';
import type { Board } from './board';

/** The server plans with nobody whose place is older than that. */
export const FRESH = 60_000;
/** Fewer minutes than that before the end of a promise are tight, and cost more in a plan. */
export const TIGHT = 5;

/**
 * Whether nobody knows where a courier is. The server says nothing when somebody falls silent, so the clock decides.
 */
export const isLost = ({ position }: Courier, now: number): boolean =>
  !position?.fresh || now - millis(position.at) > FRESH;

export type Doing = 'lost' | 'riding' | 'free';

export const doing = (courier: Courier, now: number): Doing =>
  isLost(courier, now) ? 'lost' : isOnlyAsked(courier) ? 'free' : 'riding';

/** Whether everything on the route is a question that is still open. */
export const isOnlyAsked = ({ stops, offer }: Courier): boolean =>
  stops.every(({ orderId }) => offer?.orderIds.includes(orderId));

/** Orders that nobody has and nobody was asked about, the most urgent first. */
export const waiting = (board: Board): Order[] =>
  [...board.orders.values()]
    .filter(({ state }) => state === 'PLACED')
    .sort((a, b) => millis(a.dueUntil) - millis(b.dueUntil) || a.id - b.id);

export interface Risk {
  kind: 'late' | 'tight' | 'lost';
  order: Order;
  courier: Courier;
  stop: Stop;
  /** Milliseconds between the arrival and the end of the promise. Null if nobody knows. */
  spare: number | null;
}

const ORDER = { late: 0, tight: 1, lost: 2 };

/** Accepted orders that may come too late, the worst first, and then those that nobody can say anything about. */
export function atRisk(board: Board, now: number): Risk[] {
  const risks: Risk[] = [];
  for (const courier of board.couriers.values()) {
    const lost = isLost(courier, now);
    for (const stop of courier.stops) {
      const order = board.orders.get(stop.orderId);
      if (!order || stop.kind !== 'DROPOFF' || courier.offer?.orderIds.includes(order.id)) continue;
      if (lost || stop.beginsAt === null) {
        risks.push({ kind: 'lost', order, courier, stop, spare: null });
        continue;
      }
      const spare = millis(order.dueUntil) - millis(stop.beginsAt);
      if (spare < 0 || minutesBetween(stop.beginsAt, order.dueUntil) < TIGHT)
        risks.push({ kind: spare < 0 ? 'late' : 'tight', order, courier, stop, spare });
    }
  }
  return risks.sort(
    (a, b) => ORDER[a.kind] - ORDER[b.kind] || (a.spare ?? 0) - (b.spare ?? 0) || a.order.id - b.order.id,
  );
}

/** K-2 before K-10. */
export const byId = (a: Courier, b: Courier) => a.id.localeCompare(b.id, 'en', { numeric: true });

/** A route is the same as long as this is, however far the courier has come. */
export const routeKey = ({ stops }: Courier) =>
  stops.map(({ kind, orderId }) => `${kind} ${orderId}`).join(' ');

/** Who somebody wants to see first: a question that is open, then the worst risk, then anybody on the way. */
export function mostInteresting(board: Board, now: number): string | null {
  const couriers = [...board.couriers.values()].sort(byId);
  const asked = couriers.find(({ offer }) => offer !== null);
  const risk = atRisk(board, now).find(({ kind }) => kind !== 'lost');
  const onTheWay = couriers.find((courier) => courier.stops.length > 0 && !isLost(courier, now));
  return asked?.id ?? risk?.courier.id ?? onTheWay?.id ?? null;
}
