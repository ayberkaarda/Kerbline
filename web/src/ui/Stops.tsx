import { Link } from 'react-router';
import type { Courier, Stop } from '../api/client';
import './Stops.css';
import { clock, minutesBetween, spare } from './time';

/** The number of a stop: square for a pickup, round for a drop. */
export function StopNumber({ stop, index }: { stop: Stop; index: number }) {
  return (
    <span aria-hidden="true" className={`stop-number ${stop.kind === 'PICKUP' ? 'pickup' : 'dropoff'}`}>
      {index + 1}
    </span>
  );
}

const waits = ({ arrivesAt, beginsAt }: Stop) =>
  arrivesAt && beginsAt ? minutesBetween(arrivesAt, beginsAt) : 0;

/** What a courier does next, in order. */
export function Stops({ courier, lost }: { courier: Courier; lost: boolean }) {
  return (
    <ol className="stops">
      {courier.stops.map((stop, i) => {
        const pickup = stop.kind === 'PICKUP';
        const kept = !lost && stop.beginsAt && stop.dueUntil ? spare(stop.beginsAt, stop.dueUntil) : null;
        return (
          <li key={`${stop.kind} ${stop.orderId}`}>
            <StopNumber stop={stop} index={i} />
            <span className="stop-time">{stop.beginsAt ? clock(stop.beginsAt) : 'unknown'}</span>
            <span className="stop-what">
              {pickup ? 'Pick up ' : 'Drop '}
              <Link to={`/orders/${stop.orderId}`}>#{stop.orderId}</Link>
              {pickup ? ' at ' : ', '}
              {stop.name}
              {pickup && !lost && waits(stop) > 0 && (
                <span className="muted">
                  , <span className="nowrap">waits {waits(stop)} min</span>
                </span>
              )}
              {kept && (
                <span className={kept.late ? 'late' : 'muted'}>
                  , <span className="nowrap">{kept.late ? <b>{kept.text}</b> : kept.text}</span>
                </span>
              )}
              {lost && <span className="muted">, not confirmed</span>}
            </span>
          </li>
        );
      })}
    </ol>
  );
}
