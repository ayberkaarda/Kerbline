import { defineConfig, devices } from '@playwright/test';
import { CONSOLE } from './e2e/target';

/**
 * The tests run against a complete stack without the sample city. They make their own couriers and orders, and end
 * everything else that is going on there (e2e/target.ts).
 */
export default defineConfig({
  testDir: 'e2e',
  // All tests share one city.
  workers: 1,
  forbidOnly: !!process.env['CI'],
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: {
    baseURL: CONSOLE,
    timezoneId: 'Europe/Ljubljana',
    trace: 'retain-on-failure',
    actionTimeout: 10_000,
  },
  projects: [
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1440, height: 900 } } },
    { name: 'phone', use: { ...devices['Pixel 7'], viewport: { width: 390, height: 844 } } },
  ],
});
