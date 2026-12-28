import { answer, type Api, createApi, createListen, type Listen, Refused, type Schemas } from '../api/client';

export type Role = Schemas['Me']['role'];

const PLACE = 'kerbline.key';

/** An open console: what the key may do, and the way to the server with it. */
export interface Session {
  me: Schemas['Me'];
  api: Api;
  listen: Listen;
  /** Whether everything in it is invented. */
  sample: boolean;
  /** Whether the key may decide things, or only look. */
  mayDispatch: boolean;
  /** Ends every request that is still open, so that nothing goes on with a key that somebody has put away. */
  close: () => void;
}

/**
 * The key lives in this tab and is never a part of an address. A browser copies it if somebody duplicates the tab, and
 * may bring it back together with the tab (docs/adr/0015).
 */
export const keptKey = () => sessionStorage.getItem(PLACE);
export const forgetKey = () => {
  sessionStorage.removeItem(PLACE);
};

/** The reason why a key does not open the console, in words for the person who entered it. */
export class KeyRefused extends Error {}

/** Keys of machines. They may not read the board, so there would be nothing to see. */
const WITHOUT_A_VIEW: Partial<Record<Role, string>> = {
  SHOP: 'This is the key of a shop. It can place orders, but it cannot see the board.',
  GATEWAY: 'This is the key of the courier app. It can report positions, but it cannot see the board.',
};

export async function openSession(
  entered: string,
  sampleKey: string,
  onKeyRefused: () => void,
): Promise<Session> {
  const key = entered.trim();
  // A header cannot carry anything else, so this can never be a key.
  if (!/^[\x21-\x7e]+$/.test(key)) throw new KeyRefused('This is not a key. Keys have no spaces.');
  let opened = false;
  const closed = new AbortController();
  const refused = () => {
    // A late answer to an earlier key must not end the session of the next one.
    if (!opened || keptKey() !== key) return;
    closed.abort();
    onKeyRefused();
  };
  const api = createApi(key, refused, closed.signal);
  const me = await answer(api.GET('/v1/me')).catch((error: unknown) => {
    if (error instanceof Refused && error.status === 401) {
      throw new KeyRefused('The server does not accept this key. It may have been revoked.');
    }
    throw error;
  });
  const without = WITHOUT_A_VIEW[me.role];
  if (without) throw new KeyRefused(`${without} Use a key for a reader, a dispatcher or an admin.`);
  opened = true;
  sessionStorage.setItem(PLACE, key);
  return {
    me,
    api,
    listen: createListen(key, refused),
    sample: key === sampleKey,
    mayDispatch: me.role === 'DISPATCHER' || me.role === 'ADMIN',
    close: () => {
      closed.abort();
    },
  };
}
