import { expect, type Page } from '@playwright/test';
import { expectAccessible, expectNoSidewaysScroll, isPhone, open, review, show, test } from './console';
import type { World } from './world';

interface City {
  world: World;
  /** Assigned by hand, and much too late. */
  late: number;
  /** Too big for everybody. */
  waiting: number;
  /** A question to somebody. */
  offered: number;
}

/** Every screen, each with something that shows that it has loaded. */
const screens: Record<string, (page: Page, city: City) => Promise<void>> = {
  'sign in': async (page) => {
    await page.goto('/');
    await expect(page.getByRole('heading', { name: 'Open the console' })).toBeVisible();
  },
  'live operations': async (page, { waiting }) => {
    await open(page);
    await show(page, 'No courier');
    await expect(page.getByRole('link', { name: new RegExp(`#${waiting}`) })).toBeVisible();
  },
  'orders at risk': async (page) => {
    await open(page, '/?courier=E-06');
    await show(page, 'At risk');
    await expect(page.getByRole('button', { name: /^E-06 to/ })).toBeVisible();
  },
  couriers: async (page) => {
    await open(page, '/?courier=E-06');
    if (!isPhone(page)) await page.getByRole('button', { name: 'All couriers' }).click();
    await show(page, 'Couriers');
    await expect(page.getByRole('button', { name: /^E-09 Free/ })).toBeVisible();
  },
  'order without a courier': async (page, { waiting }) => {
    await open(page, `/orders/${waiting}`);
    await expect(page.getByRole('heading', { name: 'Cost of each courier' })).toBeVisible();
  },
  'order explained': async (page, { offered }) => {
    await open(page, `/orders/${offered}`);
    await expect(page.getByRole('heading', { name: 'What happened' })).toBeVisible();
  },
  'order after an override': async (page, { late }) => {
    await open(page, `/orders/${late}`);
    await expect(page.getByText('Override recorded', { exact: false })).toBeVisible();
  },
  'override dialog': async (page, { late }) => {
    await open(page, `/orders/${late}`);
    await page.getByRole('button', { name: /^Override/ }).click();
    await expect(page.getByRole('dialog').getByText('E-02')).toBeVisible();
  },
  'promise warning': async (page, { late }) => {
    await open(page, `/orders/${late}`);
    await review(page, 'Reassign', 'The recipient agreed to wait', 'E-02');
    await expect(page.getByText('This breaks a promise.')).toBeVisible();
  },
  'cancel dialog': async (page, { waiting }) => {
    await open(page, `/orders/${waiting}`);
    await page.getByRole('button', { name: 'Cancel order' }).click();
    await expect(page.getByRole('dialog')).toBeVisible();
  },
  'missing order': async (page) => {
    await open(page, '/orders/999999999');
    await expect(page.getByRole('heading', { name: 'There is no such order' })).toBeVisible();
  },
  'missing page': async (page) => {
    await open(page, '/nothing');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  },
};

test('every screen is accessible and fits its width', async ({ page, world }) => {
  test.setTimeout(180_000);
  const late = await world.order(2, 4);
  await world.assign(late.id, 'E-06', 'Nobody else is near');
  const waiting = await world.order(8);
  const offered = await world.order(5);
  await world.offered(offered.id);
  const city = { world, late: late.id, waiting: waiting.id, offered: offered.id };

  for (const [name, visit] of Object.entries(screens)) {
    await test.step(name, async () => {
      // A page of the same origin without the console, which could still be opening with the key.
      await page.goto('/config.json');
      await page.evaluate(() => {
        sessionStorage.clear();
      });
      await visit(page, city);
      await expectNoSidewaysScroll(page);
      await expectAccessible(page);
      if (isPhone(page)) {
        await page.setViewportSize({ width: 360, height: 700 });
        await expectNoSidewaysScroll(page);
        await page.setViewportSize({ width: 390, height: 844 });
      }
    });
  }
  for (const { id } of [late, waiting, offered]) await world.call('POST', `/v1/orders/${id}/cancel`);
});
