import { createContext, useContext, useEffect, useSyncExternalStore } from 'react';
import type { Session } from '../auth/session';
import type { Live, LiveState } from '../live/stream';

/** What every page needs. */
export interface Console extends Session {
  signOut: () => void;
  live: Live;
}

export const ConsoleContext = createContext<Console | null>(null);

export function useConsole(): Console {
  const console = useContext(ConsoleContext);
  if (!console) throw new Error('This component needs a ConsoleContext.');
  return console;
}

export function useLive(): LiveState {
  const { live } = useConsole();
  return useSyncExternalStore(live.subscribe, live.state);
}

export function useTitle(title: string) {
  useEffect(() => {
    document.title = `${title}, Kerbline`;
  }, [title]);
}

/** One clock for the whole page. It runs only while somebody looks at it. */
const ticking = new Set<() => void>();
const read = () => Math.floor(Date.now() / 1_000);
let second = read();
let clock: ReturnType<typeof setInterval> | undefined;
const onTick = (tell: () => void) => {
  if (ticking.size === 0) {
    second = read();
    clock = setInterval(() => {
      second = read();
      ticking.forEach((each) => {
        each();
      });
    }, 1_000);
  }
  ticking.add(tell);
  return () => {
    ticking.delete(tell);
    if (ticking.size === 0) clearInterval(clock);
  };
};
const currentSecond = () => (ticking.size === 0 ? read() : second);

export interface Moment {
  /** By the clock of the server, a new one each second. */
  now: number;
  /**
   * The moment that the board is about. It stands still while the connection is gone, and while the board is loaded
   * again. Otherwise every courier would seem to be lost, although it is the console that hears nothing.
   */
  known: number;
}

export function useMoment(): Moment {
  const { status, ahead } = useLive();
  const now = useSyncExternalStore(onTick, currentSecond) * 1_000 + ahead;
  const since = 'since' in status ? status.since : null;
  return { now, known: since === null ? now : Math.min(since, now) };
}
