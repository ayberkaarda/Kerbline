import type { Courier } from '../api/client';
import type { Doing } from '../live/derive';
import { seen, shortId, VEHICLES } from '../ui/words';
import './CourierMark.css';

const STATES: Record<Doing, string> = { riding: 'riding', free: 'free', lost: 'signal lost' };

interface Props {
  courier: Courier;
  state: Doing;
  chosen: boolean;
  now: number;
  /** Only a dot, where there is no room for numbers. */
  dot?: boolean;
  /** Only one of them can be reached with the Tab key. The arrow keys lead to the others. */
  reachable: boolean;
  onChoose: () => void;
}

/** A courier on the map. Filled is riding, a ring is free, and dashes mean that nobody knows. */
export function CourierMark({ courier, state, chosen, now, dot = false, reachable, onChoose }: Props) {
  return (
    <button
      type="button"
      className={`courier-mark ${state} ${dot ? 'dot' : ''}`}
      aria-pressed={chosen}
      aria-label={`${courier.id}, ${VEHICLES[courier.vehicle].toLowerCase()}, ${STATES[state]}, ${seen(courier, now)}`}
      title={courier.id}
      tabIndex={reachable ? 0 : -1}
      data-courier={courier.id}
      onClick={onChoose}
    >
      {dot ? '' : shortId(courier.id)}
    </button>
  );
}

/** The same shapes, small, to say what they mean. */
export function Legend() {
  return (
    <ul className="legend" data-chrome="" aria-label="Couriers on the map">
      <li>
        <span aria-hidden="true" className="courier-mark riding" /> Riding
      </li>
      <li>
        <span aria-hidden="true" className="courier-mark free" /> Free
      </li>
      <li>
        <span aria-hidden="true" className="courier-mark lost" /> Signal lost
      </li>
    </ul>
  );
}
