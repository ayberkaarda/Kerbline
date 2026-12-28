import { type ReactNode, useEffect, useRef, useState } from 'react';
import { Link, useSearchParams } from 'react-router';
import type { Courier } from '../api/client';
import { useLive, useMoment, useTitle } from '../app/console';
import { Footer } from '../app/Layout';
import type { Board } from '../live/board';
import { atRisk, byId, isLost, mostInteresting, type Risk, waiting } from '../live/derive';
import { districtOf } from '../map/city';
import { useCity } from '../map/CityMap';
import { Stops } from '../ui/Stops';
import { clock, lasting, millis, spare } from '../ui/time';
import { useMedia } from '../ui/useMedia';
import { seen, units, VEHICLES, whyWaiting } from '../ui/words';
import { whole } from '../ui/whole';
import { LiveMap } from './LiveMap';
import './LivePage.css';

const TABS = ['waiting', 'risk', 'couriers'] as const;

/** Everything that is going on in the city now. */
export function LivePage() {
  useTitle('Live');
  const { board, status } = useLive();
  const { known } = useMoment();
  const [search, setSearch] = useSearchParams();
  const chosen = search.get('courier');
  const small = useMedia('(max-width: 45rem)');
  const [tab, setTab] = useState<(typeof TABS)[number]>('waiting');
  const suggested = useRef(false);

  const choose = (id: string | null) => {
    setSearch(id === null ? {} : { courier: id }, { replace: true, preventScrollReset: true });
  };
  // Somebody is chosen at the beginning, so that the page explains itself. After that only people choose.
  useEffect(() => {
    if (!board || suggested.current || board.couriers.size === 0) return;
    suggested.current = true;
    const first = chosen === null ? mostInteresting(board, known) : null;
    if (first !== null) setSearch({ courier: first }, { replace: true, preventScrollReset: true });
  }, [board, chosen, known, setSearch]);

  if (!board) {
    return (
      <main id="main" tabIndex={-1} className="live">
        <h1 className="visually-hidden">Live operations</h1>
        <LiveMap board={NOTHING} now={known} chosen={null} onChoose={choose} />
        <p className="live-loading muted" role="status">
          {status.name === 'starting' ? 'Loading the board' : 'The board could not be loaded yet.'}
        </p>
        {/* This can last, and somebody may want to go on with another key. */}
        {status.name !== 'starting' && <Footer />}
      </main>
    );
  }

  const open = waiting(board);
  const risks = atRisk(board, known);
  const courier = chosen === null ? undefined : board.couriers.get(chosen);
  const lists = {
    waiting: <WaitingList orders={open} board={board} />,
    risk: <RiskList risks={risks} now={known} chosen={chosen} onChoose={choose} />,
    couriers: <CourierList board={board} now={known} chosen={chosen} onChoose={choose} />,
  };

  return (
    <main id="main" tabIndex={-1} className="live">
      <h1 className="visually-hidden">Live operations</h1>
      <LiveMap board={board} now={known} chosen={chosen} onChoose={choose} />
      {small ? (
        <>
          <div role="group" aria-label="Show" className="segments live-tabs">
            {TABS.map((each) => (
              <button
                key={each}
                type="button"
                aria-pressed={tab === each}
                onClick={() => {
                  setTab(each);
                }}
              >
                {
                  {
                    waiting: `No courier ${open.length}`,
                    risk: `At risk ${risks.length}`,
                    couriers: `Couriers ${board.couriers.size}`,
                  }[each]
                }
              </button>
            ))}
          </div>
          <div className="live-scroll">
            {lists[tab]}
            <Footer />
          </div>
        </>
      ) : (
        <>
          <div className="live-lists">
            <section aria-labelledby="waiting">
              <Heading id="waiting" count={open.length}>
                Without a courier
              </Heading>
              {lists.waiting}
            </section>
            <section aria-labelledby="risk">
              <Heading id="risk" count={risks.length}>
                Promises at risk
              </Heading>
              {lists.risk}
            </section>
            {courier ? (
              <section aria-labelledby="chosen">
                <Chosen
                  courier={courier}
                  now={known}
                  onLeave={() => {
                    choose(null);
                  }}
                />
              </section>
            ) : (
              <section aria-labelledby="couriers">
                <Heading id="couriers" count={board.couriers.size}>
                  Couriers
                </Heading>
                {lists.couriers}
              </section>
            )}
          </div>
          <Footer />
        </>
      )}
    </main>
  );
}

