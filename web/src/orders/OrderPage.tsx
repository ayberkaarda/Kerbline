import { useMemo, useRef, useState } from 'react';
import { Link, useParams } from 'react-router';
import { type Assignment, type Candidate, type Courier, type Order, reason, Refused } from '../api/client';
import { useCandidates, useHistory, useOrder, usePath } from '../api/queries';
import { useConsole, useLive, useMoment, useTitle } from '../app/console';
import { Footer } from '../app/Layout';
import { isOver } from '../live/board';
import { isLost, routeKey } from '../live/derive';
import { Message } from '../ui/Message';
import { Stops } from '../ui/Stops';
import { clock, clockOn } from '../ui/time';
import { useMedia } from '../ui/useMedia';
import { units } from '../ui/words';
import { whole } from '../ui/whole';
import { CancelDialog } from './CancelDialog';
import { CostList, CostTable } from './Costs';
import { OrderMap } from './OrderMap';
import './OrderPage.css';
import { OverrideDialog } from './OverrideDialog';
import { RouteTable } from './RouteTable';
import { headline, Status } from './Status';
import { story } from './story';

/** As many as the server keeps with a decision. */
const SHOWN = 8;

/** One order: who has it, why, and what a dispatcher can do about it. */
export function OrderPage() {
  const id = Number(useParams().id);
  if (!Number.isSafeInteger(id) || id < 1) return <NoSuchOrder />;
  // Everything on the page is about this one order, so nothing of it may stay for the next one.
  return <OrderLoader key={id} id={id} />;
}

function NoSuchOrder() {
  useTitle('No such order');
  return (
    <main id="main" tabIndex={-1}>
      <Message title="There is no such order">
        <p>The number in the address is wrong, or the order belongs to another server.</p>
        <Link to="/" className="button">
          Back to live
        </Link>
      </Message>
    </main>
  );
}

function OrderLoader({ id }: { id: number }) {
  useTitle(`Assignment #${id}`);
  const { board, loads } = useLive();
  const onBoard = board?.orders.get(id);
  const courier = board?.couriers.get(onBoard?.courierId ?? '');
  // An order never comes back once it is over, so nothing can be newer than that.
  const known = board?.over.get(id) ?? onBoard;
  const asked = useOrder(id, known === undefined);
  const order = known ?? asked.data;

  if (!order) {
    if (asked.error instanceof Refused && asked.error.status === 404) return <NoSuchOrder />;
    return (
      <main id="main" tabIndex={-1}>
        {asked.isError ? (
          <Message title={`#${id} could not be read`}>
            <p>{reason(asked.error)}</p>
            <button type="button" className="button" onClick={() => void asked.refetch()}>
              Try again
            </button>
          </Message>
        ) : (
          <p className="order-loading muted" role="status">
            Loading #{id}
          </p>
        )}
      </main>
    );
  }
  // Whenever this is different, the history and the couriers are asked for again.
  const news = [
    order.state,
    order.courierId,
    order.pinned,
    order.previous?.endedAt,
    courier?.offer?.id,
    courier && routeKey(courier),
    loads,
  ].join(' ');
  return <OrderView order={order} courier={courier} news={news} />;
}

interface ViewProps {
  order: Order;
  courier: Courier | undefined;
  news: string;
}

/** The comparison that explains the page: the one behind the decision, or how it would be now. */
function comparison(order: Order, current: Assignment | undefined, now: Candidate[]) {
  if (current && current.candidates.length > 0)
    return { candidates: current.candidates, since: current.madeAt };
  return { candidates: isOver(order) || order.state === 'PICKED_UP' ? [] : now, since: null };
}

