import { AnswerLost, type BoardView, type Listen, type Order, reason, refusal } from '../api/client';
import { type Board, type Changes, changed, fromView } from './board';
import { createParser, type ServerEvent } from './sse';

export type Status =
  /** Before the first board. */
  | { name: 'starting' }
  | { name: 'live' }
  /** The server has missed something, so everything is loaded again. Until then the board may be out of date. */
  | { name: 'loading'; since: number }
  /** The board is as it was at `since`, by the clock of the server. */
  | { name: 'lost'; reason: string; retryAt: number; since: number | null }
  /** Asking again would get the same answer. */
  | { name: 'refused'; reason: string };

export interface LiveState {
  status: Status;
  board: Board | null;
  /** Milliseconds that the clock of the server is ahead of this one. */
  ahead: number;
  /** How often the whole board has been loaded. Something may have happened before that and left no trace in it. */
  loads: number;
}

export interface Live {
  subscribe: (changed: () => void) => () => void;
  state: () => LiveState;
  start: () => void;
  stop: () => void;
  /**
   * Sends a request about an order and takes over the answer, which can be faster than the stream. If the stream has
   * said something about the order meanwhile, the answer may be older than that, so it is only given back.
   */
  ask: (id: number, request: () => Promise<Order>) => Promise<Order>;
  /** Does not wait for the next try. */
  retry: () => void;
}

/** The server says something at least every 15 seconds. */
const SILENCE = 40_000;
const LONGEST_WAIT = 15_000;

/**
 * Keeps the board up to date. After each `ready` it is loaded as a whole. What arrives while it is loading is put on
 * top. That may be a moment older than the board, but then the server sends the newer state right after it.
 */
export function createLive(listen: Listen, load: () => Promise<BoardView>): Live {
  let state: LiveState = { status: { name: 'starting' }, board: null, ahead: 0, loads: 0 };
  let running: AbortController | null = null;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let failures = 0;
  let heardAt: number | null = null;
  /** Changes that wait for a board, or null if there is one. */
  let early: Changes[] | null = [];
  const listeners = new Set<() => void>();

  const set = (change: Partial<LiveState>) => {
    state = { ...state, ...change };
    listeners.forEach((listener) => {
      listener();
    });
  };

  const take = async ({ name, data }: ServerEvent, mine: AbortController) => {
    if (name === 'ready') {
      const waiting: Changes[] = [];
      early = waiting;
      if (state.status.name === 'live') {
        set({ status: { name: 'loading', since: Date.now() + state.ahead } });
      }
      const view = await load();
      // Another `ready` came meanwhile, or the connection is gone.
      if (mine !== running || early !== waiting) return;
      early = null;
      failures = 0;
      heardAt = Date.now();
      set({
        status: { name: 'live' },
        board: waiting.reduce(changed, { ...fromView(view), over: state.board?.over ?? new Map() }),
        ahead: Date.parse(view.at) - Date.now(),
        loads: state.loads + 1,
      });
    } else if (name === 'changes') {
      const changes = JSON.parse(data) as Changes;
      if (early) early.push(changes);
      else if (state.board) set({ board: changed(state.board, changes) });
    }
  };

  const connect = async (mine: AbortController) => {
    let silence: ReturnType<typeof setTimeout> | undefined;
    const alive = () => {
      clearTimeout(silence);
      if (state.status.name === 'live') heardAt = Date.now();
      silence = setTimeout(() => {
        if (mine === running) lost('Nothing arrived for a while.');
      }, SILENCE);
    };
    try {
      alive();
      const response = await listen(mine.signal);
      if (mine !== running) return;
      if (!response.ok || !response.body) {
        const refused = refusal(response.status, await response.json().catch(() => null));
        if (mine !== running) return;
        if (response.status >= 500 || response.status === 429 || response.status === 408)
          lost(refused.message);
        else {
          halt();
          set({ status: { name: 'refused', reason: refused.message } });
        }
        return;
      }
      const parse = createParser();
      const decoder = new TextDecoder();
      const reader = response.body.getReader();
      for (;;) {
        const { done, value } = await reader.read();
        if (mine !== running) return;
        if (done) break;
        alive();
        for (const event of parse(decoder.decode(value, { stream: true }))) {
          take(event, mine).catch((error: unknown) => {
            if (mine === running) lost(reason(error instanceof Error ? error : new AnswerLost()));
          });
        }
      }
      lost('The server ended the connection.');
    } catch {
      if (mine === running) lost('The server cannot be reached.');
    } finally {
      clearTimeout(silence);
    }
  };

  const begin = () => {
    halt();
    early = [];
    running = new AbortController();
    void connect(running);
  };

  const halt = () => {
    clearTimeout(timer);
    const mine = running;
    running = null;
    mine?.abort();
  };

  const lost = (why: string) => {
    halt();
    const wait = Math.min(1_000 * 2 ** failures, LONGEST_WAIT);
    failures++;
    const since = heardAt === null ? null : heardAt + state.ahead;
    set({ status: { name: 'lost', reason: why, retryAt: Date.now() + wait, since } });
    timer = setTimeout(begin, wait);
  };

  return {
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    state: () => state,
    start() {
      if (!running) begin();
    },
    stop: halt,
    async ask(id, request) {
      const before = state.board?.orders.get(id);
      const order = await request();
      const { board } = state;
      if (board && board.orders.get(id) === before && !board.over.has(id)) {
        set({ board: changed(board, { orders: [order], couriers: [] }) });
      }
      return order;
    },
    retry() {
      begin();
    },
  };
}
