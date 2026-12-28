import { type KeyboardEvent, useMemo, useRef } from 'react';
import type { Courier, Path } from '../api/client';
import { usePaths } from '../api/queries';
import type { Look, Way } from '../map/engine';
import { CityMap, Pin, Tag, useCloser, useEngine, Ways } from '../map/CityMap';
import type { Place } from '../map/projection';
import { type Board } from '../live/board';
import { atRisk, byId, type Doing, doing, isOnlyAsked, waiting } from '../live/derive';
import { useMedia } from '../ui/useMedia';
import { lasting, millis, spare } from '../ui/time';
import { onSign } from '../ui/words';
import { CourierMark, Legend } from './CourierMark';
import './LiveMap.css';

/** Each way is a request, so a big city gets only the one of the chosen courier. The stops are always there. */
const MOST_WAYS = 40;
/** With more couriers than that, they are dots until the map is closer. */
const MANY = 60;

interface Props {
  board: Board;
  now: number;
  chosen: string | null;
  onChoose: (id: string | null) => void;
}

const PADDING = { top: 64, right: 72, bottom: 64, left: 72 };
const SMALL_PADDING = { top: 40, right: 24, bottom: 26, left: 24 };

export function LiveMap({ board, now, chosen, onChoose }: Props) {
  const small = useMedia('(max-width: 45rem)');
  const places = [...board.couriers.values()].flatMap(({ position, stops }) => [
    ...(position ? [position] : []),
    ...stops,
  ]);
  const orders = waiting(board);
  const all = [...places, ...orders.map(({ pickup }) => pickup)];
  return (
    <CityMap
      className="live-map"
      label="Map of the city with couriers, their ways and orders without a courier"
      show={all.length > 0 ? all : [CENTER]}
      showKey={all.length > 0 ? 'city' : 'empty'}
      padding={small ? SMALL_PADDING : PADDING}
      corner={<Legend />}
    >
      <OnTheMap board={board} now={now} chosen={chosen} onChoose={onChoose} small={small} />
    </CityMap>
  );
}

/** Where a new city without couriers begins: the middle of what the server knows. */
const CENTER = { latitude: 46.052, longitude: 14.506 };

