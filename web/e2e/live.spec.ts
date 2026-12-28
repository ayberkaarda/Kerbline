import { expect } from '@playwright/test';
import { isPhone, open, row, show, test } from './console';

test('an order appears by itself, with the reason why nobody has it', async ({ page, world }) => {
  await open(page);
  await show(page, 'No courier');
  await expect(page.getByText('Every order has a courier')).toBeVisible();
  const { id } = await world.order(8);
  await expect(row(page, id)).toContainText('8 units, more than anybody on duty can carry.');
  await row(page, id).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} has no courier`);
  await world.call('POST', `/v1/orders/${id}/cancel`);
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} was cancelled`);
});

test('a late order leads to its courier and to the reasons', async ({ page, world }) => {
  const { id } = await world.order(2, 4);
  await world.assign(id, 'E-06', 'Nobody else is near');
  await open(page, '/?courier=E-02');
  await show(page, 'At risk');
  await expect(page.getByText(/min late$/).last()).toBeVisible();
  const risk = page.getByRole('button', { name: /^E-06 to 9 Cinder Row/ });
  await expect(risk).toHaveAttribute('aria-pressed', 'false');
  await risk.click();
  await expect(page).toHaveURL(/courier=E-06/);
  await expect(risk).toHaveAttribute('aria-pressed', 'true');
  await show(page, 'Couriers');
  await expect(page.getByText(`Pick up #${id} at Copper Ladle`)).toBeVisible();
  await page.getByRole('link', { name: /^See why E-06 was chosen/ }).click();
  await expect(page.getByRole('heading', { level: 1 })).toHaveText(`#${id} is now with E-06`);
  await expect(page.getByText('Reason: Nobody else is near').first()).toBeVisible();
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('the couriers on the map can be reached with the arrow keys', async ({ page, world }) => {
  expect(world).toBeDefined();
  await open(page, '/?courier=E-02');
  const marker = (id: string) => page.getByRole('button', { name: new RegExp(`^${id}, `) });
  await expect(marker('E-02')).toHaveAttribute('aria-pressed', 'true');
  await marker('E-02').focus();
  await page.keyboard.press('ArrowRight');
  await expect(marker('E-06')).toBeFocused();
  await expect(marker('E-06')).toBeInViewport();
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(/courier=E-06/);
});

test('the stops and the signs on the map lead to their orders without a mouse', async ({ page, world }) => {
  const waiting = await world.order(8);
  const given = await world.order(2);
  await world.assign(given.id, 'E-02', 'Test');
  await open(page, '/?courier=E-02');
  const stops = page.getByRole('group', { name: /^Stops of E-02/ }).getByRole('link');
  await expect(stops).toHaveCount(2);
  await stops.first().focus();
  await page.keyboard.press('ArrowRight');
  await expect(stops.last()).toBeFocused();
  await expect(stops.last()).toHaveAccessibleName(new RegExp(`^Stop 2, drop #${given.id} at 9 Cinder Row`));
  await page.keyboard.press('Enter');
  await expect(page).toHaveURL(new RegExp(`/orders/${given.id}$`));

  await page.goto('/?courier=E-02');
  await page
    .getByRole('group', { name: /^Orders without a courier/ })
    .getByRole('link', { name: new RegExp(`^#${waiting.id} without a courier at Copper Ladle`) })
    .press('Enter');
  await expect(page).toHaveURL(new RegExp(`/orders/${waiting.id}$`));
  for (const { id } of [waiting, given]) await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('somebody who falls silent is shown as lost', async ({ page, world }) => {
  test.setTimeout(100_000);
  expect(world).toBeDefined();
  await open(page, '/?courier=E-11');
  // The server says nothing about it, so the page has to notice.
  await expect(page.getByRole('button', { name: /^E-11, scooter, signal lost/ })).toBeAttached({
    timeout: 70_000,
  });
  await show(page, 'Couriers');
  await expect(page.getByText(/The last position is older than the 60 s limit/)).toBeVisible();
});

test('a lost connection is said, and the page comes back by itself', async ({ page, world }) => {
  await open(page);
  await show(page, 'No courier');
  await expect(page.getByText('Every order has a courier')).toBeVisible();
  // The browser cannot be told to end a stream that is open already, so the next one is refused.
  await page.route('**/v1/live', (route) => route.abort());
  await page.reload();
  await expect(page.getByText('Connection lost.')).toBeVisible();
  await page.unroute('**/v1/live');
  // Nobody presses "Try now". The longest pause between two tries is 15 seconds.
  await expect(page.getByText('Sample data', { exact: true })).toBeVisible({ timeout: 20_000 });
  const { id } = await world.order(8);
  await expect(row(page, id)).toBeVisible();
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('the map moves by dragging and comes back with a button', async ({ page, world }) => {
  test.skip(isPhone(page), 'The mouse');
  expect(world).toBeDefined();
  await open(page, '/?courier=E-02');
  const marker = page.getByRole('button', { name: /^E-07, / });
  await expect(marker).toBeVisible();
  await page.waitForTimeout(600);
  const before = await marker.boundingBox();
  await page.mouse.move(700, 600);
  await page.mouse.down();
  await page.mouse.move(600, 560, { steps: 5 });
  await page.mouse.up();
  await expect
    .poll(async () => Math.round((await marker.boundingBox())?.x ?? 0))
    .toBeLessThan((before?.x ?? 0) - 60);
  await page.getByRole('button', { name: 'Show everything' }).click();
  await expect
    .poll(async () => Math.round((await marker.boundingBox())?.x ?? 0))
    .toBe(Math.round(before?.x ?? 0));
});
