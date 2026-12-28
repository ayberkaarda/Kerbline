import type { BoardView, Courier, Order } from '../api/client';

/** Everything that is going on, by number and by ID. */
export interface Board {
  orders: ReadonlyMap<number, Order>;
  couriers: ReadonlyMap<string, Courier>;
  /** Orders that ended while somebody was watching, as they were at the end. */
  over: ReadonlyMap<number, Order>;
}

/** Only as many as somebody may still have open. */
const REMEMBERED = 200;

/** What the stream says: orders and couriers that are new or different, each of them complete. */
export interface Changes {
  orders: Order[];
  couriers: Courier[];
}

export const isOver = ({ state }: Pick<Order, 'state'>) => state === 'DELIVERED' || state === 'CANCELLED';

export const fromView = ({ orders, couriers }: Pick<BoardView, 'orders' | 'couriers'>): Board => ({
  orders: new Map(orders.map((order) => [order.id, order])),
  couriers: new Map(couriers.map((courier) => [courier.id, courier])),
  over: new Map(),
});

/** The board has only what is not over yet, and only who works now or has something left to do. */
export function changed(board: Board, { orders, couriers }: Changes): Board {
  const nextOrders = new Map(board.orders);
  const over = new Map(board.over);
  for (const order of orders) {
    if (isOver(order)) {
      nextOrders.delete(order.id);
      over.set(order.id, order);
    } else nextOrders.set(order.id, order);
  }
  const nextCouriers = new Map(board.couriers);
  for (const courier of couriers) {
    if (courier.onDuty || courier.stops.length > 0) nextCouriers.set(courier.id, courier);
    else nextCouriers.delete(courier.id);
  }
  return {
    orders: orders.length > 0 ? nextOrders : board.orders,
    couriers: couriers.length > 0 ? nextCouriers : board.couriers,
    over: new Map([...over].slice(-REMEMBERED)),
  };
}