function OnTheMap({ board, now, chosen, onChoose, small }: Props & { small: boolean }) {
  const engine = useEngine();
  const group = useRef<HTMLDivElement>(null);
  const couriers = [...board.couriers.values()].filter(({ position }) => position !== null).sort(byId);
  const riding = couriers.filter(({ stops }) => stops.length > 0);
  const close = useCloser(0.3);
  const dots = couriers.length > MANY && !close;
  const states = new Map(couriers.map((courier) => [courier.id, doing(courier, now)]));

  const paths = usePaths(riding.length <= MOST_WAYS ? riding : riding.filter(({ id }) => id === chosen));
  const looks = riding.map((courier) => `${courier.id}:${look(courier, states, chosen)}`).join(' ');

  const choose = (courier: Courier) => {
    onChoose(courier.id === chosen ? null : courier.id);
  };
  /** The arrow keys go from courier to courier, in the order of their IDs. */
  const onKeyDown = (event: KeyboardEvent) => {
    const step = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[event.key];
    const from = event.target instanceof HTMLElement ? event.target.dataset['courier'] : undefined;
    if (step === undefined || from === undefined) return;
    event.preventDefault();
    const index = couriers.findIndex(({ id }) => id === from);
    const next = couriers[(index + step + couriers.length) % couriers.length];
    if (!next?.position) return;
    engine.reveal(engine.city.project(next.position));
    group.current?.querySelector<HTMLElement>(`[data-courier="${CSS.escape(next.id)}"]`)?.focus({
      preventScroll: true,
    });
  };
  const reachable = couriers.some(({ id }) => id === chosen) ? chosen : couriers[0]?.id;

  const risks = atRisk(board, now);
  const chosenCourier = chosen === null ? undefined : board.couriers.get(chosen);
  const chosenOrders = new Set(chosenCourier?.stops.map(({ orderId }) => orderId));
  // More signs than that would only cover each other.
  const signs = waiting(board).slice(0, 60);
  const asked = couriers.filter(({ offer }) => offer !== null);

  return (
    <>
      <CityWays looks={looks} paths={paths} />

      {riding.flatMap((courier) =>
        courier.id === chosen
          ? []
          : courier.stops.map((stop) => (
              <Pin
                key={`${stop.kind} ${stop.orderId}`}
                id={`${stop.kind} ${stop.orderId}`}
                at={stop}
                radius={5}
                solid={false}
                className="under"
              >
                <span className="stop-dot" aria-hidden="true" />
              </Pin>
            )),
      )}

      {risks.map(({ kind, order }) =>
        chosenOrders.has(order.id) ? null : (
          <Pin key={order.id} id={`risk ${order.id}`} at={order.dropoff} radius={8} className="under">
            <span className={`risk-mark ${kind}`} aria-hidden="true" />
          </Pin>
        ),
      )}
      {!small &&
        risks.map(({ kind, order, stop }) => (
          <Tag
            key={order.id}
            at={order.dropoff}
            rank={kind === 'late' ? 90 : 91}
            gap={chosenOrders.has(order.id) ? 17 : 13}
          >
            <span className={`map-tag ${kind === 'lost' ? '' : 'late'}`}>
              #{order.id}{' '}
              {kind === 'lost' || stop.beginsAt === null
                ? 'signal lost'
                : spare(stop.beginsAt, order.dueUntil).text}
            </span>
          </Tag>
        ))}

      {chosenCourier?.stops.map((stop, i) => (
        <Pin
          key={`${stop.kind} ${stop.orderId}`}
          id={`chosen ${stop.kind} ${stop.orderId}`}
          at={stop}
          radius={small ? 9 : 13}
          className="stop-pin"
        >
          <span
            aria-hidden="true"
            className={`stop-number on-map ${stop.kind === 'PICKUP' ? 'pickup' : 'dropoff'}`}
          >
            {i + 1}
          </span>
        </Pin>
      ))}

      <div
        ref={group}
        role="group"
        aria-label="Couriers on the map, move with the arrow keys"
        onKeyDown={onKeyDown}
      >
        {couriers.map((courier) => (
          <Pin
            key={courier.id}
            id={courier.id}
            at={courier.position as NonNullable<Courier['position']>}
            radius={dots ? 8 : small ? 11 : 18}
            className={courier.id === chosen ? 'courier on-top' : 'courier'}
          >
            <CourierMark
              courier={courier}
              state={states.get(courier.id) ?? 'free'}
              chosen={courier.id === chosen}
              now={now}
              dot={dots && courier.id !== chosen}
              reachable={courier.id === reachable}
              onChoose={() => {
                choose(courier);
              }}
            />
          </Pin>
        ))}
      </div>

      {!small &&
        asked.map(({ id, offer }) => (
          <Tag key={id} at={id} rank={id === chosen ? 80 : 92} gap={24}>
            <span className="map-tag">
              #{offer?.orderIds.join(', #')} offered to {id}, {lasting(millis(offer?.expiresAt ?? now) - now)}{' '}
              left
            </span>
          </Tag>
        ))}

      {signs.map((order) => (
        <Pin
          key={order.id}
          id={`waiting ${order.id}`}
          at={order.pickup}
          radius={6}
          solid={false}
          className="under"
        >
          <span className="sign-foot" aria-hidden="true" />
        </Pin>
      ))}
      {signs.map((order, i) => (
        <Tag
          key={order.id}
          at={order.pickup}
          rank={i}
          kind="post"
          gap={chosenCourier?.stops.some((stop) => isSame(stop, order.pickup)) ? (small ? 9 : 13) : 0}
        >
          <span className="map-sign yellow">
            <b>#{order.id}</b>
            {!small && <span>{onSign(order, now)}</span>}
          </span>
        </Tag>
      ))}
    </>
  );
}

/** The looks come as one text, so that the ways are only made again when one of them has changed. */
function CityWays({ looks, paths }: { looks: string; paths: Map<string, Path> }) {
  const { city } = useEngine();
  const ways = useMemo(
    () =>
      looks.split(' ').flatMap<Way>((each) => {
        const end = each.lastIndexOf(':');
        const id = each.slice(0, end);
        const path = paths.get(id);
        if (!path) return [];
        const legs = path.legs.map(({ line }) =>
          line.map(([latitude = 0, longitude = 0]) => city.project({ latitude, longitude })),
        );
        return [{ id, legs, look: each.slice(end + 1) as Look, rider: id }];
      }),
    [city, looks, paths],
  );
  return <Ways ways={ways} />;
}

/** A shop often has several orders, and then a sign stands on a stop. */
const isSame = (one: Place, other: Place) =>
  one.latitude === other.latitude && one.longitude === other.longitude;

function look(courier: Courier, states: Map<string, Doing>, chosen: string | null): Look {
  const lost = states.get(courier.id) === 'lost';
  if (courier.id === chosen) return lost ? 'chosen-lost' : 'chosen';
  return lost ? 'lost' : isOnlyAsked(courier) ? 'offered' : 'other';
}
