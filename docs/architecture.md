# Architecture

Kerbline gives delivery orders to moving couriers and keeps the times that recipients were promised. This document says how it is built. The reasons for each decision are in [adr](adr).

## What it promises

1. **An order has at most one courier, and no courier carries more than what fits.** The domain and the database both refuse anything else ([ADR-0001](adr/0001-postgresql-is-the-truth.md)).
2. **A plan never overwrites what has happened meanwhile.** Only the parts that do not fit any more are dropped ([ADR-0003](adr/0003-plan-first-check-later.md)).
3. **Nobody is planned with a place that is older than a minute** ([ADR-0004](adr/0004-where-couriers-are.md)).
4. **No order waits forever.** If nobody can keep the promise, it is brought late ([ADR-0005](adr/0005-late-is-better-than-never.md)).

## Parts

```mermaid
flowchart LR
    shop[shops] -- orders --> api
    phones[phones of the couriers] -- "positions, pickups, drop-offs" --> api
    subgraph server [server, any number of instances]
        api[API]
        judge[judges positions]
        places[places in memory]
        planner[planner]
        api ~~~ judge
        places --> planner
    end
    api -- positions --> kafka[(Kafka)] --> judge
    judge -- "last places, news" --> redis[(Redis)] --> places
    api <--> postgres[(PostgreSQL)]
    planner -- "snapshot, new routes" --> postgres
```

| Module | What it is |
| --- | --- |
| `domain` | Orders, routes and positions. Compiles against the JDK alone |
| `geo` | The index of couriers, the streets and travel times. Compiles against the JDK alone ([ADR-0006](adr/0006-an-index-of-our-own.md), [ADR-0007](adr/0007-travel-times-on-streets.md)) |
| `planning` | Strategies and timetables. Also needs no framework ([ADR-0002](adr/0002-a-modular-monolith.md)) |
| `server` | The API, the positions and the planning rounds |
| `simulator` | Invented days in Ljubljana, to compare the strategies |

## States of an order

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> OFFERED: a round finds a courier
    OFFERED --> ASSIGNED: the courier accepts
    OFFERED --> PLACED: no, no answer, or no signal
    PLACED --> ASSIGNED: a dispatcher decides
    ASSIGNED --> PLACED: given back, fallen behind, no signal, end of the shift, or a dispatcher
    ASSIGNED --> PICKED_UP
    PICKED_UP --> DELIVERED
    PLACED --> CANCELLED
    OFFERED --> CANCELLED
    ASSIGNED --> CANCELLED
    DELIVERED --> [*]
    CANCELLED --> [*]
```

An order that is on board cannot be cancelled and goes to nobody else.

## A planning round

1. Read the orders without a courier, the couriers on duty with their routes, and their places.
2. Let the strategy plan, for half a second at most. There are three of them, and [strategies.md](strategies.md) compares them.
3. Offer the new orders to each courier, if the courier has not changed since step 1. The orders are reserved until the answer ([ADR-0009](adr/0009-couriers-are-asked.md)).
4. Store with each order which couriers were compared, what each would have cost and what stood in the way. `GET /v1/orders/{id}/history` shows it.

A round begins a second after the last one ended.

## What a plan has to keep to

These rules are the same for all strategies ([ADR-0008](adr/0008-three-strategies-one-set-of-rules.md)):

- Never more on board than what fits, and every pickup before its drop-off.
- No accepted order becomes late because of a new one, or later than it is already.
- A new order comes in time, unless it has waited for too long ([ADR-0005](adr/0005-late-is-better-than-never.md)).
- The route ends within the shift.
- The stops that a courier has already keep their order.

## When an order changes hands

Another job looks for offers without an answer each second, and every ten seconds for couriers who are lost or have fallen behind. Their orders go back to the ones without a courier, unless they are on board or a dispatcher has pinned them ([ADR-0010](adr/0010-when-an-order-changes-hands.md)).

A dispatcher sees what every courier on duty would mean for an order (`GET /v1/orders/{id}/candidates`), and can give it to any of them who has room for it. The reason is stored with the order ([ADR-0011](adr/0011-people-can-overrule-the-plan.md)).

## Who sees what, live

`GET /v1/live` is a stream of everything that changes, for dispatchers. `GET /v1/tracking/{token}/live` is the stream for one recipient, who needs only the link. Both are server-sent events ([ADR-0012](adr/0012-changes-as-they-happen.md), [ADR-0013](adr/0013-what-a-recipient-may-see.md)).

## How long a ride takes

The streets of Ljubljana come with the program, as a file that `scripts/roads` makes from OpenStreetMap. Every ride ends at a stop, so the ways from everywhere to a stop are found once and then looked up ([ADR-0007](adr/0007-travel-times-on-streets.md)). `GET /v1/orders/{id}/estimate` says when the recipient gets the order, from the last place of the courier and all stops before, and `GET /v1/couriers/{id}/path` gives the line to draw.

Places that are not on the map get the straight line, made longer by a third.

## When something fails

| What | What happens |
| --- | --- |
| An instance dies while storing a plan | The transaction is gone, and the next round of any instance plans the orders again |
| Two instances plan the same order | The second one to store it loses, for that order only |
| Kafka is away | Positions get `503` and are sent again by the phones. Planning goes on for a minute with the places that are known |
| Redis is away | Readings wait in Kafka. After a minute nobody is planned with until it is back |
| PostgreSQL is away | The API answers `503`, and rounds fail until it is back |
| Phones are silent | After three minutes a courier loses what is not on board. If more than half of them are silent, nobody loses anything |
| A stream breaks | The browser connects again, gets `ready` and loads the board |
| A report is sent twice | The second one changes nothing |

## Phases

1. Orders, couriers, positions and the nearest courier.
2. Spatial index, road graph, travel times and arrival estimates.
3. Batched matching, routes with several stops, and the comparison of the strategies.
4. Offers, reassignment, manual override, explanations and live streams.
5. Zones and failover, observability, failure and load tests.
6. The console.
