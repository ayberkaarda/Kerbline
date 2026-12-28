import type { Candidate, Courier, Order, Stop } from '../api/client';

/** The moment that every test happens in. */
export const NOW = '2026-12-28T17:42:00Z';

const at = (minutes: number) => new Date(Date.parse(NOW) + minutes * 60_000).toISOString();
export { at };

const SHOP = { name: 'Copper Ladle', latitude: 46.05, longitude: 14.5 };
const HOME = { name: '9 Cinder Row', latitude: 46.06, longitude: 14.5 };

export const order = (more: Partial<Order> = {}): Order => ({
  id: 4128,
  reference: 'sample-4128',
  state: 'PLACED',
  pickup: SHOP,
  dropoff: HOME,
  size: 5,
  readyAt: at(8),
  dueFrom: at(11),
  dueUntil: at(31),
  placedAt: at(-2),
  courierId: null,
  pinned: false,
  previous: null,
  pickedUpAt: null,
  deliveredAt: null,
  cancelledAt: null,
  ...more,
});

export const stop = (kind: Stop['kind'], begins: number | null, more: Partial<Stop> = {}): Stop => ({
  orderId: 4128,
  kind,
  ...(kind === 'PICKUP' ? SHOP : HOME),
  loadAfter: kind === 'PICKUP' ? 5 : 0,
  arrivesAt: begins === null ? null : at(begins),
  beginsAt: begins === null ? null : at(begins),
  dueUntil: kind === 'PICKUP' ? null : at(31),
  ...more,
});

export const courier = (more: Partial<Courier> = {}): Courier => ({
  id: 'K-07',
  vehicle: 'SCOOTER',
  capacity: 6,
  onBoard: 0,
  onDuty: true,
  shiftEndsAt: at(240),
  position: { latitude: 46.048, longitude: 14.5, at: at(-0.1), fresh: true },
  offer: null,
  stops: [],
  ...more,
});

export const candidate = (courierId: string, more: Partial<Candidate> = {}): Candidate => ({
  courierId,
  version: 3,
  chosen: false,
  cost: { riding: 13, waiting: 0, delay: 0, tight: 0, late: 0, total: 13 },
  obstacle: null,
  obstacleOrderId: null,
  obstacleMinutes: 0,
  pickupAt: at(11),
  deliveryAt: at(22),
  ...more,
});