const NOTHING: Board = { orders: new Map(), couriers: new Map(), over: new Map() };

function Heading({ id, count, children }: { id: string; count: number; children: ReactNode }) {
  return (
    <h2 id={id}>
      {children} <span className="count">{count}</span>
    </h2>
  );
}

function Empty({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="empty">
      <svg aria-hidden="true" width="84" height="72" viewBox="0 0 84 72">
        <path d="M12 36V70" stroke="var(--way)" strokeWidth="4" />
        <rect
          x="3"
          y="3"
          width="78"
          height="34"
          rx="6"
          fill="var(--panel)"
          stroke="var(--way)"
          strokeWidth="3"
        />
      </svg>
      <p className="empty-title">{title}</p>
      <p className="muted">{children}</p>
    </div>
  );
}

function WaitingList({ orders, board }: { orders: ReturnType<typeof waiting>; board: Board }) {
  const { known } = useMoment();
  if (orders.length === 0) {
    return (
      <Empty title="Every order has a courier">
        New and rejected orders appear here and as yellow signs on the map.
      </Empty>
    );
  }
  return (
    <ul className="rows">
      {orders.map((order) => {
        const over = millis(order.dueUntil) < known;
        return (
          <li key={order.id}>
            <Link to={`/orders/${order.id}`} className="row">
              <b className="row-name">
                <span aria-hidden="true" className="sign-mark" />#{order.id}
              </b>
              <span className="row-what">
                {order.pickup.name} to {order.dropoff.name}
                <span className="row-more">{whyWaiting(order, board.couriers.values())}</span>
              </span>
              <span className={over ? 'row-end late' : 'row-end'}>
                {over ? spare(known, order.dueUntil).text : `by ${clock(order.dueUntil)}`}
              </span>
            </Link>
          </li>
        );
      })}
    </ul>
  );
}

interface RiskProps {
  risks: Risk[];
  now: number;
  chosen: string | null;
  onChoose: (id: string) => void;
}

function RiskList({ risks, now, chosen, onChoose }: RiskProps) {
  if (risks.length === 0) {
    return (
      <p className="quiet muted">
        No promise is at risk. An order appears here when it has less than 5 min to spare.
      </p>
    );
  }
  return (
    <ul className="rows">
      {risks.map(({ kind, order, courier, stop }) => (
        <li key={order.id} className={courier.id === chosen ? 'row chosen' : 'row'}>
          <Link to={`/orders/${order.id}`} className="row-name">
            <span aria-hidden="true" className={`risk-mark in-list ${kind}`} />#{order.id}
          </Link>
          <button
            type="button"
            className="row-what"
            aria-pressed={courier.id === chosen}
            onClick={() => {
              onChoose(courier.id);
            }}
          >
            {courier.id} to {order.dropoff.name}
            <span className="row-more">
              {kind === 'lost' || stop.beginsAt === null
                ? `Due ${clock(order.dueUntil)}, ${courier.position ? 'last ' : ''}${seen(courier, now)}`
                : `Arrives ${clock(stop.beginsAt)}, due ${clock(order.dueUntil)}`}
            </span>
          </button>
          <span className={kind === 'lost' ? 'row-end' : 'row-end late'}>
            {kind === 'lost' || stop.beginsAt === null
              ? 'Signal lost'
              : spare(stop.beginsAt, order.dueUntil).text}
          </span>
        </li>
      ))}
    </ul>
  );
}

