import { act, screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { expect, it } from 'vitest';
import { openConsole } from '../test/console';
import { at } from '../test/samples';
import { history, service } from '../test/service';

it('reads the history again with the board, because a pin that came and went leaves no trace', async () => {
  let say: (text: string) => void = () => undefined;
  service.use(
    http.get('*/v1/live', () => {
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          say = (text) => {
            controller.enqueue(new TextEncoder().encode(text));
          };
        },
      });
      say('event:ready\ndata:{}\n\n');
      return new HttpResponse(stream, { headers: { 'Content-Type': 'text/event-stream' } });
    }),
  );
  await openConsole('/orders/4128');
  await screen.findByText(/^The plan .* offered it to/);
  expect(screen.queryByText('desk took off the pin.')).toBeNull();

  const by = { courierId: 'K-07', reason: 'Knows the way', madeBy: 'desk' };
  service.use(
    http.get('*/v1/orders/:id/history', () =>
      HttpResponse.json(
        history({
          interventions: [
            { ...by, action: 'UNPIN', madeAt: at(-0.2) },
            { ...by, action: 'PIN', madeAt: at(-0.4) },
          ],
        }),
      ),
    ),
  );
  act(() => {
    say('event:ready\ndata:{}\n\n');
  });
  expect(await screen.findByText('desk took off the pin.')).toBeVisible();
});
