import { expect } from '@playwright/test';
import { DOUBLE_TAP, isPhone, open, review, test } from './console';

const LATER = 90_000;

test('an order is explained and given to somebody else', async ({ page, world }) => {
  const { id } = await world.order(5);
  const { courierId } = await world.offered(id);
  await open(page, `/orders/${id}`);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(
    `Why #${id} is offered to ${courierId ?? ''}`,
  );
  await expect(page.getByText(/^\d+ s left$/)).toBeVisible();
  await expect(page.getByText('Lowest valid cost.', { exact: false })).toBeVisible();

  // Why somebody else lost.
  await page.getByRole('button', { name: /^E-09/ }).last().click();
  await expect(page.getByText('It holds 4 units and the order has 5.')).toBeVisible();

  const dialog = await review(page, 'Reassign', 'Waits at the door', 'E-02');
  await expect(dialog.getByRole('heading')).toHaveText(`Give #${id} to E-02?`);
  await dialog.getByRole('button', { name: `Give #${id} to E-02` }).click();
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is now with E-02`);
  await expect(page.getByRole('status').filter({ hasText: 'Override recorded' })).toContainText(
    'Reason: Waits at the door',
  );
  await expect(page.getByText('first key gave it to E-02.', { exact: false })).toBeVisible();
  expect(await world.read(id)).toMatchObject({ state: 'ASSIGNED', courierId: 'E-02', pinned: false });

  // Then pinned, unpinned and taken away.
  const pin = await review(page, 'Pin to E-02', 'Promised to the shop');
  await pin.getByRole('button', { name: `Pin #${id} to E-02` }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is pinned to E-02`);
  const unpin = await review(page, 'Unpin', 'Not needed any more');
  await unpin.getByRole('button', { name: `Unpin #${id}` }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is now with E-02`);
  const drop = await review(page, 'Unassign', 'The bag is broken');
  await drop.getByRole('button', { name: `Unassign #${id}` }).click();
  await expect(drop).toBeHidden();
  await expect.poll(async () => (await world.read(id)).courierId).not.toBe('E-02');
  await expect(page.getByText('first key took it from E-02.', { exact: false })).toBeVisible();
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('an offer can be pinned, which is the same as giving it', async ({ page, world }) => {
  const { id } = await world.order(2);
  const { courierId } = await world.offered(id);
  const who = courierId ?? '';
  await open(page, `/orders/${id}`);
  const dialog = await review(page, `Pin to ${who}`, 'Knows the way');
  await dialog.getByRole('button', { name: `Pin #${id} to ${who}` }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is pinned to ${who}`);
  expect(await world.read(id)).toMatchObject({ state: 'ASSIGNED', courierId: who, pinned: true });
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('a broken promise is said before it happens', async ({ page, world }) => {
  const { id } = await world.order(2, 4);
  await open(page, `/orders/${id}`);
  await expect(page.getByRole('heading', { level: 1 })).toContainText(`#${id}`);
  const dialog = await review(page, 'Reassign', 'The recipient agreed to wait', 'E-06');
  await expect(dialog.getByText('This breaks a promise.')).toBeVisible();
  await expect(dialog.getByText('not valid')).toBeVisible();
  await dialog.getByRole('button', { name: /^Give to E-06, \d+ min late$/ }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is now with E-06`);
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('a plan that changed meanwhile moves nothing and keeps the reason', async ({ page, world }) => {
  test.setTimeout(LATER);
  const { id } = await world.order(2);
  await world.offered(id);
  await open(page, `/orders/${id}`);
  const dialog = await review(page, 'Reassign', 'Waits at the door', 'E-02');
  // Somebody else gives E-02 another order at the same moment.
  const other = await world.order(1);
  await world.assign(other.id, 'E-02', 'Test');
  await dialog.getByRole('button', { name: `Give #${id} to E-02` }).click();
  await expect(dialog.getByRole('heading')).toHaveText('Override not saved');
  await expect(dialog.getByRole('alert')).toContainText('E-02’s plan changed while you were deciding.');
  expect((await world.read(id)).courierId).not.toBe('E-02');

  await dialog.getByRole('button', { name: 'See new costs' }).click();
  await expect(dialog.getByLabel(/^Reason/)).toHaveValue('Waits at the door');
  await expect(dialog.locator('label.option', { hasText: 'E-02' })).toBeVisible();
  await page.waitForTimeout(500);
  await dialog.getByRole('button', { name: 'Review' }).click();
  await page.waitForTimeout(DOUBLE_TAP);
  await dialog.getByRole('button', { name: `Give #${id} to E-02` }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is now with E-02`);
  await world.call('POST', `/v1/orders/${id}/cancel`);
  await world.call('POST', `/v1/orders/${other.id}/cancel`);
});

test('the dialog works with the keyboard and changes nothing when it is left', async ({ page, world }) => {
  test.skip(isPhone(page), 'The keyboard');
  const { id } = await world.order(2);
  await world.offered(id);
  await open(page, `/orders/${id}`);
  const button = page.getByRole('button', { name: 'Override', exact: true });
  await button.focus();
  await page.keyboard.press('Enter');
  const dialog = page.getByRole('dialog');
  await expect(dialog.getByRole('heading')).toBeFocused();
  await page.keyboard.press('Tab');
  await page.keyboard.press('ArrowRight');
  await expect(dialog.getByRole('radio', { name: /^Pin to/ })).toBeChecked();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(button).toBeFocused();
  expect((await world.read(id)).pinned).toBe(false);
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('an order is cancelled only with a reason, which stays with it', async ({ page, world }) => {
  const { id } = await world.order(2);
  await open(page, `/orders/${id}`);
  await page.getByRole('button', { name: 'Cancel order' }).click();
  const dialog = page.getByRole('dialog');
  const confirm = dialog.getByRole('button', { name: `Cancel #${id}` });
  await expect(confirm).toBeDisabled();
  await dialog.getByRole('textbox', { name: /^Reason/ }).fill('The kitchen is closed');
  await confirm.click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} was cancelled`);
  await expect(page.getByText('The kitchen is closed')).toBeVisible();
  await expect(page.getByRole('button', { name: /^Override/ })).toHaveCount(0);
  expect((await world.read(id)).state).toBe('CANCELLED');
});