function OrderView({ order, courier, news }: ViewProps) {
  const { mayDispatch } = useConsole();
  const { board } = useLive();
  const { now, known } = useMoment();
  const small = useMedia('(max-width: 45rem)');
  const history = useHistory(order.id, news);
  const open = !isOver(order) && order.state !== 'PICKED_UP';
  const candidates = useCandidates(order.id, news, open);
  const path = usePath(courier);
  const [picked, setPicked] = useState<string | null>(null);
  const [all, setAll] = useState(false);
  const [dialog, setDialog] = useState<'override' | 'cancel' | null>(null);
  const title = useRef<HTMLHeadingElement>(null);

  // The assignments of an order come with the newest first. One that has ended explains nothing any more.
  const latest = history.data?.assignments[0];
  const current =
    latest && latest.courierId === order.courierId && (latest.endedAt === null || order.state === 'DELIVERED')
      ? latest
      : undefined;
  const { candidates: compared, since } = comparison(order, current, candidates.data?.items ?? []);
  const holder = order.courierId;
  const chosen = compared.find(({ courierId }) => courierId === (picked ?? holder)) ?? compared[0];

  const shown = all
    ? compared
    : compared.filter(
        ({ courierId }, i) => i < SHOWN || courierId === holder || courierId === chosen?.courierId,
      );
  const couriers = board?.couriers;
  const events = useMemo(() => story(order, history.data), [order, history.data]);

  const costs = {
    order,
    candidates: shown,
    more: compared.length - shown.length,
    onMore: () => {
      setAll(true);
    },
    holder,
    current,
    chosen,
    couriers,
    assignments: history.data?.assignments ?? [],
    onPick: setPicked,
  };
  const actions = mayDispatch && open && (
    <div className="order-actions">
      <button
        type="button"
        className="button"
        onClick={() => {
          setDialog('override');
        }}
      >
        {history.data && history.data.interventions.length > 0 ? 'Override again' : 'Override'}
      </button>
      <button
        type="button"
        className="text-button"
        onClick={() => {
          setDialog('cancel');
        }}
      >
        Cancel order
      </button>
    </div>
  );
  const map = (
    <OrderMap
      order={order}
      courier={courier}
      path={path.data}
      candidates={shown}
      couriers={couriers}
      chosen={chosen?.courierId ?? null}
      now={known}
      small={small}
      onPick={setPicked}
    />
  );
  const lost = courier !== undefined && isLost(courier, known);
  const route = courier && courier.stops.length > 0 && !isOver(order) && (
    <section aria-labelledby="route" className="order-route">
      <h2 id="route">
        {courier.id}’s route with #{order.id}
      </h2>
      {small ? (
        <Stops courier={courier} lost={lost} />
      ) : (
        <RouteTable courier={courier} path={path.data} lost={lost} orders={board?.orders} />
      )}
    </section>
  );
  const happened = (
    <section aria-labelledby="history" className="order-history">
      <h2 id="history">What happened</h2>
      <ol>
        {events.map(({ at, what, reason: why, by }) => (
          <li key={`${at} ${what}`} className={by}>
            <time dateTime={at}>{clockOn(at, now)}</time>
            <span>
              {whole(what)}
              {why !== null && (
                <span className="muted"> {by === 'person' ? `Reason: ${why}` : `“${why}”`}</span>
              )}
            </span>
          </li>
        ))}
      </ol>
      {history.isError && <p className="muted">The history could not be read. {reason(history.error)}</p>}
    </section>
  );

  return (
    <main id="main" tabIndex={-1} className="order">
      <div className="order-why">
        <div className="order-head">
          <h1 ref={title} tabIndex={-1}>
            {whole(headline(order, current))}
          </h1>
          <p className="order-facts muted">
            {order.pickup.name} to {order.dropoff.name}, {units(order.size)}, due {clock(order.dueFrom)} to{' '}
            {clockOn(order.dueUntil, now)}.
          </p>
          <Status
            order={order}
            courier={courier}
            current={current}
            intervention={history.data?.interventions[0]}
            now={known}
          />
          {!small && actions}
        </div>
        {small && map}
        {compared.length > 0 && (
          <section aria-labelledby="costs" className="order-costs">
            <h2 id="costs">Cost of each courier</h2>
            {small ? <CostList {...costs} /> : <CostTable {...costs} />}
            <p className="order-weights muted">
              {since === null ? 'As it would be now.' : `As the plan saw it at ${clockOn(since, now)}.`} Cost
              per minute: riding 1.0, waiting 0.5, delay to other orders 0.5, each minute under 5 spare 2.0,
              late 10.0.
            </p>
          </section>
        )}
        {open && compared.length === 0 && (
          <section className="order-costs">
            <h2>Cost of each courier</h2>
            <p className="muted order-nobody">
              {candidates.isError
                ? `The couriers could not be compared. ${reason(candidates.error)}`
                : candidates.data
                  ? 'Nobody is on duty, so there is nobody to compare.'
                  : 'Comparing the couriers.'}
            </p>
          </section>
        )}
        {small && route}
        {small && happened}
      </div>
      {!small && (
        <div className="order-where">
          {map}
          {route}
          {happened}
        </div>
      )}
      {small && actions && <div className="order-bar">{actions}</div>}
      <Footer />
      {dialog === 'override' && (
        <OverrideDialog
          order={order}
          courier={courier}
          news={news}
          couriers={couriers}
          onClose={(done) => {
            setDialog(null);
            if (done) {
              setPicked(null);
              title.current?.focus({ preventScroll: true });
              window.scrollTo({ top: 0 });
            }
          }}
        />
      )}
      {dialog === 'cancel' && (
        <CancelDialog
          order={order}
          onClose={(done) => {
            setDialog(null);
            if (done) title.current?.focus({ preventScroll: true });
          }}
        />
      )}
    </main>
  );
}
