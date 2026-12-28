/** The console under test. */
export const CONSOLE = process.env['CONSOLE_URL'] ?? 'http://localhost:3000';

/**
 * The tests need an empty city. So before and after each file they cancel every order that is waiting, report every
 * order on board as delivered, and end the shift of every courier, whoever they belong to. That cannot be undone. A
 * stack on this computer is there to be played with, and any other one has to be named as such.
 */
const PERMISSION = 'E2E_MAY_CLEAR_THE_CITY';

const { hostname } = new URL(CONSOLE);
if (!['localhost', '127.0.0.1', '[::1]'].includes(hostname) && process.env[PERMISSION] !== 'yes') {
  throw new Error(
    `The browser tests cancel all orders and end all shifts at ${CONSOLE}. Set ${PERMISSION}=yes if nobody needs them.`,
  );
}
