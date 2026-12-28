import { screen, waitFor, within } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import type { MapEngine } from '../map/engine';
import type { Place } from '../map/projection';
import { openConsole } from '../test/console';
import { at, courier } from '../test/samples';
import { say } from '../test/service';

const engine = vi.hoisted(() => ({
  city: { project: (place: Place) => place, districts: [] },
  scale: 0.2,
  watch: () => () => undefined,
  show: vi.fn<(points: Place[]) => void>(),
  reveal: vi.fn<(point: Place) => void>(),
}));
// The page with its map, but without the one who draws it.
vi.unmock('../map/CityMap');
vi.mock('../map/city', () => ({ loadCity: () => Promise.resolve(engine.city), districtOf: () => null }));
vi.mock('../map/gestures', () => ({ listenToGestures: () => () => undefined }));
vi.mock('../map/engine', () => ({
  MapEngine: function (): Partial<MapEngine> {
    const nothing = () => undefined;
    const rest = { setPin: nothing, removePin: nothing, setTag: nothing, removeTag: nothing };
    return { ...engine, ...rest, setWays: nothing, stop: nothing } as unknown as MapEngine;
  },
}));

beforeEach(() => {
  engine.show.mockClear();
  engine.reveal.mockClear();
});

it('shows everything that is there now, and not what was there at the beginning', async () => {
  const user = await openConsole('/');
  await screen.findByRole('group', { name: /^Couriers on the map/ });
  const far = { latitude: 46.09, longitude: 14.58, at: at(0), fresh: true };
  say('changes', { couriers: [courier({ id: 'K-20', position: far })] });
  await screen.findByRole('button', { name: /^K-20, / });
  expect(engine.show.mock.lastCall?.[0]).not.toContainEqual(far);
  await user.click(screen.getByRole('button', { name: 'Show everything' }));
  expect(engine.show.mock.lastCall?.[0]).toContainEqual(far);
});

it('leads to the stops and to the orders without a courier with the keyboard', async () => {
  const user = await openConsole('/?courier=K-07');
  const stops = within(await screen.findByRole('group', { name: /^Stops of K-07/ })).getAllByRole('link');
  expect(stops.map((stop) => stop.getAttribute('aria-label')?.replace(/\d\d:\d\d/, 'then'))).toEqual([
    'Stop 1, pick up #4128 at Copper Ladle, then',
    'Stop 2, drop #4128 at 9 Cinder Row, then',
  ]);
  expect(stops.map(({ tabIndex }) => tabIndex)).toEqual([0, -1]);
  stops[0]?.focus();
  await user.keyboard('{ArrowRight}');
  expect(stops[1]).toHaveFocus();
  expect(engine.reveal.mock.lastCall?.[0]).toMatchObject({ latitude: 46.06 });
  await user.keyboard('{ArrowRight}');
  expect(stops[0]).toHaveFocus();

  const signs = within(screen.getByRole('group', { name: /^Orders without a courier/ }));
  signs.getByRole('link', { name: /^#4124 without a courier at Copper Ladle, 8 units, / }).focus();
  await user.keyboard('{Enter}');
  await waitFor(() => {
    expect(window.location.pathname).toBe('/orders/4124');
  });
});
