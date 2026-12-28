import { Link } from 'react-router';
import type { Courier, Stop } from '../api/client';
import { Pin, useArrows } from '../map/CityMap';
import { clock } from '../ui/time';

const told = ({ kind, orderId, name, beginsAt }: Stop) =>
  `${kind === 'PICKUP' ? 'pick up' : 'drop'} #${orderId} at ${name}, ${beginsAt ? clock(beginsAt) : 'time unknown'}`;

/** What a courier does next, as numbers on the map. Each of them leads to its order. */
export function StopPins({ courier, small }: { courier: Courier; small: boolean }) {
  const { id, stops } = courier;
  const arrows = useArrows(stops);
  if (stops.length === 0) return null;
  return (
    <div {...arrows} role="group" aria-label={`Stops of ${id} on the map, move with the arrow keys`}>
      {stops.map((stop, i) => (
        <Pin
          key={`${stop.kind} ${stop.orderId}`}
          id={`chosen ${stop.kind} ${stop.orderId}`}
          at={stop}
          radius={small ? 9 : 13}
          className="stop-pin"
        >
          <Link
            to={`/orders/${stop.orderId}`}
            className={`stop-number on-map ${stop.kind === 'PICKUP' ? 'pickup' : 'dropoff'}`}
            aria-label={`Stop ${i + 1}, ${told(stop)}`}
            tabIndex={i === 0 ? 0 : -1}
            draggable={false}
            data-step=""
          >
            {i + 1}
          </Link>
        </Pin>
      ))}
    </div>
  );
}
