import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { answer, type Candidate, type Courier, type Order, reason as why, Refused } from '../api/client';
import { useCandidates } from '../api/queries';
import { useConsole } from '../app/console';
import { Dialog } from '../ui/Dialog';
import { clock } from '../ui/time';
import { whole } from '../ui/whole';
import { obstacle } from './candidates';
import {
  type Act,
  acts,
  arrival,
  consequence,
  costOf,
  type Decision,
  failure,
  options,
  question,
  warning,
  whereabouts,
} from './override';
import './OverrideDialog.css';

/** What somebody has read before they confirm it. It stays as it was, whatever the stream says meanwhile. */
interface Reviewed {
  decision: Decision;
  order: Order;
  holder: Candidate | undefined;
  arrivesNow: string | null;
}

interface Props {
  order: Order;
  courier: Courier | undefined;
  news: string;
  couriers: ReadonlyMap<string, Courier> | undefined;
  /** Whether something was changed. */
  onClose: (done: boolean) => void;
}

/** Changes who has an order. First what and why, then what it means, and only then it happens. */
export function OverrideDialog({ order, courier, news, couriers, onClose }: Props) {
  const { api, live } = useConsole();
  const queries = useQueryClient();
  const candidates = useCandidates(order.id, news, true);
  const all = candidates.data?.items ?? [];
  const { open, closed } = options(all, order, couriers);
  const possible = acts(order);

  const [act, setAct] = useState<Act>('move');
  const [wanted, setWanted] = useState<string | null>(null);
  const [text, setText] = useState('');
  const [reviewed, setReviewed] = useState<Reviewed | null>(null);
  const title = useRef<HTMLHeadingElement>(null);

  const doing = possible.includes(act) ? act : 'move';
  // Nobody is sent into the dark unless somebody says so.
  const best = open.find(({ obstacle }) => obstacle !== 'SIGNAL_LOST');
  const to = open.find(({ courierId }) => courierId === wanted) ?? best;
  const holder = all.find(({ courierId }) => courierId === order.courierId);
  const drop = courier?.stops.find(({ kind, orderId }) => kind === 'DROPOFF' && orderId === order.id);
  const arrivesNow = drop?.beginsAt ?? holder?.deliveryAt ?? null;
  const written = text.trim();

  // An offer cannot be pinned. The courier gets the order instead, and for that their version has to be known.
  const needed = doing === 'move' ? to : doing === 'pin' && order.state === 'OFFERED' ? holder : null;

  const send = ({ decision, order: seen, holder: had }: Reviewed): Promise<Order> => {
    const params = { path: { id: seen.id } };
    const body = { reason: written, ...(seen.courierId === null ? {} : { courierId: seen.courierId }) };
    const assign = ({ courierId, version }: Candidate, more: { pin?: true } = {}) =>
      answer(
        api.POST('/v1/orders/{id}/assign', {
          params,
          body: { reason: written, courierId, version, ...more },
        }),
      );
    switch (decision.act) {
      case 'move':
        return assign(decision.to);
      case 'pin':
        return seen.state === 'OFFERED' && had
          ? assign(had, { pin: true })
          : answer(api.POST('/v1/orders/{id}/pin', { params, body }));
      case 'unpin':
        return answer(api.POST('/v1/orders/{id}/unpin', { params, body }));
      case 'drop':
        return answer(api.POST('/v1/orders/{id}/unassign', { params, body }));
    }
  };
  const save = useMutation({
    mutationFn: async (what: Reviewed) => {
      // Somebody else has it by now, and nobody has read what this would mean for them.
      if (order.courierId !== what.order.courierId) throw new Refused(409, 'wrong_state', '');
      return live.ask(order.id, () => send(what));
    },
    onSuccess: () => {
      onClose(true);
    },
    onError: (error) => {
      if (!(error instanceof Refused)) look.mutate();
    },
  });
  /** Nobody should decide again before they have seen what became of the first time. */
  const look = useMutation({
    mutationFn: async () => {
      await live.ask(order.id, () =>
        answer(api.GET('/v1/orders/{id}', { params: { path: { id: order.id } } })),
      );
      await queries.invalidateQueries({ queryKey: ['order', order.id] });
    },
    retry: 2,
    retryDelay: 1_000,
  });
  const again = () => {
    void candidates.refetch();
    setReviewed(null);
    save.reset();
  };

  // Each step is something new to read, so it begins at its heading.
  const step = save.isError ? 'failed' : reviewed ? 'confirm' : 'choose';
  useEffect(() => {
    title.current?.focus({ preventScroll: true });
  }, [step]);

  const review = () => {
    if (written === '' || needed === undefined) return;
    const seen = { order, holder, arrivesNow };
    if (doing !== 'move') setReviewed({ ...seen, decision: { act: doing, to: null } });
    else if (to) setReviewed({ ...seen, decision: { act: 'move', to } });
  };
  const close = () => {
    onClose(false);
  };

  return (
    <Dialog titleId="override" locked={save.isPending} onDismiss={close}>
      {step === 'choose' && (
        <form
          onSubmit={(event) => {
            event.preventDefault();
            review();
          }}
        >
          <h2 id="override" ref={title} tabIndex={-1}>
            Override #{order.id}
          </h2>
          <p className="override-now muted">{situation(order, arrivesNow, holder)}</p>
          {possible.length > 1 && (
            <fieldset className="segments">
              <legend className="visually-hidden">What should happen</legend>
              {possible.map((each) => (
                <label key={each}>
                  <input
                    type="radio"
                    name="act"
                    className="visually-hidden"
                    checked={doing === each}
                    onChange={() => {
                      setAct(each);
                    }}
                  />
                  <span>
                    {
                      {
                        move: 'Reassign',
                        pin: `Pin to ${order.courierId ?? ''}`,
                        unpin: 'Unpin',
                        drop: 'Unassign',
                      }[each]
                    }
                  </span>
                </label>
              ))}
            </fieldset>
          )}
          <div className="override-what">
            <div hidden={doing !== 'move'}>
              <Couriers
                order={order}
                open={open}
                closed={closed}
                couriers={couriers}
                chosen={to?.courierId}
                onChoose={setWanted}
                state={
                  candidates.data
                    ? null
                    : candidates.isError
                      ? why(candidates.error)
                      : 'Comparing the couriers.'
                }
              />
            </div>
            {doing !== 'move' && (
              <p className="override-means">{whole(consequence({ act: doing, to: null }, order))}</p>
            )}
          </div>
          <label className="override-label" htmlFor="reason">
            Reason <span className="muted">(required, stays with the order)</span>
          </label>
          <textarea
            id="reason"
            rows={2}
            maxLength={500}
            required
            value={text}
            onChange={(event) => {
              setText(event.target.value);
            }}
          />
          <div className="dialog-buttons">
            <p className="override-hint muted" id="override-hint">
              {written === ''
                ? 'Write a reason first.'
                : needed === undefined
                  ? doing === 'move'
                    ? open.length > 0
                      ? 'Choose a courier first.'
                      : 'Nobody can be chosen.'
                    : 'The couriers are not compared yet.'
                  : ''}
            </p>
            <button type="button" className="button" onClick={close}>
              Cancel
            </button>
            <button
              type="submit"
              className="button dark"
              aria-describedby="override-hint"
              disabled={written === '' || needed === undefined}
            >
              Review
            </button>
          </div>
        </form>
      )}

      {step === 'confirm' && reviewed && (
        <Confirm
          {...reviewed}
          text={written}
          busy={save.isPending}
          title={title}
          onBack={() => {
            setReviewed(null);
          }}
          onSave={() => {
            save.mutate(reviewed);
          }}
        />
      )}

      {step === 'failed' && !(save.error instanceof Refused) && (
        <Unknown
          order={order}
          look={look.status}
          title={title}
          onClose={close}
          onLook={() => {
            look.mutate();
          }}
          onAgain={again}
        />
      )}
      {save.error instanceof Refused && reviewed && (
        <Failed
          refused={save.error}
          decision={reviewed.decision}
          order={reviewed.order}
          title={title}
          onClose={close}
          onAgain={again}
        />
      )}
    </Dialog>
  );
}

