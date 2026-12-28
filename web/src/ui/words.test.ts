import { describe, expect, it } from 'vitest';
import { courier, NOW, order } from '../test/samples';
import { onSign, shortId, whoCanCarry, whyWaiting } from './words';

describe('shortId', () => {
  it.each([
    ['K-07', '07'],
    ['courier-112', '112'],
    ['smoke-1798469261', '261'],
    ['anna.k', 'nak'],
  ])('%s is %s', (id, short) => {
    expect(shortId(id)).toBe(short);
  });
});

describe('whoCanCarry', () => {
  const couriers = [
    courier({ id: 'K-01', vehicle: 'BIKE', capacity: 4 }),
    courier({ id: 'K-05', vehicle: 'CAR', capacity: 12 }),
  ];

  it('says nothing if everybody can', () => {
    expect(whoCanCarry(3, couriers)).toBeNull();
  });
  it('names the only vehicle with enough room', () => {
    expect(whoCanCarry(8, couriers)).toBe('8 units, so only a car can carry it.');
  });
  it('says if nobody has enough room', () => {
    expect(whoCanCarry(20, couriers)).toBe('20 units, more than anybody on duty can carry.');
  });
  it('does not count somebody whose shift is over', () => {
    const home = courier({ id: 'K-05', vehicle: 'CAR', capacity: 12, onDuty: false });
    expect(whoCanCarry(8, [couriers[0] as never, home])).toBe(
      '8 units, more than anybody on duty can carry.',
    );
  });
});

describe('an order without a courier', () => {
  it('tells what happened last', () => {
    const rejected = order({ previous: { courierId: 'K-02', ending: 'REJECTED', endedAt: NOW } });
    expect(whyWaiting(rejected, [])).toBe('K-02 rejected it. The next round plans it.');
    expect(onSign(rejected, Date.parse(NOW))).toBe('5 units, rejected');
  });
  it('tells since when it waits', () => {
    expect(whyWaiting(order(), [])).toMatch(/^Placed at \d\d:\d\d, ready at \d\d:\d\d\.$/);
    expect(onSign(order(), Date.parse(NOW))).toBe('5 units, waits 2 min');
    expect(onSign(order({ placedAt: NOW }), Date.parse(NOW))).toBe('5 units, just placed');
  });
});
