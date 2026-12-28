import type { City, StreetKind, Tile } from './city';
import { type Label, type Placed, place as placeLabels, spotsOnPost, type Spot, type Taken } from './labels';
import {
  around,
  type Box,
  fit,
  type Padding,
  type Point,
  type Size,
  toScreen,
  type View,
  within,
  zoomed,
} from './projection';
import { ahead } from './way';

/** How a way is drawn. `chosen` is the one that everything else on the page is about. */
export type Look = 'other' | 'offered' | 'lost' | 'chosen' | 'chosen-lost';

export interface Way {
  id: string;
  legs: Point[][];
  look: Look;
  /** The pin that rides along it. What is behind the pin is left out. */
  rider: string | null;
}

interface Pin {
  element: HTMLElement;
  radius: number;
  /** Labels keep away from it. */
  solid: boolean;
  from: Point;
  to: Point;
  now: Point;
  began: number;
}

interface Tag {
  element: HTMLElement;
  /** A place, or the ID of a pin that it goes with. */
  at: Point | string;
  spots: (form: Size) => Spot[];
  rank: number;
  room: number;
  forms: Size[];
  current: Placed | null;
}

/** As long as positions usually take to come, so that couriers ride instead of jumping. */
const RIDE = 1_800;
const GLIDE = 260;
/** Farther than this in one step nobody rides. The courier was away in between. */
const JUMP = 400;

const COLOURS = {
  ground: '#eceaee',
  green: '#d5dfcd',
  water: '#c9d5de',
  street: '#ffffff',
  other: '#b7afbf',
  asphalt: '#25212a',
  damson: '#8a1e74',
};

/** Meters, then the thinnest and the thickest line in pixels. */
const WIDTHS: Record<StreetKind, [number, number, number]> = {
  small: [4.5, 0.9, 6],
  minor: [9, 1.5, 11],
  main: [15, 2.8, 16],
  major: [20, 3.8, 21],
};
/** Paths and drives only appear when there is room for them. */
const SMALL_FROM = 0.3;

const calm = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;
const eased = (t: number) => 1 - (1 - t) ** 3;

/**
 * Draws the city and keeps everything on it in its place. It works outside of React, because a finger moves the map
 * sixty times in a second.
 */
export class MapEngine {
  private view: View = { x: 0, y: 0, scale: 0.2 };
  private size: Size = { width: 0, height: 0 };
  private dots = 1;
  private readonly pins = new Map<string, Pin>();
  private readonly tags = new Map<string, Tag>();
  private ways: Way[] = [];
  private wanted: { points: Point[]; padding: Padding } | null = null;
  /** Whether nobody has moved the map since it was fitted last. */
  private untouched = true;
  private glide: { from: View; to: View; began: number } | null = null;
  private stale = { ground: true, ways: true, places: true, labels: true };
  private request = 0;
  private readonly sizes: ResizeObserver;
  private readonly measures: ResizeObserver;
  private readonly watchers = new Set<() => void>();

  constructor(
    private readonly stage: HTMLElement,
    private readonly ground: HTMLCanvasElement,
    private readonly lines: HTMLCanvasElement,
    readonly city: City,
  ) {
    this.sizes = new ResizeObserver(() => {
      this.resize();
    });
    this.sizes.observe(stage);
    this.measures = new ResizeObserver((entries) => {
      for (const { target } of entries) {
        const tag = this.tags.get((target as HTMLElement).dataset['tag'] ?? '');
        if (tag) this.measure(tag);
      }
    });
    this.resize();
  }

  stop() {
    cancelAnimationFrame(this.request);
    this.sizes.disconnect();
    this.measures.disconnect();
  }

  // What is on the map

  setPin(id: string, element: HTMLElement, at: Point, radius: number, solid: boolean) {
    const pin = this.pins.get(id);
    const time = performance.now();
    if (pin?.element !== element) {
      this.pins.set(id, { element, radius, solid, from: at, to: at, now: at, began: 0 });
    } else {
      pin.radius = radius;
      pin.solid = solid;
      if (pin.to.x !== at.x || pin.to.y !== at.y) {
        const far = Math.hypot(at.x - pin.now.x, at.y - pin.now.y) > JUMP;
        const from = far || calm() ? at : pin.now;
        Object.assign(pin, { from, to: at, now: from, began: time });
      }
    }
    this.mark('places', 'labels');
  }

