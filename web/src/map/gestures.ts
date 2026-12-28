import type { MapEngine } from './engine';

/** Farther than this it is a drag and not a click. */
const SLACK = 4;

/** Moves the map with a mouse, one finger or two. A plain wheel goes on scrolling the page. */
export function listenToGestures(stage: HTMLElement, engine: MapEngine): () => void {
  const fingers = new Map<number, { x: number; y: number }>();
  let dragging = false;
  let start = { x: 0, y: 0 };

  const middle = () => {
    const all = [...fingers.values()];
    const x = all.reduce((sum, each) => sum + each.x, 0) / all.length;
    const y = all.reduce((sum, each) => sum + each.y, 0) / all.length;
    const [a, b] = all;
    return { x, y, spread: a && b ? Math.hypot(a.x - b.x, a.y - b.y) : 0 };
  };
  const inside = (x: number, y: number) => {
    const { left, top } = stage.getBoundingClientRect();
    return { x: x - left, y: y - top };
  };

  const down = (event: PointerEvent) => {
    if (event.pointerType === 'mouse' && event.button !== 0) return;
    if (event.target instanceof Element && event.target.closest('[data-chrome]')) return;
    if (fingers.size === 0) {
      dragging = false;
      start = { x: event.clientX, y: event.clientY };
    }
    fingers.set(event.pointerId, { x: event.clientX, y: event.clientY });
  };
  const up = (event: PointerEvent) => {
    fingers.delete(event.pointerId);
    if (fingers.size === 0) stage.toggleAttribute('data-dragging', false);
  };
  const move = (event: PointerEvent) => {
    if (!fingers.has(event.pointerId)) return;
    if (event.buttons === 0) {
      // The button was released outside of the map, where nobody noticed.
      up(event);
      return;
    }
    const before = middle();
    fingers.set(event.pointerId, { x: event.clientX, y: event.clientY });
    const now = middle();
    if (!dragging) {
      if (fingers.size === 1 && Math.hypot(now.x - start.x, now.y - start.y) < SLACK) return;
      dragging = true;
      for (const id of fingers.keys()) stage.setPointerCapture(id);
      stage.toggleAttribute('data-dragging', true);
    }
    engine.move(now.x - before.x, now.y - before.y);
    if (before.spread > 0 && now.spread > 0) engine.zoom(now.spread / before.spread, inside(now.x, now.y));
  };
  const click = (event: MouseEvent) => {
    if (!dragging) return;
    // The end of a drag that began on a courier does not choose the courier.
    dragging = false;
    event.stopPropagation();
    event.preventDefault();
  };
  const wheel = (event: WheelEvent) => {
    if (!event.ctrlKey && !event.metaKey) return;
    event.preventDefault();
    const steps = event.deltaMode === 1 ? event.deltaY * 16 : event.deltaY;
    engine.zoom(Math.exp(-Math.min(Math.max(steps, -80), 80) * 0.006), inside(event.clientX, event.clientY));
  };
  const twice = (event: MouseEvent) => {
    if (event.target instanceof Element && event.target.closest('button, a, [data-chrome]')) return;
    engine.zoom(event.shiftKey ? 0.5 : 2, inside(event.clientX, event.clientY), true);
  };

  stage.addEventListener('pointerdown', down);
  stage.addEventListener('pointermove', move);
  stage.addEventListener('pointerup', up);
  stage.addEventListener('pointercancel', up);
  stage.addEventListener('click', click, true);
  stage.addEventListener('wheel', wheel, { passive: false });
  stage.addEventListener('dblclick', twice);
  return () => {
    stage.removeEventListener('pointerdown', down);
    stage.removeEventListener('pointermove', move);
    stage.removeEventListener('pointerup', up);
    stage.removeEventListener('pointercancel', up);
    stage.removeEventListener('click', click, true);
    stage.removeEventListener('wheel', wheel);
    stage.removeEventListener('dblclick', twice);
  };
}
