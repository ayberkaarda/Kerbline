import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { BoardView, Order } from '../api/client';
import { NOW, order } from '../test/samples';
import { createLive } from './stream';

const view = (...orders: BoardView['orders']): BoardView => ({
  at: NOW,
  mapSource: '',
  orders,
  couriers: [],
});

/** A connection that the test writes to. */
function connection() {
  let write: ReadableStreamDefaultController<Uint8Array> | undefined;
  const response = new Response(
    new ReadableStream<Uint8Array>({
      start(controller) {
        write = controller;
      },
    }),
  );
  return {
    response,
    say: async (text: string) => {
      write?.enqueue(new TextEncoder().encode(text));
      await vi.advanceTimersByTimeAsync(1);
    },
    end: async () => {
      write?.close();
      await vi.advanceTimersByTimeAsync(1);
    },
  };
}

const READY = 'event:ready\ndata:{}\n\n';
const changes = (...orders: object[]) =>
  `event:changes\ndata:${JSON.stringify({ orders, couriers: [] })}\n\n`;

describe('the live board', () => {
  beforeEach(() => {
    vi.useFakeTimers({ now: Date.parse(NOW) });
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('loads everything first and then follows the changes', async () => {
    const { response, say } = connection();
    const live = createLive(
      () => Promise.resolve(response),
      () => Promise.resolve(view(order())),
    );
    live.start();
    await say(READY);
    expect(live.state().status.name).toBe('live');
    await say(changes(order({ state: 'OFFERED' })));
    expect(live.state().board?.orders.get(4128)?.state).toBe('OFFERED');
    live.stop();
  });

  it('does not lose what arrives while the board is loading', async () => {
    const { response, say } = connection();
    let loaded: (board: BoardView) => void = () => undefined;
    const live = createLive(
      () => Promise.resolve(response),
      () => new Promise((resolve) => (loaded = resolve)),
    );
    live.start();
    await say(READY);
    await say(changes(order({ id: 7 })));
    expect(live.state().board).toBeNull();
    loaded(view(order()));
    await vi.advanceTimersByTimeAsync(1);
    expect([...(live.state().board?.orders.keys() ?? [])]).toEqual([4128, 7]);
    live.stop();
  });

  it('keeps the last board when the connection ends, says since when, and comes back', async () => {
    const first = connection();
    const second = connection();
    const listen = vi
      .fn<() => Promise<Response>>()
      .mockResolvedValueOnce(first.response)
      .mockResolvedValueOnce(second.response);
    const live = createLive(listen, () => Promise.resolve(view(order())));
    live.start();
    await first.say(READY);
    await first.end();
    const { status, board } = live.state();
    expect(status).toMatchObject({ name: 'lost', since: expect.closeTo(Date.parse(NOW), -2) as number });
    expect(board?.orders.size).toBe(1);

    await vi.advanceTimersByTimeAsync(1_000);
    await second.say(READY);
    expect(live.state().status.name).toBe('live');
    live.stop();
  });

  it('does not pass for live while everything is loaded again', async () => {
    const { response, say } = connection();
    const loads: ((board: BoardView) => void)[] = [];
    const live = createLive(
      () => Promise.resolve(response),
      () => new Promise((resolve) => loads.push(resolve)),
    );
    live.start();
    await say(READY);
    expect(live.state().status.name).toBe('starting');
    loads[0]?.(view(order()));
    await vi.advanceTimersByTimeAsync(1);
    expect(live.state()).toMatchObject({ status: { name: 'live' }, loads: 1 });

    const since = Date.now() + live.state().ahead;
    await say(READY);
    await vi.advanceTimersByTimeAsync(5_000);
    await say(':\n\n');
    expect(live.state().status).toEqual({ name: 'loading', since });
    expect(live.state().board?.orders.size).toBe(1);
    loads[1]?.(view());
    await vi.advanceTimersByTimeAsync(1);
    expect(live.state()).toMatchObject({ status: { name: 'live' }, loads: 2 });
    expect(live.state().board?.orders.size).toBe(0);
    live.stop();
  });

  describe('takes over the answer to a request', () => {
    const start = async () => {
      const { response, say } = connection();
      const live = createLive(
        () => Promise.resolve(response),
        () => Promise.resolve(view(order({ state: 'OFFERED' }))),
      );
      live.start();
      await say(READY);
      let give: (answer: Order) => void = () => undefined;
      const asked = live.ask(4128, () => new Promise((resolve) => (give = resolve)));
      return { live, say, asked, give };
    };

    it('if it is the first to tell', async () => {
      const { live, asked, give } = await start();
      give(order({ state: 'ASSIGNED' }));
      await asked;
      expect(live.state().board?.orders.get(4128)?.state).toBe('ASSIGNED');
      live.stop();
    });
    it('but not if the stream knows something newer', async () => {
      const { live, say, asked, give } = await start();
      await say(changes(order({ state: 'PICKED_UP' })));
      give(order({ state: 'ASSIGNED' }));
      expect((await asked).state).toBe('ASSIGNED');
      expect(live.state().board?.orders.get(4128)?.state).toBe('PICKED_UP');
      live.stop();
    });
    it('and does not bring back an order that is over', async () => {
      const { live, say, asked, give } = await start();
      await say(changes(order({ state: 'CANCELLED' })));
      give(order({ state: 'ASSIGNED' }));
      await asked;
      expect(live.state().board?.orders.has(4128)).toBe(false);
      live.stop();
    });
  });

  it('notices a connection that died without a word', async () => {
    const { response, say } = connection();
    const live = createLive(
      () => Promise.resolve(response),
      () => Promise.resolve(view()),
    );
    live.start();
    await say(READY);
    await vi.advanceTimersByTimeAsync(20_000);
    await say(':\n\n');
    await vi.advanceTimersByTimeAsync(30_000);
    expect(live.state().status.name).toBe('live');
    await vi.advanceTimersByTimeAsync(11_000);
    expect(live.state().status.name).toBe('lost');
    live.stop();
  });

  it('waits longer after each failure, and not at all if somebody asks', async () => {
    const listen = vi.fn<() => Promise<Response>>().mockRejectedValue(new TypeError());
    const live = createLive(listen, () => Promise.resolve(view()));
    live.start();
    await vi.advanceTimersByTimeAsync(1);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(listen).toHaveBeenCalledTimes(2);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(listen).toHaveBeenCalledTimes(2);
    live.retry();
    expect(listen).toHaveBeenCalledTimes(3);
    live.stop();
  });

  it('does not ask again if the server refuses', async () => {
    const listen = vi.fn(() =>
      Promise.resolve(Response.json({ code: 'forbidden', detail: 'Not with this key.' }, { status: 403 })),
    );
    const live = createLive(listen, () => Promise.resolve(view()));
    live.start();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(live.state().status).toEqual({ name: 'refused', reason: 'Not with this key.' });
    expect(listen).toHaveBeenCalledTimes(1);
    live.stop();
  });
});