  removePin(id: string) {
    this.pins.delete(id);
    this.mark('labels');
  }

  setTag(id: string, element: HTMLElement, at: Point | string, rank: number, spots: Tag['spots'], room = 0) {
    const tag = this.tags.get(id);
    if (tag?.element !== element) {
      element.dataset['tag'] = id;
      // Until it has a place.
      element.toggleAttribute('data-hidden', true);
      const added: Tag = { element, at, rank, spots, room, forms: [], current: null };
      this.tags.set(id, added);
      this.measure(added);
      this.measures.observe(element);
    } else Object.assign(tag, { at, rank, spots, room });
    this.mark('labels', 'places');
  }

  removeTag(id: string) {
    const tag = this.tags.get(id);
    if (tag) this.measures.unobserve(tag.element);
    this.tags.delete(id);
    this.mark('labels');
  }

  setWays(ways: Way[]) {
    this.ways = ways;
    this.mark('ways');
  }

  // What part of the city is seen

  /** Shows all of these points, now and when the size changes, until somebody moves the map. */
  show(points: Point[], padding: Padding, glide = false) {
    this.wanted = { points, padding };
    this.untouched = true;
    this.refit(glide);
  }

  reshow() {
    this.untouched = true;
    this.refit(true);
  }

  /** Takes a point into view if it is not there. */
  reveal(point: Point) {
    const { x, y } = toScreen(this.view, this.size, point);
    const edge = 48;
    if (x > edge && y > edge && x < this.size.width - edge && y < this.size.height - edge) return;
    this.untouched = false;
    this.goTo({ ...this.view, x: point.x, y: point.y }, true);
  }

  move(dx: number, dy: number) {
    this.untouched = false;
    this.glide = null;
    const { x, y, scale } = this.view;
    this.goTo({ scale, x: x - dx / scale, y: y - dy / scale }, false);
  }

  zoom(factor: number, at?: Point, glide = false) {
    this.untouched = false;
    const middle = { x: this.size.width / 2, y: this.size.height / 2 };
    const from = this.glide && glide ? this.glide.to : this.view;
    this.goTo(zoomed(from, this.size, at ?? middle, factor, this.city.box), glide);
  }

  /** Pixels per meter. */
  get scale() {
    return this.view.scale;
  }

  /** Is told when the scale has changed. */
  watch(watcher: () => void) {
    this.watchers.add(watcher);
    return () => {
      this.watchers.delete(watcher);
    };
  }

  private refit(glide: boolean) {
    if (!this.wanted || this.size.width === 0) return;
    const box: Box | null = around(this.wanted.points);
    if (box) this.goTo(fit(box, this.size, this.wanted.padding, this.city.box), glide);
  }

  private goTo(view: View, glide: boolean) {
    const to = within(view, this.size, this.city.box);
    if (glide && !calm()) this.glide = { from: this.view, to, began: performance.now() };
    else {
      this.glide = null;
      this.see(to);
    }
    this.mark('places');
  }

  private see(view: View) {
    const rescaled = view.scale !== this.view.scale;
    this.view = view;
    this.mark('ground', 'ways', 'places', 'labels');
    if (rescaled) {
      this.watchers.forEach((watcher) => {
        watcher();
      });
    }
  }

  private resize() {
    const { clientWidth: width, clientHeight: height } = this.stage;
    if (width === 0 || height === 0) return;
    this.size = { width, height };
    this.dots = Math.min(window.devicePixelRatio || 1, 2);
    for (const canvas of [this.ground, this.lines]) {
      canvas.width = Math.round(width * this.dots);
      canvas.height = Math.round(height * this.dots);
    }
    if (this.untouched && this.wanted) this.refit(false);
    else this.see(within(this.view, this.size, this.city.box));
    // A canvas is empty after its size has changed, so do not wait for the next frame.
    this.draw(performance.now());
  }

  private measure(tag: Tag) {
    const { element } = tag;
    const compact = element.hasAttribute('data-compact');
    element.toggleAttribute('data-compact', false);
    const full = { width: element.offsetWidth, height: element.offsetHeight };
    element.toggleAttribute('data-compact', true);
    const small = { width: element.offsetWidth, height: element.offsetHeight };
    element.toggleAttribute('data-compact', compact);
    tag.forms = small.width === full.width && small.height === full.height ? [full] : [full, small];
    this.mark('labels');
  }

