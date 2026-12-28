import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { delay, http, HttpResponse } from 'msw';
import { describe, expect, it, vi } from 'vitest';
import { App } from '../app/App';
import { openConsole } from '../test/console';
import { asRole, KEY, problem, service } from '../test/service';

const enter = async (key: string) => {
  render(<App config={{ sampleKey: '' }} />);
  const user = userEvent.setup();
  await user.type(await screen.findByLabelText('API key'), `${key}{Enter}`);
  return user;
};

describe('signing in', () => {
  it('opens the console and keeps the key for this tab', async () => {
    await enter(KEY);
    expect(await screen.findByRole('navigation')).toBeVisible();
    expect(sessionStorage.getItem('kerbline.key')).toBe(KEY);
  });
  it('says that a key is not accepted, and does not keep it', async () => {
    await enter('wrong');
    expect(await screen.findByRole('alert')).toHaveTextContent('The server does not accept this key.');
    expect(sessionStorage.getItem('kerbline.key')).toBeNull();
  });
  it('tells the key of a shop what it is for', async () => {
    service.use(asRole('SHOP'));
    await enter(KEY);
    expect(await screen.findByText(/This is the key of a shop/)).toBeVisible();
  });
  it('does not blame the key if the server is away', async () => {
    service.use(http.get('*/v1/me', () => HttpResponse.error()));
    await enter(KEY);
    expect(await screen.findByText(/The server did not answer/)).toBeVisible();
  });
  it('offers the sample city only if there is one', async () => {
    await enter('wrong');
    expect(screen.queryByRole('button', { name: 'Open the sample city' })).toBeNull();
  });
});

describe('signing out', () => {
  it('forgets the key', async () => {
    const user = await openConsole('/');
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    expect(await screen.findByLabelText('API key')).toBeVisible();
    expect(sessionStorage.getItem('kerbline.key')).toBeNull();
  });
  it('is possible while the board cannot be loaded', async () => {
    service.use(http.get('*/v1/board', () => problem(503, 'busy', 'The database is busy.')));
    const user = await openConsole('/');
    expect(await screen.findByText('The board could not be loaded yet.')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Sign out' }));
    expect(await screen.findByLabelText('API key')).toBeVisible();
  });
  it('ends what is still being read, and stops the clock', async () => {
    const signals: (AbortSignal | null | undefined)[] = [];
    const send = globalThis.fetch;
    vi.spyOn(globalThis, 'fetch').mockImplementation((what, how) => {
      if (what instanceof Request && what.url.endsWith('/history')) signals.push(how?.signal);
      return send(what, how);
    });
    const stopped = vi.spyOn(globalThis, 'clearInterval');
    const started = vi.spyOn(globalThis, 'setInterval');
    service.use(http.get('*/v1/orders/:id/history', () => delay('infinite')));
    const user = await openConsole('/orders/4128');
    await waitFor(() => {
      expect(signals).not.toHaveLength(0);
    });
    expect(signals.map((signal) => signal?.aborted)).not.toContain(true);
    const clock = started.mock.results.find((_, i) => started.mock.calls[i]?.[1] === 1_000);
    expect(clock).toBeDefined();
    await user.click(await screen.findByRole('button', { name: 'Sign out' }));
    await screen.findByLabelText('API key');
    expect(signals.map((signal) => signal?.aborted)).not.toContain(false);
    expect(stopped).toHaveBeenCalledWith(clock?.value);
  });
  it('happens by itself when the key is revoked', async () => {
    service.use(http.get('*/v1/board', () => problem(401, 'unauthenticated', 'A valid key is needed.')));
    await openConsole('/').catch(() => undefined);
    expect(await screen.findByLabelText('API key')).toBeVisible();
  });
});
