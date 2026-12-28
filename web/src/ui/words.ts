import type { Courier, Order } from '../api/client';
import { clock, lasting, millis } from './time';

export const units = (count: number) => (count === 1 ? '1 unit' : `${count} units`);

export const VEHICLES = { BIKE: 'Bike', SCOOTER: 'Scooter', CAR: 'Car' } as const;

/** What fits into the circle on the map: 07 for K-07. The whole ID is always near it or in its name. */
export function shortId(id: string): string {
  const digits = /\d+$/.exec(id)?.[0] ?? '';
  return digits !== '' && digits.length <= 3 ? digits : id.replace(/[^A-Za-z0-9]/g, '').slice(-3);
}

/** What the last courier did with it, in the words of the design: K-02 rejected it. */
export function gaveUp({ courierId, ending }: { courierId: string; ending: string }): string {
  switch (ending) {
    case 'REJECTED':
      return `${courierId} rejected it.`;
    case 'EXPIRED':
      return `${courierId} did not answer.`;
    case 'GIVEN_BACK':
      return `${courierId} gave it back.`;
    case 'COURIER_LOST':
      return `${courierId} lost the signal.`;
    case 'FELL_BEHIND':
      return `${courierId} fell behind.`;
    case 'SHIFT_ENDED':
      return `${courierId} ended the shift.`;
    case 'UNASSIGNED':
      return `A dispatcher took it from ${courierId}.`;
    default:
      return `${courierId} had it before.`;
  }
}

/** Says so if only some vehicles have enough room, or none. Null if everybody has. */
export function whoCanCarry(size: number, couriers: Iterable<Courier>): string | null {
  const able = new Set<Courier['vehicle']>();
  const all = new Set<Courier['vehicle']>();
  for (const { vehicle, capacity, onDuty } of couriers) {
    if (!onDuty) continue;
    all.add(vehicle);
    if (capacity >= size) able.add(vehicle);
  }
  if (all.size === 0) return null;
  if (able.size === 0) return `${units(size)}, more than anybody on duty can carry.`;
  if (able.size === 1 && all.size > 1) {
    return `${units(size)}, so only a ${VEHICLES[[...able][0] as Courier['vehicle']].toLowerCase()} can carry it.`;
  }
  return null;
}

/** Why an order has no courier yet, in one or two short sentences. */
export function whyWaiting(order: Order, couriers: Iterable<Courier>): string {
  const before = order.previous ? `${gaveUp(order.previous)} ` : '';
  const room = whoCanCarry(order.size, couriers);
  if (room) return before + room;
  if (order.previous) return `${before}The next round plans it.`;
  return `Placed at ${clock(order.placedAt)}, ready at ${clock(order.readyAt)}.`;
}

/** The same on a sign, where only a few words fit. */
export function onSign(order: Order, now: number): string {
  const ending = order.previous?.ending;
  const waits = now - millis(order.placedAt);
  const news =
    ending === 'REJECTED'
      ? 'rejected'
      : ending === 'EXPIRED'
        ? 'no answer'
        : ending
          ? 'taken back'
          : waits < 60_000
            ? 'just placed'
            : `waits ${lasting(Math.floor(waits / 60_000) * 60_000)}`;
  return `${units(order.size)}, ${news}`;
}

/** Seen 7 s ago. */
export const seen = ({ position }: Courier, now: number) =>
  !position
    ? 'never seen'
    : now - millis(position.at) < 2_000
      ? 'seen just now'
      : `seen ${lasting(now - millis(position.at))} ago`;
