import type { Assignment, History, Order } from '../api/client';
import { millis } from '../ui/time';
import { gaveUp } from '../ui/words';

/** Something that happened to an order. */
export interface Event {
  at: string;
  what: string;
  /** What a person wrote about it. */
  reason: string | null;
  by: 'plan' | 'person' | 'courier' | 'shop';
}

const STRATEGIES = ['nearest', 'matching', 'insertion'];

/** Whether the plan gave the order to the courier, and not a person. */
export const isPlanned = ({ offeredUntil }: Pick<Assignment, 'offeredUntil'>) => offeredUntil !== null;

const how = ({ madeBy }: Assignment) => (STRATEGIES.includes(madeBy) ? ` (${madeBy})` : '');

/** Everything that is known about an order, the newest first. */
export function story(order: Order, history: History | undefined): Event[] {
  const events: Event[] = [{ at: order.placedAt, what: 'The shop placed it.', reason: null, by: 'shop' }];
  const add = (at: string | null, what: string, by: Event['by'], reason: string | null = null) => {
    if (at !== null) events.push({ at, what, by, reason });
  };

  for (const assignment of history?.assignments ?? []) {
    const { courierId, answer, ending, endedAt, note } = assignment;
    if (isPlanned(assignment)) {
      const said = answer === 'ACCEPTED' ? ' It accepted.' : '';
      add(assignment.madeAt, `The plan${how(assignment)} offered it to ${courierId}.${said}`, 'plan');
    }
    // The other endings are told by the state of the order, or by the person who decided.
    if (ending !== null && !['DELIVERED', 'CANCELLED', 'UNASSIGNED'].includes(ending)) {
      add(endedAt, gaveUp({ courierId, ending }), 'courier', note);
    }
  }
  const cancelled = history?.interventions.find(({ action }) => action === 'CANCEL');
  const pins = (history?.interventions ?? []).filter(({ action }) => action === 'PIN');
  for (const { action, courierId, reason, madeBy, madeAt } of history?.interventions ?? []) {
    switch (action) {
      case 'ASSIGN': {
        const pinned = pins.some((pin) => pin.madeAt === madeAt);
        add(
          madeAt,
          `${madeBy} gave it to ${courierId ?? 'a courier'}${pinned ? ' and pinned it' : ''}.`,
          'person',
          reason,
        );
        break;
      }
      case 'UNASSIGN':
        add(madeAt, `${madeBy} took it from ${courierId ?? 'its courier'}.`, 'person', reason);
        break;
      case 'PIN':
        if (!history?.interventions.some((each) => each.action === 'ASSIGN' && each.madeAt === madeAt)) {
          add(madeAt, `${madeBy} pinned it to ${courierId ?? 'its courier'}.`, 'person', reason);
        }
        break;
      case 'UNPIN':
        add(madeAt, `${madeBy} took off the pin.`, 'person', reason);
        break;
      case 'CANCEL':
        add(madeAt, `${madeBy} cancelled it.`, 'person', reason);
        break;
    }
  }
  add(
    order.pickedUpAt,
    `${order.courierId ?? 'The courier'} picked it up at ${order.pickup.name}.`,
    'courier',
  );
  add(order.deliveredAt, `${order.courierId ?? 'The courier'} delivered it.`, 'courier');
  if (cancelled === undefined) add(order.cancelledAt, 'It was cancelled.', 'shop');
  return events
    .map((event, i) => ({ event, i }))
    .sort((a, b) => millis(b.event.at) - millis(a.event.at) || b.i - a.i)
    .map(({ event }) => event);
}
