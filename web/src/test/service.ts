import { http, HttpResponse } from 'msw';
import { setupServer } from 'msw/node';
import type { Assignment, BoardView, History, Schemas } from '../api/client';
import type { Role } from '../auth/session';
import type { Changes } from '../live/board';
import { at, candidate, courier, NOW, order, stop } from './samples';

export const KEY = 'test-key';

/** #4128 is offered to K-07, K-06 could do it too, and K-04 only too late. */
export const offered = order({ state: 'OFFERED', courierId: 'K-07' });
const asked = courier({
  offer: { id: 9, orderIds: [4128], expiresAt: at(0.65) },
  stops: [stop('PICKUP', 9), stop('DROPOFF', 22)],
});

export const board: BoardView = {
  at: NOW,
  mapSource: '',
  orders: [offered, order({ id: 4124, size: 8 })],
  couriers: [asked, courier({ id: 'K-06' }), courier({ id: 'K-04' })],
};

export const problem = (status: number, code: string, detail: string) =>
  HttpResponse.json(
    { title: 'Refused', status, code, detail },
    { status, headers: { 'Content-Type': 'application/problem+json' } },
  );

export const candidates = [
  candidate('K-07', {
    chosen: true,
    cost: { riding: 7, waiting: 0, delay: 5, tight: 0, late: 0, total: 9.5 },
  }),
  candidate('K-06', { version: 12 }),
  candidate('K-04', { version: 5, obstacle: 'TOO_LATE', obstacleMinutes: 2, deliveryAt: at(33) }),
];

export const assignment = (more: Partial<Assignment> = {}): Assignment => ({
  pinned: false,
  courierId: 'K-07',
  madeBy: 'matching',
  madeAt: at(-0.1),
  offeredUntil: at(0.65),
  answer: null,
  note: null,
  ending: null,
  endedAt: null,
  candidates: [],
  ...more,
});

export const history = (more: Partial<History> = {}): History => ({
  orderId: 4128,
  assignments: [assignment({ candidates })],
  interventions: [],
  ...more,
});

const me = (role: Role): Schemas['Me'] => ({ keyId: 'key_ME', keyName: 'first key', role });
export const asRole = (role: Role) => http.get('*/v1/me', () => HttpResponse.json(me(role)));

/** A stream that says that it is there, and then only what a test says. */
let write: ReadableStreamDefaultController<Uint8Array> | undefined;
const live = () =>
  new HttpResponse(
    new ReadableStream<Uint8Array>({
      start(controller) {
        write = controller;
        say('ready');
      },
    }),
    { headers: { 'Content-Type': 'text/event-stream' } },
  );
export function say(event: 'ready' | 'changes', data: Partial<Changes> = {}) {
  const all = { orders: [], couriers: [], ...data };
  write?.enqueue(new TextEncoder().encode(`event:${event}\ndata:${JSON.stringify(all)}\n\n`));
}

/** A server with a small city. A test replaces what it is about. */
export const service = setupServer(
  http.get('*/config.json', () => HttpResponse.json({ sampleKey: '' })),
  http.get('*/v1/me', ({ request }) =>
    request.headers.get('Authorization') === `Bearer ${KEY}`
      ? HttpResponse.json(me('ADMIN'))
      : problem(401, 'unauthenticated', 'A valid key is needed.'),
  ),
  http.get('*/v1/live', live),
  http.get('*/v1/board', () => HttpResponse.json(board)),
  http.get('*/v1/orders/4128', () => HttpResponse.json(offered)),
  http.get('*/v1/orders/:id/history', () => HttpResponse.json(history())),
  http.get('*/v1/orders/:id/candidates', () =>
    HttpResponse.json({ orderId: 4128, at: NOW, items: candidates }),
  ),
  http.get('*/v1/couriers/:id/path', ({ params }) =>
    HttpResponse.json({ courierId: params['id'], attribution: '', legs: [] }),
  ),
);
