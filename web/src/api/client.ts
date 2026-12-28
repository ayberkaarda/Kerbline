import createClient, { type Client } from 'openapi-fetch';
import type { components, paths } from './schema';

export type Schemas = components['schemas'];
export type Api = Client<paths>;

export type Order = Schemas['OrderView'];
export type Courier = Schemas['CourierView'];
export type Stop = Schemas['StopView'];
export type BoardView = Schemas['BoardView'];
export type Candidate = Schemas['CandidateView'];
export type History = Schemas['HistoryView'];
export type Assignment = Schemas['AssignmentView'];
export type Intervention = Schemas['InterventionView'];
export type Estimate = Schemas['EstimateView'];
export type Path = Schemas['PathView'];
export type Obstacle = NonNullable<Candidate['obstacle']>;

/** The server refused the request, so nothing was changed. `code` is stable, `message` is for people. */
export class Refused extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    detail: string,
  ) {
    super(detail);
  }
}

/** Nobody knows whether the request was carried out: no answer arrived, or the server failed on the way. */
export class AnswerLost extends Error {
  constructor() {
    super('The server did not answer.');
  }
}

/** Sends every request with the key. `onKeyRefused` is called when the server does not accept it any more. */
export function createApi(key: string, onKeyRefused: () => void, send: typeof fetch = fetch): Api {
  const api = createClient<paths>({
    baseUrl: window.location.origin,
    // For a connection that died without a word. The server itself gives up earlier.
    fetch: (request) => send(request, { signal: AbortSignal.timeout(40_000) }),
  });
  api.use({
    onRequest({ request }) {
      request.headers.set('Authorization', `Bearer ${key}`);
      return request;
    },
    onResponse({ response }) {
      if (response.status === 401) onKeyRefused();
    },
  });
  return api;
}

/** Opens the stream of changes. It has no time limit. */
export type Listen = (signal: AbortSignal) => Promise<Response>;

export function createListen(key: string, onKeyRefused: () => void): Listen {
  return async (signal) => {
    // Not an EventSource, because that cannot send a key.
    const response = await fetch('/v1/live', {
      headers: { Authorization: `Bearer ${key}`, Accept: 'text/event-stream' },
      signal,
    });
    if (response.status === 401) onKeyRefused();
    return response;
  };
}

interface Result<T> {
  data?: T;
  error?: unknown;
  response: Response;
}

/** Waits for an answer, or throws {@link Refused} or {@link AnswerLost}. */
export async function answer<T>(call: Promise<Result<T>>): Promise<T> {
  let result: Result<T>;
  try {
    result = await call;
  } catch (error) {
    // fetch reports every network problem as a TypeError, and a body that is cut off as a SyntaxError.
    if (error instanceof TypeError || error instanceof SyntaxError || error instanceof DOMException) {
      throw new AnswerLost();
    }
    throw error;
  }
  const { response, data, error } = result;
  if (response.ok) return data as T;
  const refused = refusal(response.status, error);
  // `busy` is the only failure of the server that promises that nothing was changed.
  if ((response.status >= 500 && refused.code !== 'busy') || response.status === 408) throw new AnswerLost();
  throw refused;
}

export function refusal(status: number, body: unknown): Refused {
  const problem = (typeof body === 'object' && body !== null ? body : {}) as Partial<Schemas['Problem']>;
  const detail = problem.detail ?? `The request was refused (${status}).`;
  const fields = (problem.violations ?? []).map(({ field, message }) => `${field}: ${message}.`);
  return new Refused(status, problem.code ?? 'unknown', [detail, ...fields].join(' '));
}

/** Why something could not be read, for people. */
export function reason(error: unknown): string {
  if (error instanceof AnswerLost) return 'The server did not answer.';
  if (error instanceof Refused) return error.message;
  return 'Something went wrong in the console.';
}
