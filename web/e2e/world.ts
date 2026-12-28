import type { components } from '../src/api/schema';
import { CONSOLE } from './target';

type Schemas = components['schemas'];
type Order = Schemas['OrderView'];

const inMinutes = (minutes: number) => new Date(Date.now() + minutes * 60_000).toISOString();

/** A small city that the tests know: a few couriers who stand still, and the orders that a test needs. */
export class World {
  private key = '';
  private readonly places = new Map<string, [number, number]>();
  private timer: NodeJS.Timeout | undefined;
  private readonly keys: string[] = [];

  async call<T>(method: 'GET' | 'POST' | 'DELETE', path: string, body?: object): Promise<T> {
    if (this.key === '') {
      const config = (await (await fetch(`${CONSOLE}/config.json`)).json()) as { sampleKey: string };
      this.key = config.sampleKey;
    }
    const answer = await fetch(`${CONSOLE}${path}`, {
      method,
      headers: { Authorization: `Bearer ${this.key}`, 'Content-Type': 'application/json' },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    const text = await answer.text();
    if (!answer.ok) throw new Error(`${method} ${path}: ${answer.status} ${text}`);
    return (text === '' ? null : JSON.parse(text)) as T;
  }

  /** Ends everything that is going on, whoever it belongs to. See target.ts for where that is allowed. */
  async clear() {
    const { orders, couriers } = await this.call<Schemas['BoardView']>('GET', '/v1/board');
    for (const { id, state, courierId } of orders) {
      await (state === 'PICKED_UP'
        ? this.call('POST', `/v1/orders/${id}/delivered`, { courierId })
        : this.call('POST', `/v1/orders/${id}/cancel`));
    }
    for (const { id } of couriers) await this.call('POST', `/v1/couriers/${id}/end-shift`);
  }

  /** Four who send their position, and one who has just stopped. An old position would not be taken. */
  async couriers() {
    await this.courier('E-07', 'SCOOTER', 6, [46.0545, 14.506]);
    await this.courier('E-06', 'SCOOTER', 6, [46.0605, 14.5225]);
    await this.courier('E-02', 'SCOOTER', 6, [46.0405, 14.488]);
    await this.courier('E-09', 'BIKE', 4, [46.0575, 14.4905]);
    await this.courier('E-11', 'SCOOTER', 6, [46.0465, 14.514], 0.4);
    this.timer = setInterval(() => void this.send(), 15_000);
  }

  async courier(id: string, vehicle: string, capacity: number, at: [number, number], minutesAgo = 0) {
    try {
      await this.call('POST', '/v1/couriers', { id, vehicle, capacity });
    } catch (error) {
      // They stay after the first time.
      if (!String(error).includes(' 409 ')) throw error;
    }
    await this.call('POST', `/v1/couriers/${id}/start-shift`, { endsAt: inMinutes(180) });
    const [latitude, longitude] = at;
    await this.call('POST', '/v1/positions', {
      positions: [{ courierId: id, at: inMinutes(-minutesAgo), latitude, longitude }],
    });
    if (minutesAgo === 0) this.places.set(id, at);
  }

  async send() {
    await this.call('POST', '/v1/positions', {
      positions: [...this.places].map(([courierId, [latitude, longitude]]) => ({
        courierId,
        at: inMinutes(0),
        latitude,
        longitude,
      })),
    });
  }

  /** From one side of the old town to the other. */
  order(size: number, minutes = 45): Promise<Order> {
    return this.call('POST', '/v1/orders', {
      reference: `test-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
      size,
      pickup: { name: 'Copper Ladle', latitude: 46.0525, longitude: 14.502 },
      dropoff: { name: '9 Cinder Row', latitude: 46.0445, longitude: 14.5215 },
      readyAt: inMinutes(0),
      dueFrom: inMinutes(0),
      dueUntil: inMinutes(minutes),
    });
  }

  read = (id: number) => this.call<Order>('GET', `/v1/orders/${id}`);

  /** Waits until a round has offered the order to somebody. */
  async offered(id: number): Promise<Order> {
    for (let i = 0; i < 60; i++) {
      const order = await this.read(id);
      if (order.state === 'OFFERED') return order;
      await new Promise((done) => setTimeout(done, 250));
    }
    throw new Error(`Nobody was asked for #${id}`);
  }

  async accept(id: number): Promise<Order> {
    const { courierId } = await this.offered(id);
    const { offer } = await this.call<Schemas['CourierView']>('GET', `/v1/couriers/${courierId ?? ''}`);
    await this.call('POST', `/v1/offers/${offer?.id ?? 0}/accept`, { courierId });
    return this.read(id);
  }

  assign = (id: number, courierId: string, reason: string) =>
    this.call<Order>('POST', `/v1/orders/${id}/assign`, { courierId, reason });

  /** A key that works until the end of the file. */
  async newKey(role: string): Promise<string> {
    const made = await this.call<Schemas['CreatedKey']>('POST', '/v1/keys', { name: `Test ${role}`, role });
    this.keys.push(made.id);
    return made.secret;
  }

  /** The report of a failed test has the requests in it, and with them these keys. */
  async revokeKeys() {
    for (const id of this.keys.splice(0)) await this.call('DELETE', `/v1/keys/${id}`);
  }

  stop() {
    clearInterval(this.timer);
  }
}