/** Scooter near Bežigrad, seen 7 s ago. */
function useWhereabouts(): (courier: Courier, now: number) => string {
  const city = useCity();
  return (courier, now) => {
    const district = city && courier.position ? districtOf(city, courier.position) : null;
    return `${VEHICLES[courier.vehicle]}${district === null ? '' : ` near ${district}`}, ${seen(courier, now)}`;
  };
}

interface ListProps {
  board: Board;
  now: number;
  chosen: string | null;
  onChoose: (id: string | null) => void;
}

function CourierList({ board, now, chosen, onChoose }: ListProps) {
  const whereabouts = useWhereabouts();
  if (board.couriers.size === 0) {
    return <Empty title="Nobody is on duty">Couriers appear here when their shift begins.</Empty>;
  }
  return (
    <ul className="rows couriers">
      {[...board.couriers.values()].sort(byId).map((courier) => {
        const on = courier.id === chosen;
        const lost = isLost(courier, now);
        const next = courier.stops[0];
        return (
          <li key={courier.id} className={on ? 'chosen' : ''}>
            <button
              type="button"
              className="row"
              aria-expanded={on}
              onClick={() => {
                onChoose(on ? null : courier.id);
              }}
            >
              <b className="row-name">{courier.id}</b>
              <span className="row-what">
                {courier.offer
                  ? `Offered #${courier.offer.orderIds.join(', #')}`
                  : next
                    ? `${next.kind === 'PICKUP' ? 'Picks up' : 'Drops'} #${next.orderId}${next.beginsAt ? ` at ${clock(next.beginsAt)}` : ''}`
                    : 'Free'}
                <span className="row-more">{whereabouts(courier, now)}</span>
              </span>
              <span className="row-end">
                {lost
                  ? 'Signal lost'
                  : courier.offer
                    ? `${lasting(millis(courier.offer.expiresAt) - now)} to accept`
                    : `${courier.onBoard} of ${courier.capacity}`}
              </span>
            </button>
            {on && (
              <div className="row-open">
                <CourierBody courier={courier} now={now} />
              </div>
            )}
          </li>
        );
      })}
    </ul>
  );
}

/** One courier: what they do next, and what is still a question. */
function Chosen({ courier, now, onLeave }: { courier: Courier; now: number; onLeave: () => void }) {
  const whereabouts = useWhereabouts();
  const asked = courier.offer?.orderIds.map((id) => `#${id}`).join(' and ');
  return (
    <>
      <div className="chosen-head">
        <h2 id="chosen">{asked ? `${courier.id}, if it accepts ${asked}` : courier.id}</h2>
        <button type="button" className="text-button" onClick={onLeave}>
          All couriers
        </button>
      </div>
      <p className="chosen-where muted">
        {whereabouts(courier, now)}. Carries {courier.onBoard} of {units(courier.capacity)}.
      </p>
      <CourierBody courier={courier} now={now} />
    </>
  );
}

function CourierBody({ courier, now }: { courier: Courier; now: number }) {
  const lost = isLost(courier, now);
  const board = useLive().board;
  const onBoard = courier.stops
    .filter(({ orderId }) => board?.orders.get(orderId)?.state === 'PICKED_UP')
    .map(({ orderId }) => `#${orderId}`);
  const why = courier.offer?.orderIds[0] ?? courier.stops[0]?.orderId;
  return (
    <>
      {lost && (
        <p className="chosen-lost">
          <b>Signal lost.</b> The last position is older than the 60 s limit, so {whole(courier.id)} gets no
          new orders.
          {onBoard.length > 0 &&
            ` It has ${onBoard.join(', ')} on board, so nobody else can take ${onBoard.length === 1 ? 'that order' : 'those orders'}.`}
        </p>
      )}
      {courier.stops.length > 0 ? (
        <Stops courier={courier} lost={lost} />
      ) : (
        <p>{lost ? 'It has no orders.' : 'Free. The next round can give it an order.'}</p>
      )}
      {why !== undefined && (
        <Link to={`/orders/${why}`} className="strong-link chosen-why">
          See why {courier.id} was chosen{courier.offer ? '' : ` for #${why}`}
        </Link>
      )}
    </>
  );
}
