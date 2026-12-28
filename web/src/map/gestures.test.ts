import { beforeEach, expect, it, vi } from 'vitest';
import type { MapEngine } from './engine';
import { listenToGestures } from './gestures';

const engine = { move: vi.fn(), zoom: vi.fn() };
let stage: HTMLElement;
const mouse = (type: string, x: number, buttons: number) =>
  stage.dispatchEvent(
    new PointerEvent(type, { pointerId: 1, pointerType: 'mouse', clientX: x, clientY: 0, buttons }),
  );

beforeEach(() => {
  stage = document.createElement('div');
  stage.setPointerCapture = () => undefined;
  engine.move.mockClear();
  listenToGestures(stage, engine as unknown as MapEngine);
});

it('moves the map while the button is held', () => {
  mouse('pointerdown', 10, 1);
  mouse('pointermove', 12, 1);
  expect(engine.move).not.toHaveBeenCalled();
  mouse('pointermove', 30, 1);
  expect(engine.move).toHaveBeenCalledWith(18, 0);
  mouse('pointerup', 30, 0);
  mouse('pointermove', 60, 0);
  expect(engine.move).toHaveBeenCalledTimes(1);
});

it('does not move it if the button was released outside', () => {
  mouse('pointerdown', 2, 1);
  mouse('pointermove', 80, 0);
  mouse('pointermove', 120, 0);
  expect(engine.move).not.toHaveBeenCalled();
});
