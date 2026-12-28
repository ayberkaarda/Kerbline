import { act, screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import type { Order } from '../api/client';
import { candidate, order } from '../test/samples';
import { openConsole } from '../test/console';
import { board, candidates, offered, problem, say, service } from '../test/service';
import { acts, failure, options, warning, whereabouts } from './override';

describe('what is possible', () => {
  it('depends on the state of the order', () => {
    expect(acts(order())).toEqual(['move']);
    expect(acts(order({ state: 'ASSIGNED' }))).toEqual(['move', 'pin', 'drop']);
    expect(acts(order({ state: 'ASSIGNED', pinned: true }))).toEqual(['move', 'unpin', 'drop']);
  });
  it('leaves out the one who has the order already', () => {
    expect(options(candidates, offered).open.map(({ courierId }) => courierId)).toEqual(['K-06', 'K-04']);
  });
  it('says only how much later another order gets, which may have been late before', () => {
    const [, second] = candidates;
    const other = { obstacle: 'BREAKS_PROMISE', obstacleOrderId: 4121, obstacleMinutes: 2 } as const;
    expect(second && warning({ ...second, ...other }, order())).toMatchObject({
      text: '#4121, which K-06 has already, is late by 2 min more than without this. Its recipient sees the new time.',
      short: '#4121 late by 2 min more',
    });
  });
  it('warns about a broken promise', () => {
    const [, , late] = candidates;
    expect(late && warning(late, order())).toMatchObject({
      title: 'This breaks a promise.',
      short: '2 min late',
    });
  });
});

it('tells a plan that changed from an order that is somewhere else', () => {
  const what = (does: 'pin' | 'drop', state: Order['state']) =>
    failure('changed', '', { act: does, to: null }, order({ state, courierId: 'K-07' })).what;
  expect(what('pin', 'OFFERED')).toBe('K-07’s plan changed while you were deciding.');
  expect(what('pin', 'ASSIGNED')).toBe('Something happened to #4128 while you were deciding.');
  expect(what('drop', 'OFFERED')).toBe('Something happened to #4128 while you were deciding.');
});

it('says where an order is', () => {
  const said = [
    order(),
    order({ state: 'OFFERED', courierId: 'K-07' }),
    order({ state: 'ASSIGNED', courierId: 'K-07' }),
    order({ state: 'ASSIGNED', courierId: 'K-07', pinned: true }),
  ].map(whereabouts);
  expect(said).toEqual([
    '#4128 has no courier now.',
    '#4128 is offered to K-07 now.',
    '#4128 is with K-07 now.',
    '#4128 is pinned to K-07 now.',
  ]);
});

/** Longer than the time in which a second tap does not count. */
const settled = () => new Promise((done) => setTimeout(done, 650));

describe('the dialog', () => {
  const start = async (somebody = /K-06/) => {
    const user = await openConsole('/orders/4128');
    await user.click(await screen.findByRole('button', { name: 'Override' }));
    const dialog = within(await screen.findByRole('dialog'));
    await dialog.findByRole('radio', { name: somebody });
    return { user, dialog };
  };

  it('needs a reason, shows what will happen, and sends the version that was seen', async () => {
    const sent: unknown[] = [];
    service.use(
      http.post('*/v1/orders/4128/assign', async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json({ ...offered, state: 'ASSIGNED', courierId: 'K-06' });
      }),
    );
    const { user, dialog } = await start();
    expect(dialog.getByRole('button', { name: 'Review' })).toBeDisabled();
    await user.type(dialog.getByLabelText(/^Reason/), '  Waits at the door ');
    await user.click(dialog.getByRole('button', { name: 'Review' }));
    expect(dialog.getByText(/offer is withdrawn/)).toHaveTextContent(
      'K-07’s offer is withdrawn and K-06 gets it now, without an offer.',
    );
    const give = dialog.getByRole('button', { name: 'Give #4128 to K-06' });
    await user.click(give);
    expect(sent).toEqual([]);
    await settled();
    await user.click(give);
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull();
    });
    expect(sent).toEqual([{ reason: 'Waits at the door', courierId: 'K-06', version: 12 }]);
  });

  it('keeps the reason when the plan has changed meanwhile', async () => {
    service.use(
      http.post('*/v1/orders/4128/assign', () =>
        problem(409, 'changed', 'The plan of courier K-06 has changed.'),
      ),
    );
    const { user, dialog } = await start();
    await user.type(dialog.getByLabelText(/^Reason/), 'Waits at the door');
    await user.click(dialog.getByRole('button', { name: 'Review' }));
    await settled();
    await user.click(dialog.getByRole('button', { name: 'Give #4128 to K-06' }));
    expect(await dialog.findByRole('heading', { name: 'Override not saved' })).toBeVisible();
    expect(dialog.getByRole('alert')).toHaveTextContent('K-06’s plan changed while you were deciding.');
    await user.click(dialog.getByRole('button', { name: 'See new costs' }));
    expect(dialog.getByLabelText(/^Reason/)).toHaveValue('Waits at the door');
  });

  /** Decides something, up to the last click. */
  const decide = async (what: string) => {
    const { user, dialog } = await start();
    await user.click(dialog.getByRole('radio', { name: what }));
    await user.type(dialog.getByLabelText(/^Reason/), 'Knows the way');
    await user.click(dialog.getByRole('button', { name: 'Review' }));
    await settled();
    return { user, dialog };
  };
  /** Keeps what is sent, and answers like a server that did it. */
  const listen = (path: string) => {
    const sent: unknown[] = [];
    service.use(
      http.post(`*/v1/orders/4128/${path}`, async ({ request }) => {
        sent.push(await request.json());
        return HttpResponse.json({ ...offered, state: 'ASSIGNED' });
      }),
    );
    return sent;
  };

  it('pins an offer only if its courier has not changed', async () => {
    const sent = listen('assign');
    const { user, dialog } = await decide('Pin to K-07');
    await user.click(dialog.getByRole('button', { name: 'Pin #4128 to K-07' }));
    await waitFor(() => {
      expect(sent).toEqual([{ reason: 'Knows the way', courierId: 'K-07', version: 3, pin: true }]);
    });
  });

  it('gives an order to somebody without a signal, but only if that is said', async () => {
    const lost = {
      ...candidate('K-11', { version: 8, obstacle: 'SIGNAL_LOST', cost: null }),
      pickupAt: null,
      deliveryAt: null,
    };
    service.use(
      http.get('*/v1/orders/:id/candidates', () => HttpResponse.json({ orderId: 4128, items: [lost] })),
    );
    const sent = listen('assign');
    const { user, dialog } = await start(/K-11/);
    const option = dialog.getByRole('radio', { name: /^K-11\s*Signal lost, arrival unknown$/ });
    expect(option).not.toBeChecked();
    await user.type(dialog.getByLabelText(/^Reason/), 'Stands in the shop');
    expect(dialog.getByRole('button', { name: 'Review' })).toBeDisabled();
    expect(dialog.getByText('Choose a courier first.')).toBeVisible();
    await user.click(option);
    await user.click(dialog.getByRole('button', { name: 'Review' }));
    expect(dialog.getByText(/^Nobody knows where/)).toHaveTextContent('Nobody knows where K-11 is.');
    expect(dialog.getAllByRole('row').map((row) => row.textContent)).toEqual(
      expect.arrayContaining([
        expect.stringMatching(/^Arrives.*unknown$/),
        expect.stringMatching(/^Cost.*unknown$/),
      ]),
    );
    await settled();
    await user.click(dialog.getByRole('button', { name: 'Give #4128 to K-11' }));
    await waitFor(() => {
      expect(sent).toEqual([{ reason: 'Stands in the shop', courierId: 'K-11', version: 8 }]);
    });
  });

  it('sends one request for two quick clicks', async () => {
    const sent = listen('unassign');
    const { dialog } = await decide('Unassign');
    const confirm = dialog.getByRole('button', { name: 'Unassign #4128' });
    act(() => {
      confirm.click();
      confirm.click();
    });
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).toBeNull();
    });
    expect(sent).toHaveLength(1);
  });

  it('says who has the order as far as somebody saw', async () => {
    const sent = listen('unassign');
    const { user, dialog } = await decide('Unassign');
    await user.click(dialog.getByRole('button', { name: 'Unassign #4128' }));
    await waitFor(() => {
      expect(sent).toEqual([{ reason: 'Knows the way', courierId: 'K-07' }]);
    });
  });

  it('takes an order from nobody who was not on the screen', async () => {
    const sent = listen('unassign');
    const { user, dialog } = await decide('Unassign');
    say('changes', { orders: [{ ...offered, courierId: 'K-04' }] });
    expect(await screen.findByRole('heading', { level: 1, hidden: true })).toHaveTextContent('K-04');
    expect(dialog.getByText(/offer is withdrawn/)).toHaveTextContent('K-07’s offer is withdrawn.');
    await user.click(dialog.getByRole('button', { name: 'Unassign #4128' }));
    expect(await dialog.findByText('Something happened to #4128 while you were deciding.')).toBeVisible();
    expect(sent).toEqual([]);
  });

  it.each([
    ['without an answer', () => HttpResponse.error()],
    ['if the server fails, even if it is only busy', () => problem(503, 'busy', 'Nothing was changed.')],
  ])('does not claim to know what happened %s, and looks again', async (_, fail) => {
    let looked: () => void = () => undefined;
    service.use(
      http.post('*/v1/orders/4128/unassign', fail),
      http.get('*/v1/orders/4128', async () => {
        await new Promise<void>((done) => (looked = done));
        return HttpResponse.json(order());
      }),
    );
    const { user, dialog } = await decide('Unassign');
    await user.click(dialog.getByRole('button', { name: 'Unassign #4128' }));
    expect(await dialog.findByText('Nobody knows whether the override was saved.')).toBeVisible();
    expect(dialog.getByRole('alert')).toHaveTextContent('Loading #4128 again.');
    expect(dialog.getByRole('button', { name: 'Loading' })).toBeDisabled();
    looked();
    await user.click(await dialog.findByRole('button', { name: 'Decide again' }));
    expect(dialog.getByText('Now without a courier.')).toBeVisible();
    expect(dialog.getByLabelText(/^Reason/)).toHaveValue('Knows the way');
  });
});

it('shows a reader why, but no way to change it', async () => {
  await openConsole('/orders/4128', 'READER');
  expect(await screen.findByRole('heading', { level: 1 })).toHaveTextContent('Why #4128 is offered to K-07');
  expect(await screen.findByRole('button', { name: 'K-07 Offered' })).toBeVisible();
  expect(screen.queryByRole('button', { name: 'Override' })).toBeNull();
  expect(screen.queryByRole('button', { name: 'Cancel order' })).toBeNull();
});

it('says that there is no such order', async () => {
  service.use(http.get('*/v1/orders/99', () => problem(404, 'not_found', 'There is no such order.')));
  expect(board.orders.some(({ id }) => id === 99)).toBe(false);
  await openConsole('/orders/99');
  expect(await screen.findByRole('heading', { name: 'There is no such order' })).toBeVisible();
});
