import { expect } from '@playwright/test';
import { open, openWith, test } from './console';

test('a wrong key is refused in plain words', async ({ page }) => {
  await openWith(page, 'not-a-real-key-0123456789');
  await expect(page.getByRole('alert')).toContainText('The server does not accept this key.');
  await expect(page.getByLabel('API key')).toBeFocused();
});

test('the key survives a reload and is gone after signing out', async ({ page, world }) => {
  expect(world).toBeDefined();
  await open(page);
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Live operations' })).toBeAttached();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByRole('heading', { name: 'Open the console' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Open the console' })).toBeVisible();
});

test('a reader sees why, and cannot change anything', async ({ page, world }) => {
  const { id } = await world.order(2);
  await world.offered(id);
  await openWith(page, await world.newKey('READER'), `/orders/${id}`);
  await expect(page.getByRole('heading', { level: 1 })).toContainText(`#${id}`);
  await expect(page.getByRole('heading', { name: 'Cost of each courier' })).toBeVisible();
  await expect(page.getByRole('button', { name: /^Override/ })).toHaveCount(0);
  await world.call('POST', `/v1/orders/${id}/cancel`);
});

test('the key of a shop is told what it is for', async ({ page, world }) => {
  await openWith(page, await world.newKey('SHOP'));
  await expect(page.getByRole('alert')).toContainText('This is the key of a shop.');
});

test('nothing is asked of other hosts, and the policy of the page forbids it', async ({
  page,
  baseURL,
  world,
}) => {
  expect(world).toBeDefined();
  const hosts = new Set<string>();
  const refused: string[] = [];
  page.on('request', (request) => hosts.add(new URL(request.url()).origin));
  page.on('console', (message) => {
    if (message.text().includes('Content Security Policy')) refused.push(message.text());
  });
  await open(page);
  await expect(page.getByText('© OpenStreetMap contributors')).toBeVisible();
  await expect(page.locator('canvas').first()).toBeVisible();
  expect([...hosts]).toEqual([new URL(baseURL ?? '').origin]);
  expect(refused).toEqual([]);

  // No such host exists, so nothing would leave this computer without the policy either.
  const refusedBy = await page.evaluate(
    () =>
      new Promise<string>((done) => {
        document.addEventListener('securitypolicyviolation', (event) => {
          done(event.effectiveDirective);
        });
        void fetch('https://kerbline.invalid/').catch(() => {
          setTimeout(() => {
            done('nobody');
          }, 1_000);
        });
      }),
  );
  expect(refusedBy).toBe('connect-src');
  const policy = (await page.request.get('/')).headers()['content-security-policy'];
  expect(policy).toContain("default-src 'none'");
  expect(policy).toContain("script-src 'self'");
});