  // Drawing

  private mark(...what: (keyof MapEngine['stale'])[]) {
    for (const each of what) this.stale[each] = true;
    if (this.request === 0) {
      this.request = requestAnimationFrame((time) => {
        this.draw(time);
      });
    }
  }

  private draw(time: number) {
    cancelAnimationFrame(this.request);
    this.request = 0;
    if (this.size.width === 0) return;

    if (this.glide) {
      const { from, to, began } = this.glide;
      const part = Math.min(Math.max((time - began) / GLIDE, 0), 1);
      const t = eased(part);
      if (part === 1) this.glide = null;
      // The scale changes by a factor, so the middle has to follow it to go straight.
      const scale = from.scale * (to.scale / from.scale) ** t;
      const way =
        to.scale === from.scale ? t : (1 / from.scale - 1 / scale) / (1 / from.scale - 1 / to.scale);
      this.see({ scale, x: from.x + (to.x - from.x) * way, y: from.y + (to.y - from.y) * way });
    }
    let riding = false;
    for (const pin of this.pins.values()) {
      if (pin.now === pin.to) continue;
      const t = Math.min(Math.max((time - pin.began) / RIDE, 0), 1);
      pin.now =
        t === 1
          ? pin.to
          : { x: pin.from.x + (pin.to.x - pin.from.x) * t, y: pin.from.y + (pin.to.y - pin.from.y) * t };
      riding = true;
    }

    const { ground, ways, places, labels } = this.stale;
    this.stale = { ground: false, ways: false, places: false, labels: false };
    if (ground) this.drawGround();
    if (labels) this.placeTags();
    if (ways || labels || riding) this.drawWays();
    if (places || labels || riding) this.moveElements();
    if (riding || this.glide) this.mark('places');
  }

  private context(canvas: HTMLCanvasElement): CanvasRenderingContext2D | null {
    const context = canvas.getContext('2d');
    if (!context) return null;
    context.setTransform(1, 0, 0, 1, 0, 0);
    context.clearRect(0, 0, canvas.width, canvas.height);
    const { x, y, scale } = this.view;
    const zoom = scale * this.dots;
    context.setTransform(zoom, 0, 0, zoom, canvas.width / 2 - x * zoom, canvas.height / 2 - y * zoom);
    context.lineJoin = 'round';
    context.lineCap = 'round';
    return context;
  }

  private drawGround() {
    const context = this.context(this.ground);
    if (!context) return;
    const { x, y, scale } = this.view;
    const half = { x: this.size.width / 2 / scale + 15, y: this.size.height / 2 / scale + 15 };
    const seen = ({ box }: Tile) =>
      box.left < x + half.x && box.right > x - half.x && box.top < y + half.y && box.bottom > y - half.y;
    const fill = (tiles: Tile[], colour: string) => {
      context.fillStyle = colour;
      for (const tile of tiles) if (seen(tile)) context.fill(tile.path, 'evenodd');
    };
    const stroke = (tiles: Tile[], colour: string, [meters, least, most]: [number, number, number]) => {
      context.strokeStyle = colour;
      // From far away the streets are thinner, or they would fill the city.
      const thinnest = least * Math.min(Math.max(scale / 0.14, 0.45), 1);
      context.lineWidth = Math.min(Math.max(meters * scale, thinnest), most) / scale;
      for (const tile of tiles) if (seen(tile)) context.stroke(tile.path);
    };
    context.fillStyle = COLOURS.ground;
    context.fillRect(x - half.x, y - half.y, half.x * 2, half.y * 2);
    fill(this.city.green, COLOURS.green);
    stroke(this.city.rivers, COLOURS.water, [9, 1.5, 14]);
    fill(this.city.water, COLOURS.water);
    const { streets } = this.city;
    if (scale >= SMALL_FROM) stroke(streets.small, COLOURS.street, WIDTHS.small);
    stroke(streets.minor, COLOURS.street, WIDTHS.minor);
    stroke(streets.main, COLOURS.street, WIDTHS.main);
    stroke(streets.major, COLOURS.street, WIDTHS.major);
  }

