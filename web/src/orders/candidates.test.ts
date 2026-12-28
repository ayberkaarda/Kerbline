import { describe, expect, it } from 'vitest';
import { at, candidate, courier, order } from '../test/samples';
import { canBeChosen, explained, obstacle, onMap, points, weighted } from './candidates';

const chosen = candidate('K-07', {
  chosen: true,
  cost: { riding: 7, waiting: 0, delay: 5, tight: 0, late: 0, total: 9.5 },
});
const second = candidate('K-06');
const late = candidate('K-04', { obstacle: 'TOO_LATE', obstacleMinutes: 1.6, deliveryAt: at(33) });
const small = candidate('K-09', { obstacle: 'TOO_BIG', cost: null, pickupAt: null, deliveryAt: null });
const lost = candidate('K-11', { obstacle: 'SIGNAL_LOST', cost: null, pickupAt: null, deliveryAt: null });
const all = [chosen, second, late, small, lost];

describe('costs', () => {
  it('add up to the total of the server', () => {
    expect(points(weighted(chosen, 'riding'))).toBe('7.0');
    expect(points(weighted(chosen, 'delay'))).toBe('2.5');
  });
  it('never show a minus in front of a zero', () => {
    expect(points(-0.04)).toBe('0.0');
  });
});

describe('explained', () => {
  it('gives the reasons for the lowest cost', () => {
    expect(explained(chosen, all, order())).toBe(
      'Lowest valid cost. 7 min of extra riding, and other orders arrive 5 min later.',
    );
  });
  it('says how much more somebody else costs', () => {
    expect(explained(second, all, order())).toBe('Costs 3.5 more. 13 min of extra riding.');
  });
  it('does not call a choice the cheapest if it is not', () => {
    const cheaper = candidate('K-01', {
      cost: { riding: 2, waiting: 0, delay: 0, tight: 0, late: 0, total: 2 },
    });
    expect(explained(chosen, [chosen, cheaper], order())).toContain('Somebody else would cost less');
  });
  it('names the broken promise', () => {
    expect(explained(late, all, order())).toMatch(/^Breaks the promise\. .*, 2 min late\.$/);
    const other = candidate('K-03', {
      obstacle: 'BREAKS_PROMISE',
      obstacleOrderId: 4121,
      obstacleMinutes: 3.2,
    });
    expect(obstacle(other, order())).toBe('#4121 late by 3 min more');
    expect(explained(other, all, order())).toBe(
      'Breaks a promise. #4121 would be late by 3 min more than without this order.',
    );
  });
  it('remembers what somebody did with the order', () => {
    const refused = candidate('K-02', { obstacle: 'REFUSED' });
    const before = {
      courierId: 'K-02',
      madeBy: 'matching',
      madeAt: at(-3),
      offeredUntil: at(-2),
      answer: 'REJECTED',
      pinned: false,
      endedAt: at(-2),
      ending: 'REJECTED',
      note: null,
      candidates: [],
    } as const;
    expect(explained(refused, all, order(), [{ ...before, candidates: [] }])).toBe(
      'Rejected it. The plan does not ask again for ten minutes.',
    );
  });
});

describe('in a few words', () => {
  it('says why somebody is out', () => {
    expect(obstacle(late, order())).toBe('2 min late');
    expect(obstacle(small, order(), courier({ capacity: 4 }))).toBe('Holds 4, needs 5');
    expect(obstacle(chosen, order())).toBeNull();
    expect(all.map((each) => onMap(each, order()))).toEqual([
      'cost 9.5',
      'cost 13.0',
      '2 min late',
      'too small',
      'signal lost',
    ]);
  });
});

describe('a dispatcher', () => {
  it('can insist, but not on something impossible', () => {
    const open = all.filter((each) => canBeChosen(each, order()));
    expect(open.map(({ courierId }) => courierId)).toEqual(['K-07', 'K-06', 'K-04', 'K-11']);
  });
  it('can choose somebody without a signal, unless there is no room', () => {
    expect(canBeChosen(lost, order(), courier({ capacity: 6 }))).toBe(true);
    expect(canBeChosen(lost, order(), courier({ capacity: 4 }))).toBe(false);
    expect(obstacle(lost, order(), courier({ capacity: 4 }))).toBe('Signal lost, holds 4, needs 5');
  });
});
