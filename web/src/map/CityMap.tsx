import {
  createContext,
  type FocusEvent,
  type KeyboardEvent,
  type ReactNode,
  useContext,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
} from 'react';
import { type City, loadCity } from './city';
import './CityMap.css';
import { MapEngine, type Way } from './engine';
import { listenToGestures } from './gestures';
import { spotOnPlace, spotsAround, spotsOnPost } from './labels';
import type { Padding, Place } from './projection';

const Engine = createContext<MapEngine | null>(null);

export function useEngine(): MapEngine {
  const engine = useContext(Engine);
  if (!engine) throw new Error('This belongs on a map.');
  return engine;
}

/** The streets, or null until they have arrived. */
export function useCity(): City | null {
  const [city, setCity] = useState<City | null>(null);
  useEffect(() => {
    let here = true;
    loadCity().then(
      (loaded) => {
        if (here) setCity(loaded);
      },
      () => undefined,
    );
    return () => {
      here = false;
    };
  }, []);
  return city;
}

/** Whether the map is closer than that many pixels per meter. */
export function useCloser(than: number): boolean {
  const engine = useEngine();
  return useSyncExternalStore(
    (changed) => engine.watch(changed),
    () => engine.scale >= than,
  );
}

const STEPS: Record<string, number> = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 };

/**
 * For a group of things on the map: the arrow keys go from one to the next. The things have the attribute `data-step`
 * and stand in the order of their places. Only one of them should be reached with the Tab key.
 */
export function useArrows(places: Place[]) {
  const engine = useEngine();
  const ref = useRef<HTMLDivElement>(null);
  const onKeyDown = (event: KeyboardEvent) => {
    const step = STEPS[event.key];
    const all = [...(ref.current?.querySelectorAll<HTMLElement>('[data-step]') ?? [])];
    const from = all.indexOf(event.target as HTMLElement);
    if (step === undefined || from < 0) return;
    event.preventDefault();
    all[(from + step + all.length) % all.length]?.focus({ preventScroll: true });
  };
  // However somebody gets there with the keyboard, it is on the screen then. A mouse is there already.
  const onFocus = ({ target, currentTarget }: FocusEvent<HTMLElement>) => {
    const place = places[[...currentTarget.querySelectorAll('[data-step]')].indexOf(target)];
    if (place && target.matches(':focus-visible')) engine.reveal(engine.city.project(place));
  };
  return { ref, onKeyDown, onFocus };
}

interface Props {
  /** What the map shows, for people who cannot see it. */
  label: string;
  /** All of these are on the map at the beginning. */
  show: Place[];
  padding: Padding;
  /** The map is fitted again when this changes. */
  showKey: string;
  className?: string;
  /** Things that stay in a corner. They have the attribute `data-chrome`. */
  corner?: ReactNode;
  children?: ReactNode;
}

