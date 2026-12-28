import type { ReactNode } from 'react';
import type { Assignment, Courier, Intervention, Order } from '../api/client';
import { isLost } from '../live/derive';
import { clock, clockOn, lasting, millis, spare } from '../ui/time';
import { gaveUp } from '../ui/words';
import { whole } from '../ui/whole';
import { isPlanned } from './story';

/** The answer to the question that brings somebody to the page. */
export function headline(order: Order, current: Assignment | undefined): string {
  const name = `#${order.id}`;
  const who = order.courierId ?? 'nobody';
  switch (order.state) {
    case 'PLACED':
      return `${name} has no courier`;
    case 'OFFERED':
      return `Why ${name} is offered to ${who}`;
    case 'ASSIGNED':
      if (order.pinned) return `${name} is pinned to ${who}`;
      return current && !isPlanned(current) ? `${name} is now with ${who}` : `Why ${name} is with ${who}`;
    case 'PICKED_UP':
      return `${name} is on board of ${who}`;
    case 'DELIVERED':
      return `${name} was delivered by ${who}`;
    case 'CANCELLED':
      return `${name} was cancelled`;
  }
}

interface Props {
  order: Order;
  courier: Courier | undefined;
  current: Assignment | undefined;
  /** The last thing that a dispatcher did. */
  intervention: Intervention | undefined;
  now: number;
}

/** What is true at the moment, and what comes next. */
export function Status({ order, courier, current, intervention, now }: Props) {
  const who = whole(order.courierId ?? '');
  const drop = courier?.stops.find(({ kind, orderId }) => kind === 'DROPOFF' && orderId === order.id);
  const lost = courier !== undefined && isLost(courier, now);
  const kept = !lost && drop?.beginsAt ? spare(drop.beginsAt, order.dueUntil) : null;
  const arrival =
    kept && drop?.beginsAt ? (
      <>
        {' '}
        It arrives at {clock(drop.beginsAt)}, {kept.late ? <b className="late">{kept.text}</b> : kept.text}.
      </>
    ) : null;
  // The one who has it is the one that the dispatcher decided on.
  const decided = intervention && current?.courierId === intervention.courierId ? intervention : undefined;
  const byHand = decided && current && (!isPlanned(current) || order.pinned) ? decided : undefined;

  let tone = kept?.late ? 'late' : '';
  let text: ReactNode;
  switch (order.state) {
    case 'PLACED': {
      const over = millis(order.dueUntil) < now;
      if (over) tone = 'late';
      const taken = intervention?.action === 'UNASSIGN' && order.previous?.ending === 'UNASSIGNED';
      text = (
        <>
          {taken ? (
            <b>Unassigned at {clock(intervention.madeAt)}.</b>
          ) : (
            <b>{over ? 'The promise is over.' : 'No courier yet.'}</b>
          )}{' '}
          {!taken && order.previous && <>{whole(gaveUp(order.previous))} </>}
          The next round plans it{order.previous ? ' again' : ''}.
          {taken && <Reason>{intervention.reason}</Reason>}
        </>
      );
      break;
    }
    case 'OFFERED': {
      const until = courier?.offer?.expiresAt ?? current?.offeredUntil;
      text = (
        <>
          <b>Offered to {who}.</b>{' '}
          <span aria-live="off">{until ? `${lasting(millis(until) - now)} left` : 'Little time'}</span> to
          accept. If it says no or lets the offer expire, the next round plans #{order.id} again.
        </>
      );
      break;
    }
    case 'ASSIGNED':
      if (byHand) {
        if (tone === '') tone = 'decided';
        text = (
          <>
            <b>
              {order.pinned ? 'Pinned' : 'Override recorded'} at {clock(byHand.madeAt)}.
            </b>{' '}
            {who} has the order{order.pinned ? ', and planning will not move it' : ''}.{arrival}
            <Reason>{byHand.reason}</Reason>
          </>
        );
      } else {
        text = (
          <>
            <b>{who} accepted it.</b>
            {arrival}
          </>
        );
      }
      break;
    case 'PICKED_UP':
      text = (
        <>
          <b>Picked up at {clock(order.pickedUpAt ?? now)}.</b> It stays with {who}, because nobody else can
          deliver it.{arrival}
        </>
      );
      break;
    case 'DELIVERED': {
      const at = order.deliveredAt ?? order.dueUntil;
      const { late, text: how } = spare(at, order.dueUntil);
      if (late) tone = 'late';
      text = (
        <>
          <b>Delivered at {clockOn(at, now)}</b>, {how}.
        </>
      );
      break;
    }
    case 'CANCELLED':
      text = (
        <>
          <b>Cancelled at {clockOn(order.cancelledAt ?? now, now)}.</b> Nobody brings it any more.
        </>
      );
      break;
  }
  return (
    <div role="status" className={`order-status ${tone}`}>
      {text}
      {lost && (order.state === 'ASSIGNED' || order.state === 'PICKED_UP') && (
        <> The signal of {who} is lost, so the arrival is unknown.</>
      )}
    </div>
  );
}

const Reason = ({ children }: { children: string }) => (
  <span className="order-reason muted">Reason: {children}</span>
);
