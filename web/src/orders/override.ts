import type { Candidate, Courier, Order } from '../api/client';
import { clock, spare } from '../ui/time';
import { canBeChosen, isValid, points } from './candidates';

export type Act = 'move' | 'pin' | 'unpin' | 'drop';

/** What a dispatcher has decided, before it is sent. */
export type Decision = { act: 'move'; to: Candidate } | { act: Exclude<Act, 'move'>; to: null };

/** What can be done with an order at the moment. */
export function acts({ state, pinned }: Order): Act[] {
  if (state === 'PLACED') return ['move'];
  return ['move', pinned ? 'unpin' : 'pin', 'drop'];
}

/** Those who can be chosen, the best first, and those who cannot. The one who has the order is in neither. */
export function options(candidates: Candidate[], order: Order, couriers?: ReadonlyMap<string, Courier>) {
  const others = candidates.filter(({ courierId }) => courierId !== order.courierId);
  const isOpen = (each: Candidate) => canBeChosen(each, order, couriers?.get(each.courierId));
  return { open: others.filter(isOpen), closed: others.filter((each) => !isOpen(each)) };
}

interface Warning {
  title: string;
  text: string;
  /** For the list and the button. */
  short: string;
  /** Whether no promise and no shift is broken. */
  calm?: true;
}

/** What has to be said before somebody insists, or null if there is nothing to say. */
export function warning(to: Candidate, order: Order): Warning | null {
  const minutes = Math.max(Math.round(to.obstacleMinutes), 1);
  switch (to.obstacle) {
    case 'TOO_LATE': {
      const late = to.deliveryAt ? spare(to.deliveryAt, order.dueUntil).text : `${minutes} min late`;
      const ends = clock(order.dueUntil);
      const when = !to.deliveryAt
        ? `Nobody knows when ${to.courierId} arrives, and the promise ends at ${ends}.`
        : clock(to.deliveryAt) === ends
          ? `${to.courierId} arrives just after the promise ends at ${ends}.`
          : `${to.courierId} arrives at ${clock(to.deliveryAt)}, the promise ends at ${ends}.`;
      return {
        title: 'This breaks a promise.',
        text: `${when} The recipient sees the new time.`,
        short: late,
      };
    }
    case 'BREAKS_PROMISE': {
      // Only what is added. The other order may have been late before.
      const other = to.obstacleOrderId === null ? null : `#${to.obstacleOrderId}`;
      return {
        title: 'This breaks a promise.',
        text: `${other ?? 'Another order'}, which ${to.courierId} has already, is late by ${minutes} min more than without this. Its recipient sees the new time.`,
        short: `${other ?? 'another order'} late by ${minutes} min more`,
      };
    }
    case 'SHIFT_ENDS':
      return {
        title: 'This is longer than the shift.',
        text: `${to.courierId} is done ${minutes} min after the shift ends.`,
        short: `${minutes} min over the shift`,
      };
    case 'REFUSED':
      return {
        title: `${to.courierId} had this order before.`,
        text: 'It rejected it, gave it back or lost it a short time ago.',
        short: 'gave it up before',
        calm: true,
      };
    case 'SIGNAL_LOST':
      return {
        title: `Nobody knows where ${to.courierId} is.`,
        text: 'Its last position is older than 60 s, so there is no cost and no time of arrival. The plan takes an order back from somebody who is silent for three minutes. A pin prevents that.',
        short: 'signal lost',
        calm: true,
      };
    default:
      return null;
  }
}

/** How the arrival is told in the list of couriers. */
export function arrival(to: Candidate, order: Order): { text: string; late: boolean } {
  if (to.obstacle === 'SIGNAL_LOST') return { text: 'Signal lost, arrival unknown', late: false };
  const at = to.deliveryAt ? `Arrives ${clock(to.deliveryAt)}` : 'Arrival unknown';
  if (to.deliveryAt && Date.parse(to.deliveryAt) > Date.parse(order.dueUntil)) {
    return { text: `${at}, ${spare(to.deliveryAt, order.dueUntil).text}`, late: true };
  }
  const why = warning(to, order);
  return why ? { text: `${at}, ${why.short}`, late: !why.calm } : { text: at, late: false };
}

