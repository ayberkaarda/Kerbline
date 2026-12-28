import { describe, expect, it } from 'vitest';
import { clockOn, lasting, minutesBetween, spare } from './time';

describe('lasting', () => {
  it.each([
    [-5_000, '0 s'],
    [38_900, '38 s'],
    [252_000, '4 min 12 s'],
    [240_000, '4 min'],
    [900_000, '15 min'],
    [7_500_000, '2 h 5 min'],
  ])('says %d ms as %s', (milliseconds, text) => {
    expect(lasting(milliseconds)).toBe(text);
  });
});

describe('spare', () => {
  it('counts the minutes that the clock shows', () => {
    // 18:58:50 until 19:10:10 is nearly 11 and a half, but everybody reads 12.
    expect(minutesBetween('2026-12-28T18:58:50Z', '2026-12-28T19:10:10Z')).toBe(12);
  });
  it.each([
    ['2026-12-28T19:04:00Z', '2026-12-28T19:13:00Z', false, '9 min spare'],
    ['2026-12-28T19:13:00Z', '2026-12-28T19:13:00Z', false, 'no time to spare'],
    ['2026-12-28T19:13:20Z', '2026-12-28T19:13:00Z', true, 'under 1 min late'],
    ['2026-12-28T19:15:00Z', '2026-12-28T19:13:00Z', true, '2 min late'],
  ])('compares %s with %s', (arrives, due, late, text) => {
    expect(spare(arrives, due)).toEqual({ late, text });
  });
});

it('names the day only if it is another one', () => {
  const now = new Date(2026, 11, 28, 9, 5).getTime();
  expect(clockOn(now, now)).toBe('09:05');
  expect(clockOn(new Date(2026, 11, 27, 18, 42).getTime(), now)).toBe('27 December, 18:42');
});