function situation(order: Order, arrives: string | null, holder: Candidate | undefined): string {
  if (order.state === 'PLACED' || order.courierId === null) return 'Now without a courier.';
  const how = order.pinned ? 'pinned to' : order.state === 'OFFERED' ? 'offered to' : 'with';
  const cost = holder?.cost && holder.obstacle === null ? `, cost ${costOf(holder)}` : '';
  return `Now ${how} ${order.courierId}${arrives ? `, arrives ${clock(arrives)}` : ''}${cost}.`;
}

interface CouriersProps {
  order: Order;
  open: Candidate[];
  closed: Candidate[];
  couriers: ReadonlyMap<string, Courier> | undefined;
  chosen: string | undefined;
  onChoose: (courierId: string) => void;
  /** Said instead of the list while there is none. */
  state: string | null;
}

function Couriers({ order, open, closed, couriers, chosen, onChoose, state }: CouriersProps) {
  if (state !== null) return <p className="override-means muted">{state}</p>;
  if (open.length + closed.length === 0) {
    return <p className="override-means">Nobody else is on duty.</p>;
  }
  return (
    <fieldset className="override-couriers">
      <legend className="visually-hidden">New courier</legend>
      {open.map((each) => {
        const { text, late } = arrival(each, order);
        return (
          <label key={each.courierId} className={each.courierId === chosen ? 'option chosen' : 'option'}>
            <input
              type="radio"
              name="to"
              checked={each.courierId === chosen}
              onChange={() => {
                onChoose(each.courierId);
              }}
            />
            <b>{each.courierId}</b>
            <span className={late ? 'late' : ''}>{text}</span>
            <span>{each.obstacle === null ? `Cost ${costOf(each)}` : ''}</span>
          </label>
        );
      })}
      {closed.map((each) => {
        const said = obstacle(each, order, couriers?.get(each.courierId)) ?? 'unknown';
        return (
          <p key={each.courierId} className="option closed">
            <span />
            <b>{each.courierId}</b>
            <span>Cannot be chosen, {said.charAt(0).toLowerCase() + said.slice(1)}</span>
          </p>
        );
      })}
    </fieldset>
  );
}

