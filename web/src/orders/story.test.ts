import { expect, it } from 'vitest';
import { at, order } from '../test/samples';
import { assignment, history } from '../test/service';
import { story } from './story';

it('says who cancelled it and why, once', () => {
  const events = story(
    order({ state: 'CANCELLED', placedAt: at(-9), cancelledAt: at(-1) }),
    history({
      assignments: [],
      interventions: [
        {
          action: 'CANCEL',
          courierId: null,
          reason: 'The kitchen is closed',
          madeBy: 'desk',
          madeAt: at(-1),
        },
      ],
    }),
  );
  expect(events.map(({ what, reason }) => [what, reason])).toEqual([
    ['desk cancelled it.', 'The kitchen is closed'],
    ['The shop placed it.', null],
  ]);
});

it('tells what happened, the newest first', () => {
  const events = story(
    order({ state: 'ASSIGNED', courierId: 'K-06', placedAt: at(-9) }),
    history({
      assignments: [
        assignment({ courierId: 'K-06', madeBy: 'desk', madeAt: at(-1), offeredUntil: null }),
        assignment({ madeAt: at(-3), ending: 'REJECTED', endedAt: at(-2), note: 'Flat tyre' }),
      ],
      interventions: [
        { action: 'ASSIGN', courierId: 'K-06', reason: 'Waits at the door', madeBy: 'desk', madeAt: at(-1) },
        { action: 'PIN', courierId: 'K-06', reason: 'Waits at the door', madeBy: 'desk', madeAt: at(-1) },
      ],
    }),
  );
  expect(events.map(({ what, reason }) => [what, reason])).toEqual([
    ['desk gave it to K-06 and pinned it.', 'Waits at the door'],
    ['K-07 rejected it.', 'Flat tyre'],
    ['The plan (matching) offered it to K-07.', null],
    ['The shop placed it.', null],
  ]);
});
