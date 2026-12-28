import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test as base } from '@playwright/test';
import { World } from './world';

/** Every file of tests has the couriers of the small city, and begins with an empty board. */
export const test = base.extend<object, { world: World }>({
  world: [
    // The first argument has to be a pattern, even if nothing is needed.
    // eslint-disable-next-line no-empty-pattern
    async ({}, use) => {
      const world = new World();
      await world.clear();
      await world.couriers();
      await use(world);
      world.stop();
      await world.revokeKeys();
      await world.clear();
    },
    { scope: 'worker' },
  ],
});

/** Opens a page the way a visitor does. */
export async function open(page: Page, path = '/') {
  await page.goto(path);
  await page.getByRole('button', { name: 'Open the sample city' }).click();
  await expect(page.getByText('Sample data', { exact: true })).toBeVisible();
}

export async function openWith(page: Page, key: string, path = '/') {
  await page.goto(path);
  await page.getByLabel('API key').fill(key);
  await page.getByRole('button', { name: 'Open', exact: true }).click();
}

export const isPhone = (page: Page) => (page.viewportSize()?.width ?? 0) <= 720;

/** The lists stand side by side on a wide screen and behind tabs on a phone. */
export async function show(page: Page, list: 'No courier' | 'At risk' | 'Couriers') {
  if (isPhone(page)) {
    await page
      .getByRole('group', { name: 'Show' })
      .getByRole('button', { name: new RegExp(`^${list}`) })
      .click();
  }
}

/** An order in a list. Its sign on the map leads to it too. */
export const row = (page: Page, id: number) =>
  page.getByRole('listitem').getByRole('link', { name: new RegExp(`#${id}`) });

/** A tap that comes this soon after the last step does not count. */
export const DOUBLE_TAP = 650;

/** Opens the dialog of an order and gets as far as the question at the end. */
export async function review(page: Page, act: string, reason: string, courier?: string) {
  await page.getByRole('button', { name: /^Override/ }).click();
  const dialog = page.getByRole('dialog');
  if (act !== 'Reassign') await dialog.getByText(act, { exact: true }).click();
  if (courier) await dialog.locator('label.option', { hasText: courier }).click();
  await dialog.getByLabel(/^Reason/).fill(reason);
  await dialog.getByRole('button', { name: 'Review' }).click();
  await expect(dialog.getByRole('button', { name: 'Back' })).toBeVisible();
  await page.waitForTimeout(DOUBLE_TAP);
  return dialog;
}

export async function expectAccessible(page: Page) {
  // Colours are measured after everything has arrived. An animation can also end by being cancelled.
  await page.evaluate(() =>
    Promise.allSettled(document.getAnimations().map((animation) => animation.finished)),
  );
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => `${id}: ${nodes.map((node) => node.html).join('\n')}`)).toEqual(
    [],
  );
}

export async function expectNoSidewaysScroll(page: Page) {
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth),
  ).toBeLessThanOrEqual(0);
}
