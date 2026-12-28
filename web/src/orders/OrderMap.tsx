import { useMemo } from 'react';
import type { Candidate, Courier, Order, Path } from '../api/client';
import { CourierMark } from '../board/CourierMark';
import { isOver } from '../live/board';
import { doing, isLost } from '../live/derive';
import { CityMap, Pin, Tag, useEngine, Ways } from '../map/CityMap';
import type { Way } from '../map/engine';
import type { Place } from '../map/projection';
import { clock } from '../ui/time';
import { onMap } from './candidates';

interface Props {
  order: Order;
  courier: Courier | undefined;
  path: Path | undefined;
  candidates: Candidate[];
  couriers: ReadonlyMap<string, Courier> | undefined;
  /** The one that the comparison is about at the moment. */
  chosen: string | null;
  now: number;
  small: boolean;
  onPick: (courierId: string) => void;
}

const PADDING = { top: 72, right: 88, bottom: 56, left: 88 };
const SMALL_PADDING = { top: 40, right: 30, bottom: 34, left: 30 };

/** The order, everybody who was compared, and the way of the one who has it. */
export function OrderMap(props: Props) {
  const { order, courier, candidates, couriers, small } = props;
  const near = candidates
    .map(({ courierId }) => couriers?.get(courierId)?.position)
    .filter((position) => position !== null && position !== undefined);
  const places: Place[] = [order.pickup, order.dropoff, ...(courier?.stops ?? []), ...near];
  if (courier?.position) places.push(courier.position);
  return (
    <CityMap
      className="order-map in-page"
      label={`Map of #${order.id}${candidates.length > 0 ? ` and the ${candidates.length} couriers that were compared` : ''}`}
      show={places}
      showKey={`${order.id} ${order.courierId ?? ''} ${near.length > 0 ? 'compared' : ''}`}
      padding={small ? SMALL_PADDING : PADDING}
    >
      <OnTheMap {...props} />
    </CityMap>
  );
}

function OnTheMap({ order, courier, path, candidates, couriers, chosen, now, small, onPick }: Props) {
  const { city } = useEngine();
  const lost = courier !== undefined && isLost(courier, now);
  const ways = useMemo<Way[]>(
    () =>
      path && courier && !isOver(order)
        ? [
            {
              id: courier.id,
              rider: courier.id,
              look: lost ? 'chosen-lost' : 'chosen',
              legs: path.legs.map(({ line }) =>
                line.map(([latitude = 0, longitude = 0]) => city.project({ latitude, longitude })),
              ),
            },
          ]
        : [],
    // Only the ID and the way matter, not every new position.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [path, courier?.id, lost, city, order.state],
  );
  const stops = isOver(order) ? [] : (courier?.stops ?? []);
  const isOwn = (kind: 'PICKUP' | 'DROPOFF') =>
    stops.findIndex((stop) => stop.orderId === order.id && stop.kind === kind);
  const present = new Map<string, Courier>();
  if (courier && !isOver(order)) present.set(courier.id, courier);
  for (const { courierId } of candidates) {
    const one = couriers?.get(courierId);
    if (one && !isOver(order)) present.set(courierId, one);
  }

  return (
    <>
      <Ways ways={ways} />
      {stops.map((stop, i) => (
        <Pin
          key={`${stop.kind} ${stop.orderId}`}
          id={`${stop.kind} ${stop.orderId}`}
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
      {isOwn('PICKUP') < 0 && (
        <Pin id="pickup" at={order.pickup} radius={6} solid={false} className="under">
          <span className={order.state === 'PLACED' ? 'sign-foot' : 'sign-foot plain'} aria-hidden="true" />
        </Pin>
      )}
      {isOwn('DROPOFF') < 0 && (
        <Pin id="dropoff" at={order.dropoff} radius={8} className="under">
          <span className="drop-mark" aria-hidden="true" />
        </Pin>
      )}
      <Tag at={order.pickup} rank={0} kind="post" gap={isOwn('PICKUP') < 0 ? 0 : small ? 9 : 13}>
        <span className={order.state === 'PLACED' ? 'map-sign yellow' : 'map-sign'}>
          <b>#{order.id}</b>
          {!small && <span>{order.pickup.name}</span>}
        </span>
      </Tag>
      {!small && (
        <Tag at={order.dropoff} rank={1} gap={18}>
          <span className="map-tag">
            {isOver(order) ? order.dropoff.name : `due ${clock(order.dueUntil)}`}
          </span>
        </Tag>
      )}
      {[...present.values()].map(
        (one) =>
          one.position && (
            <Pin
              key={one.id}
              id={one.id}
              at={one.position}
              radius={small ? 13 : 19}
              className={one.id === chosen ? 'courier on-top' : 'courier'}
            >
              <CourierMark
                courier={one}
                state={doing(one, now)}
                chosen={one.id === chosen}
                now={now}
                reachable
                onChoose={() => {
                  onPick(one.id);
                }}
              />
            </Pin>
          ),
      )}
      {!small &&
        candidates.map(
          (candidate, i) =>
            present.has(candidate.courierId) && (
              <Tag
                key={candidate.courierId}
                at={candidate.courierId}
                rank={candidate.courierId === chosen ? 2 : 10 + i}
                gap={26}
              >
                <span className="map-tag">{onMap(candidate, order)}</span>
              </Tag>
            ),
        )}
    </>
  );
}
