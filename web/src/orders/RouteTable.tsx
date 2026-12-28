import { Link } from 'react-router';
import type { Courier, Order, Path } from '../api/client';
import { StopNumber } from '../ui/Stops';
import { clock, minutesBetween, spare } from '../ui/time';

interface Props {
  courier: Courier;
  path: Path | undefined;
  lost: boolean;
  orders: ReadonlyMap<number, Order> | undefined;
}

const kilometers = (meters: number) => `${(meters / 1_000).toFixed(2)} km`;
const minutes = (seconds: number) => `${Math.max(Math.round(seconds / 60), 1)} min`;

/** Each stop of a courier: the ride there, the arrival, and what was promised. */
export function RouteTable({ courier, path, lost, orders }: Props) {
  // The way is asked for again when the stops change, and until then it does not belong to them.
  const legs =
    path?.legs.length === courier.stops.length &&
    path.legs.every(({ kind, orderId }, i) => {
      const stop = courier.stops[i];
      return stop?.kind === kind && stop.orderId === orderId;
    })
      ? path.legs
      : null;
  const all = legs?.reduce(
    (sum, { meters, seconds }) => ({ meters: sum.meters + meters, seconds: sum.seconds + seconds }),
    {
      meters: 0,
      seconds: 0,
    },
  );
  return (
    <>
      <div className="wide">
        <table className="route-table">
          <thead>
            <tr>
              <th scope="col">Stop</th>
              <th scope="col">Ride</th>
              <th scope="col">Arrives</th>
              <th scope="col">Promised</th>
              <th scope="col">On board</th>
            </tr>
          </thead>
          <tbody>
            {courier.stops.map((stop, i) => {
              const pickup = stop.kind === 'PICKUP';
              const leg = legs?.[i];
              const waits =
                stop.arrivesAt && stop.beginsAt ? minutesBetween(stop.arrivesAt, stop.beginsAt) : 0;
              const kept =
                !lost && stop.beginsAt && stop.dueUntil ? spare(stop.beginsAt, stop.dueUntil) : null;
              const ready = orders?.get(stop.orderId)?.readyAt;
              return (
                <tr key={`${stop.kind} ${stop.orderId}`}>
                  <th scope="row">
                    <span className="route-stop">
                      <StopNumber stop={stop} index={i} />
                      <span>
                        {pickup ? 'Pick up ' : 'Drop '}
                        <Link to={`/orders/${stop.orderId}`}>#{stop.orderId}</Link>
                        <small>{stop.name}</small>
                      </span>
                    </span>
                  </th>
                  <td>
                    {leg && leg.meters < 10 && <small className="alone">already there</small>}
                    {leg && leg.meters >= 10 && (
                      <>
                        {minutes(leg.seconds)}
                        <small>{kilometers(leg.meters)}</small>
                      </>
                    )}
                  </td>
                  <td>
                    <b>{stop.arrivesAt ? clock(stop.arrivesAt) : 'unknown'}</b>
                    {lost ? <small>not confirmed</small> : waits > 0 && <small>waits {waits} min</small>}
                  </td>
                  <td>
                    {pickup
                      ? ready && <small className="alone">ready {clock(ready)}</small>
                      : stop.dueUntil && (
                          <>
                            by {clock(stop.dueUntil)}
                            {kept && <small className={kept.late ? 'late' : ''}>{kept.text}</small>}
                          </>
                        )}
                  </td>
                  <td>
                    {stop.loadAfter} of {courier.capacity}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {all && (
        <p className="route-sum muted">
          {kilometers(all.meters)} and {minutes(all.seconds)} of riding.
        </p>
      )}
    </>
  );
}