export const costOf = (candidate: Candidate | undefined) =>
  !candidate || candidate.obstacle === 'SIGNAL_LOST'
    ? 'unknown'
    : isValid(candidate)
      ? points(candidate.cost?.total ?? 0)
      : 'not valid';

/** What happens, in the words of the design. */
export function consequence(decision: Decision, order: Order): string {
  const who = order.courierId ?? '';
  const asked = order.state === 'OFFERED';
  switch (decision.act) {
    case 'move': {
      const to = decision.to.courierId;
      if (order.state === 'PLACED') return `${to} gets it now, without an offer.`;
      return `${asked ? `${who}’s offer is withdrawn` : `${who} loses the order`} and ${to} gets it now, without an offer.`;
    }
    case 'pin':
      return `${asked ? `${who} has the order from now on, without an answer to the offer.` : `${who} keeps the order until it is delivered or given back.`} Planning will not move it.`;
    case 'unpin':
      return `${who} keeps the order for now. Planning may give it to somebody else if ${who} falls behind or loses the signal.`;
    case 'drop':
      return `${asked ? `${who}’s offer is withdrawn.` : `${who} loses the order.`} The order has no courier until the next round, and the plan does not ask ${who} again for ten minutes.`;
  }
}

export function question(decision: Decision, { id, courierId }: Order): { title: string; button: string } {
  switch (decision.act) {
    case 'move':
      return {
        title: `Give #${id} to ${decision.to.courierId}?`,
        button: `Give #${id} to ${decision.to.courierId}`,
      };
    case 'pin':
      return { title: `Pin #${id} to ${courierId ?? ''}?`, button: `Pin #${id} to ${courierId ?? ''}` };
    case 'unpin':
      return { title: `Unpin #${id}?`, button: `Unpin #${id}` };
    case 'drop':
      return { title: `Unassign #${id}?`, button: `Unassign #${id}` };
  }
}

/** Where an order is, for somebody who does not know whether their override was saved. */
export function whereabouts({ id, state, courierId, pinned }: Order): string {
  const who = courierId ?? 'somebody';
  switch (state) {
    case 'PLACED':
      return `#${id} has no courier now.`;
    case 'OFFERED':
      return `#${id} is offered to ${who} now.`;
    case 'ASSIGNED':
      return `#${id} is ${pinned ? 'pinned to' : 'with'} ${who} now.`;
    case 'PICKED_UP':
      return `#${id} is on board of ${who} now.`;
    case 'DELIVERED':
      return `#${id} was delivered by ${who}.`;
    case 'CANCELLED':
      return `#${id} was cancelled.`;
  }
}

/** Whether a refusal means that somebody else was faster, so that it makes sense to look again. */
export interface Failure {
  title: string;
  /** What happened. */
  what: string;
  /** What is true now. */
  then: string;
  again: boolean;
}

/** What went wrong, for each refusal of the server. */
export function failure(code: string, detail: string, decision: Decision, order: Order): Failure {
  const to = decision.act === 'move' ? decision.to.courierId : (order.courierId ?? 'The courier');
  const title = 'Override not saved';
  const nothing = `Nothing was moved${order.courierId ? `, and #${order.id} was ${order.state === 'OFFERED' ? 'offered to' : 'with'} ${order.courierId} before` : ''}.`;
  const elsewhere = {
    title,
    what: `Something happened to #${order.id} while you were deciding.`,
    then: 'Nothing was moved. Look at the order before you decide again.',
    again: true,
  };
  switch (code) {
    case 'changed':
      // Only who gets an order has a plan that is checked. Otherwise the order itself is somewhere else.
      if (decision.act !== 'move' && !(decision.act === 'pin' && order.state === 'OFFERED')) return elsewhere;
      return { title, what: `${to}’s plan changed while you were deciding.`, then: nothing, again: true };
    case 'off_duty':
      return { title, what: `${to} is not on duty any more.`, then: nothing, again: true };
    case 'does_not_fit':
      return { title, what: `${to} has no room for #${order.id}.`, then: nothing, again: true };
    case 'wrong_state':
      return elsewhere;
    case 'forbidden':
      return {
        title,
        what: 'Your key does not allow this any more.',
        then: 'Nothing was moved.',
        again: false,
      };
    default:
      return { title, what: detail, then: 'Nothing was moved.', again: true };
  }
}
