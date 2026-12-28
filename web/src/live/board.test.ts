import { describe, expect, it } from 'vitest';
import { millis } from '../ui/time';
import { at, courier, NOW, order, stop } from '../test/samples';
import { changed, fromView } from './board';
import { atRisk, byId, doing, isLost, mostInteresting, waiting } from './derive';

const now = millis(NOW);
const riding = (id: string, orderId: number, arrives: number) =>
  courier({ id, stops: [stop('DROPOFF', arrives, { orderId })] });
const assigned = (id: number, courierId: string) => order({ id, courierId, state: 'ASSIGNED' });

describe('the board', () => {
  const before = fromView({ orders: [order(), order({ id: 5 })], couriers: [courier()] });

  it('takes over new states and forgets what is over', () => {
    const after = changed(before, {
      orders: [order({ state: 'CANCELLED' }), order({ id: 5, state: 'OFFERED' })],
      couriers: [],
    });
    expect([...after.orders.keys()]).toEqual([5]);
    expect(after.orders.get(5)?.state).toBe('OFFERED');
    expect(after.couriers).toBe(before.couriers);
  });
  it('keeps somebody whose shift is over as long as there are stops', () => {
    const late = courier({ onDuty: false, stops: [stop('DROPOFF', 5)] });
    expect(changed(before, { orders: [], couriers: [late] }).couriers.size).toBe(1);
    expect(changed(before, { orders: [], couriers: [{ ...late, stops: [] }] }).couriers.size).toBe(0);
  });
});

describe('a courier', () => {
  it('is lost by the clock, because the server says nothing about silence', () => {
    const seen = (minutes: number) =>
      courier({ position: { latitude: 46, longitude: 14.5, at: at(minutes), fresh: true } });
    expect(isLost(seen(-0.9), now)).toBe(false);
    expect(isLost(seen(-1.1), now)).toBe(true);
    expect(isLost(courier({ position: null }), now)).toBe(true);
  });
  it('is free as long as there is only an offer', () => {
    const asked = courier({
      offer: { id: 1, orderIds: [4128], expiresAt: at(0.5) },
      stops: [stop('PICKUP', 3), stop('DROPOFF', 9)],
    });
    expect(doing(asked, now)).toBe('free');
    expect(doing({ ...asked, offer: null }, now)).toBe('riding');
  });
  it('stands in the order of the numbers', () => {
    expect([courier({ id: 'K-10' }), courier({ id: 'K-2' })].sort(byId).map(({ id }) => id)).toEqual([
      'K-2',
      'K-10',
    ]);
  });
});

describe('orders at risk', () => {
  const silent = {
    ...riding('K-11', 4, 10),
    position: { latitude: 46, longitude: 14.5, at: at(-4), fresh: false },
  };
  const board = fromView({
    orders: [assigned(1, 'K-01'), assigned(2, 'K-02'), assigned(3, 'K-03'), assigned(4, 'K-11')],
    couriers: [riding('K-01', 1, 12), riding('K-02', 2, 28), riding('K-03', 3, 33), silent],
  });

  it('are late ones, then tight ones, then those that nobody knows about', () => {
    expect(atRisk(board, now).map(({ kind, order: { id } }) => [kind, id])).toEqual([
      ['late', 3],
      ['tight', 2],
      ['lost', 4],
    ]);
  });
  it('are measured by the second, and not by the minutes of a clock', () => {
    // From 12:00:59 until 12:05:00 a clock counts five minutes, but it is a second more than four.
    const kinds = (arrives: string) =>
      atRisk(
        fromView({
          orders: [order({ ...assigned(1, 'K-01'), dueUntil: '2026-12-28T12:05:00Z' })],
          couriers: [courier({ id: 'K-01', stops: [stop('DROPOFF', 0, { orderId: 1, beginsAt: arrives })] })],
        }),
        now,
      ).map(({ kind }) => kind);
    expect(kinds('2026-12-28T12:00:59Z')).toEqual(['tight']);
    expect(kinds('2026-12-28T12:00:00Z')).toEqual([]);
  });
  it('are not those that are only offered', () => {
    const asked = { ...riding('K-03', 3, 33), offer: { id: 1, orderIds: [3], expiresAt: at(1) } };
    expect(atRisk(fromView({ orders: [assigned(3, 'K-03')], couriers: [asked] }), now)).toEqual([]);
  });
  it('show the worst one first when the page opens', () => {
    expect(mostInteresting(board, now)).toBe('K-03');
  });
});

it('puts the most urgent order without a courier first', () => {
  const board = fromView({
    orders: [order({ id: 1, dueUntil: at(40) }), order({ id: 2, dueUntil: at(20) }), assigned(3, 'K-01')],
    couriers: [],
  });
  expect(waiting(board).map(({ id }) => id)).toEqual([2, 1]);
});
