# ADR-0012: Changes as they happen

Status: accepted

## Context

Dispatchers look at a map all day. Any instance can change an order, and the browser is connected to another one.

## Decision

**The database says what has changed.** Triggers send the number of the order or the ID of the courier with `NOTIFY`. That is part of the transaction: nobody hears of a change that was rolled back, and no code can forget to tell. Every instance listens on a connection of its own.

**A message says which, not what.** Each instance collects them for a second and reads the orders and couriers once for all who watch, so ten dispatchers cost as much as one. Every ten seconds it also asks whether their keys still work, and ends the streams of those that do not. Positions come from the memory that planning uses.

**Missing something is normal.** `NOTIFY` does not repeat what was said while nobody listened. After each new connection to the database the stream says `ready` again, and the browser loads the board. It does the same after its own connection was gone, so nothing has to be numbered or kept.

**Server-sent events.** The stream has one direction, and everything else is an ordinary request. The browser API for them cannot send a key, so the console reads the stream with `fetch`.

**Nobody holds up the others.** Each watcher has a queue of 64 messages. Whoever is slower than that is disconnected and starts again.

## Alternatives

- **An outbox and a Kafka topic.** Right for other systems that must not miss anything. These readers look at the present and can load it again.
- **WebSockets.** They need their own rules for keys, proxies and connecting again, for a direction that nobody uses.
- **Asking again every second.** Works, and costs the same for a quiet night as for a busy evening.

## Consequences

- One connection of the pool is always in use.
- A pooler in front of PostgreSQL has to work in session mode for this connection.