  private drawWays() {
    const context = this.context(this.lines);
    if (!context) return;
    const { scale } = this.view;
    const stroke = (path: Path2D, colour: string, width: number, dash: number[] = []) => {
      context.strokeStyle = colour;
      context.lineWidth = width / scale;
      context.setLineDash(dash.map((length) => length / scale));
      context.stroke(path);
    };
    // The chosen one lies on top.
    const order = [...this.ways].sort(
      (a, b) => Number(a.look.startsWith('chosen')) - Number(b.look.startsWith('chosen')),
    );
    for (const way of order) {
      const rider = way.rider === null ? undefined : this.pins.get(way.rider);
      const [first = [], ...rest] = way.legs;
      const path = new Path2D();
      for (const leg of [rider ? ahead(first, rider.now) : first, ...rest]) {
        leg.forEach(({ x, y }, i) => {
          if (i === 0) path.moveTo(x, y);
          else path.lineTo(x, y);
        });
      }
      switch (way.look) {
        case 'other':
          stroke(path, COLOURS.other, 2.5);
          break;
        case 'lost':
          stroke(path, COLOURS.other, 2.5, [9, 7]);
          break;
        case 'offered':
          stroke(path, COLOURS.asphalt, 2, [2, 7]);
          break;
        case 'chosen':
          stroke(path, COLOURS.street, 9);
          stroke(path, COLOURS.damson, 4);
          break;
        case 'chosen-lost':
          stroke(path, COLOURS.street, 9);
          stroke(path, COLOURS.damson, 4, [9, 8]);
          break;
      }
    }
    // The posts of the signs are drawn here, so that they are behind the couriers and never cross one out.
    const posts = new Path2D();
    for (const { at, spots, current, forms } of this.tags.values()) {
      const foot = typeof at === 'string' ? this.pins.get(at)?.now : at;
      if (spots !== spotsOnPost || !current || !foot) continue;
      const height = forms[current.form]?.height ?? 0;
      posts.moveTo(foot.x, foot.y);
      posts.lineTo(foot.x, foot.y + (current.spot.y + height) / scale);
    }
    stroke(posts, COLOURS.asphalt, 3);
  }

  private where(at: Point | string): Point | null {
    const place = typeof at === 'string' ? this.pins.get(at)?.now : at;
    return place ? toScreen(this.view, this.size, place) : null;
  }

  private placeTags() {
    const taken: Taken[] = [];
    for (const { solid, now, radius } of this.pins.values()) {
      if (!solid) continue;
      const { x, y } = toScreen(this.view, this.size, now);
      taken.push({ left: x - radius, top: y - radius, right: x + radius, bottom: y + radius, soft: true });
    }
    for (const chrome of this.stage.querySelectorAll<HTMLElement>('[data-chrome]')) {
      const { offsetLeft: left, offsetTop: top, offsetWidth, offsetHeight } = chrome;
      taken.push({ left, top, right: left + offsetWidth, bottom: top + offsetHeight });
    }
    const tags = [...this.tags.values()].filter(({ at }) => this.where(at) !== null);
    const labels = tags.map<Label>((tag) => ({
      ...tag,
      at: this.where(tag.at) as Point,
      insists: tag.spots === spotsOnPost,
    }));
    placeLabels(labels, taken, this.size).forEach((placed, i) => {
      const tag = tags[i] as Tag;
      tag.current = placed;
      tag.element.toggleAttribute('data-hidden', placed === null);
      tag.element.toggleAttribute('data-compact', placed ? placed.form > 0 : tag.forms.length > 1);
    });
  }

  private moveElements() {
    for (const { element, now, to } of this.pins.values()) {
      const { x, y } = toScreen(this.view, this.size, now);
      const still = now === to && !this.glide;
      element.style.transform = still
        ? `translate(${Math.round(x)}px, ${Math.round(y)}px)`
        : `translate(${x.toFixed(2)}px, ${y.toFixed(2)}px)`;
    }
    for (const { element, at, current } of this.tags.values()) {
      const point = this.where(at);
      if (!point || !current) continue;
      element.style.transform = `translate(${Math.round(point.x + current.spot.x)}px, ${Math.round(point.y + current.spot.y)}px)`;
    }
  }
}