const DOUBLE_TAP = 600;

interface ConfirmProps extends Reviewed {
  text: string;
  busy: boolean;
  title: React.RefObject<HTMLHeadingElement | null>;
  onBack: () => void;
  onSave: () => void;
}

function Confirm({ decision, order, holder, arrivesNow, text, busy, title, onBack, onSave }: ConfirmProps) {
  // On a phone this button is where the one before was, so the second half of a double tap must not count.
  const since = useRef(Infinity);
  // A second click can come before the page shows that the first one has counted.
  const sent = useRef(false);
  useEffect(() => {
    since.current = performance.now();
  }, []);
  const asked = question(decision, order);
  const warned = decision.act === 'move' ? warning(decision.to, order) : null;
  const serious = decision.act === 'drop' || (warned !== null && !warned.calm);
  const from = order.courierId;
  return (
    <>
      <h2 id="override" ref={title} tabIndex={-1}>
        {whole(asked.title)}
      </h2>
      {warned && (
        <p className={serious ? 'dialog-warning' : 'dialog-warning calm'}>
          <b>{whole(warned.title)}</b> {whole(warned.text)}
        </p>
      )}
      <p className="dialog-text">{whole(consequence(decision, order))}</p>
      {decision.act === 'move' && (
        <table className="override-compare">
          <thead className="visually-hidden">
            <tr>
              <td />
              {from !== null && <th scope="col">Now</th>}
              <th scope="col">After the override</th>
            </tr>
          </thead>
          <tbody>
            {[
              ['Courier', from, decision.to.courierId],
              [
                'Arrives',
                arrivesNow ? clock(arrivesNow) : 'unknown',
                decision.to.deliveryAt ? clock(decision.to.deliveryAt) : 'unknown',
              ],
              ['Cost', costOf(holder), costOf(decision.to)],
            ].map(([name, before, after]) => (
              <tr key={name}>
                <th scope="row">{name}</th>
                {from !== null && <td>{before}</td>}
                <td>
                  <b>{after}</b>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <p className="override-reason">
        <span className="muted">Reason:</span> {text}
      </p>
      <div className="dialog-buttons">
        <button type="button" className="button" disabled={busy} onClick={onBack}>
          Back
        </button>
        <button
          type="button"
          className={`button ${serious ? 'danger' : 'primary'}`}
          disabled={busy}
          onClick={() => {
            if (sent.current || performance.now() - since.current < DOUBLE_TAP) return;
            sent.current = true;
            onSave();
          }}
        >
          {busy
            ? 'Saving'
            : warned && serious && decision.act === 'move'
              ? `Give to ${decision.to.courierId}, ${warned.short}`
              : asked.button}
        </button>
      </div>
    </>
  );
}

interface UnknownProps {
  /** As it is now, and not as it was. */
  order: Order;
  /** How far the question is that asks for it. */
  look: 'idle' | 'pending' | 'error' | 'success';
  title: React.RefObject<HTMLHeadingElement | null>;
  onClose: () => void;
  onLook: () => void;
  onAgain: () => void;
}

/** The server gave no answer, or failed on the way. It may have stored the override before that. */
function Unknown({ order, look, title, onClose, onLook, onAgain }: UnknownProps) {
  const seen = look === 'success';
  const over = seen && !['PLACED', 'OFFERED', 'ASSIGNED'].includes(order.state);
  return (
    <div role="alert">
      <h2 id="override" ref={title} tabIndex={-1}>
        No clear answer from the server
      </h2>
      <p className="dialog-warning">
        <b>Nobody knows whether the override was saved.</b>{' '}
        {whole(
          seen
            ? whereabouts(order)
            : look === 'error'
              ? `#${order.id} could not be loaded again either.`
              : `Loading #${order.id} again.`,
        )}
      </p>
      {seen && !over && (
        <p className="dialog-text">Your reason is kept. Decide again only if this is not what you wanted.</p>
      )}
      <div className="dialog-buttons">
        <button type="button" className="button" onClick={onClose}>
          Close
        </button>
        {!over && (
          <button
            type="button"
            className="button dark"
            disabled={look === 'pending'}
            onClick={seen ? onAgain : onLook}
          >
            {seen ? 'Decide again' : look === 'error' ? `Load #${order.id}` : 'Loading'}
          </button>
        )}
      </div>
    </div>
  );
}

interface FailedProps {
  refused: Refused;
  decision: Decision;
  order: Order;
  title: React.RefObject<HTMLHeadingElement | null>;
  onClose: () => void;
  onAgain: () => void;
}

function Failed({ refused, decision, order, title, onClose, onAgain }: FailedProps) {
  const failed = failure(refused.code, refused.message, decision, order);
  return (
    <div role="alert">
      <h2 id="override" ref={title} tabIndex={-1}>
        {failed.title}
      </h2>
      <p className="dialog-warning">
        <b>{whole(failed.what)}</b> {whole(failed.then)}
      </p>
      {failed.again && (
        <p className="dialog-text">Your reason is kept. Check the new costs before you choose again.</p>
      )}
      <div className="dialog-buttons">
        <button type="button" className="button" onClick={onClose}>
          Close
        </button>
        {failed.again && (
          <button type="button" className="button dark" onClick={onAgain}>
            See new costs
          </button>
        )}
      </div>
    </div>
  );
}