/** The city, drawn by the console itself. Nothing is asked from anybody else. */
export function CityMap({ label, show, padding, showKey, className = '', corner, children }: Props) {
  const stage = useRef<HTMLDivElement>(null);
  const ground = useRef<HTMLCanvasElement>(null);
  const lines = useRef<HTMLCanvasElement>(null);
  const [engine, setEngine] = useState<MapEngine | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let made: { engine: MapEngine; deafen: () => void } | null = null;
    let here = true;
    loadCity().then(
      (city) => {
        if (!here || !stage.current || !ground.current || !lines.current) return;
        const created = new MapEngine(stage.current, ground.current, lines.current, city);
        made = { engine: created, deafen: listenToGestures(stage.current, created) };
        setEngine(created);
      },
      () => {
        setFailed(true);
      },
    );
    return () => {
      here = false;
      made?.deafen();
      made?.engine.stop();
    };
  }, []);

  const showAll = (on: MapEngine, glide = false) => {
    if (show.length > 0) on.show(show.map(on.city.project), padding, glide);
  };
  useLayoutEffect(() => {
    if (engine) showAll(engine);
    // Only a new key moves the map. Otherwise it would follow every courier.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [engine, showKey]);

  return (
    <div ref={stage} className={`map ${className}`}>
      <canvas ref={ground} role="img" aria-label={label} />
      <canvas ref={lines} aria-hidden="true" className="map-lines" />
      {engine && (
        <Engine value={engine}>
          <Districts />
          {children}
        </Engine>
      )}
      {failed && (
        <p className="map-failed" data-chrome="">
          The streets could not be loaded. Reload the page to try again.
        </p>
      )}
      {corner}
      {engine && (
        <div className="map-zoom" data-chrome="" role="group" aria-label="Map">
          <button
            type="button"
            aria-label="Zoom in"
            title="Zoom in (Ctrl and wheel)"
            onClick={() => {
              engine.zoom(1.7, undefined, true);
            }}
          >
            <svg aria-hidden="true" viewBox="0 0 16 16" width="16" height="16">
              <path d="M8 2.5V13.5M2.5 8H13.5" />
            </svg>
          </button>
          <button
            type="button"
            aria-label="Zoom out"
            title="Zoom out (Ctrl and wheel)"
            onClick={() => {
              engine.zoom(1 / 1.7, undefined, true);
            }}
          >
            <svg aria-hidden="true" viewBox="0 0 16 16" width="16" height="16">
              <path d="M2.5 8H13.5" />
            </svg>
          </button>
          <button
            type="button"
            aria-label="Show everything"
            title="Show everything"
            onClick={() => {
              // Not what there was at the beginning, but what there is now.
              showAll(engine, true);
            }}
          >
            <svg aria-hidden="true" viewBox="0 0 16 16" width="16" height="16">
              <path d="M2.5 6V2.5H6M10 2.5H13.5V6M13.5 10V13.5H10M6 13.5H2.5V10" />
            </svg>
          </button>
        </div>
      )}
      <a
        className="map-source"
        data-chrome=""
        href="https://www.openstreetmap.org/copyright"
        target="_blank"
        rel="noreferrer"
      >
        © OpenStreetMap contributors
      </a>
    </div>
  );
}

function Districts() {
  const { city } = useEngine();
  const close = useCloser(0.3);
  const districts = close ? city.districts : city.districts.filter(({ rank }) => rank < 2);
  return districts.map(({ name, rank, at }) => (
    <Tag key={`${name} ${at.x}`} at={at} rank={100 + rank} kind="place">
      <span className="map-district">{name}</span>
    </Tag>
  ));
}

interface PinProps {
  id: string;
  at: Place;
  /** Pixels from the middle to the edge. */
  radius: number;
  solid?: boolean;
  className?: string;
  children: ReactNode;
}

/** Something with its middle on a place. If the place changes, it rides there. */
export function Pin({ id, at, radius, solid = true, className = '', children }: PinProps) {
  const engine = useEngine();
  const ref = useRef<HTMLDivElement>(null);
  const { latitude, longitude } = at;
  useLayoutEffect(() => {
    if (ref.current) {
      engine.setPin(id, ref.current, engine.city.project({ latitude, longitude }), radius, solid);
    }
  }, [engine, id, latitude, longitude, radius, solid]);
  useLayoutEffect(
    () => () => {
      engine.removePin(id);
    },
    [engine, id],
  );
  return (
    <div ref={ref} className={`pin ${className}`}>
      {children}
    </div>
  );
}

interface TagProps {
  /** A place, a point of the plan, or the ID of a pin. */
  at: Place | { x: number; y: number } | string;
  /** Lower gets the better place. */
  rank: number;
  kind?: 'beside' | 'post' | 'place';
  /** Pixels between the place and the tag. */
  gap?: number;
  children: ReactNode;
}

/** Words next to a place. They are left out where they would cover something, so they never say anything new. */
export function Tag({ at, rank, kind = 'beside', gap = 24, children }: TagProps) {
  const engine = useEngine();
  const id = useId();
  const ref = useRef<HTMLDivElement>(null);
  const spots = useMemo(
    () => (kind === 'beside' ? spotsAround(gap) : kind === 'post' ? spotsOnPost : spotOnPlace),
    [kind, gap],
  );
  const room = kind === 'place' ? 34 : 0;
  const pin = typeof at === 'string' ? at : null;
  const point = typeof at === 'string' ? null : 'x' in at ? at : engine.city.project(at);
  const x = point?.x ?? 0;
  const y = point?.y ?? 0;
  useLayoutEffect(() => {
    if (ref.current) engine.setTag(id, ref.current, pin ?? { x, y }, rank, spots, room);
  }, [engine, id, pin, x, y, rank, spots, room]);
  useLayoutEffect(
    () => () => {
      engine.removeTag(id);
    },
    [engine, id],
  );
  return (
    <div ref={ref} className={`tag tag-${kind}`} aria-hidden="true">
      {children}
    </div>
  );
}

/** The ways of couriers. */
export function Ways({ ways }: { ways: Way[] }) {
  const engine = useEngine();
  useLayoutEffect(() => {
    engine.setWays(ways);
  }, [engine, ways]);
  return null;
}
