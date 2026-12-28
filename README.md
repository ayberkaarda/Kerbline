<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Kerbline" width="340">
</picture>

**A dispatch engine that gives delivery orders to moving couriers, keeps the times that recipients were promised, and can say for every order why this courier got it.**

English | [Türkçe](README.tr.md)

[![CI](https://github.com/ayberkaarda/Kerbline/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Kerbline/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/live.png" alt="Live operations in the Kerbline console: a map of Ljubljana with sixteen couriers, the route of courier K-10 with four stops, two orders without a courier and four promises at risk" width="900">

</div>

> **Pre-release.** All six phases are done and covered by integration, failure, load and browser tests. There is no tagged release yet. See [Project status](#project-status).

**The problem.** Orders arrive all the time, couriers move, some say no, and some lose their signal. A plan is old as soon as it is made. Kerbline plans again every second, stores only what still fits, and never gives an order to two couriers, however many instances run.

**Worth a look:**

- **Plan first, check later.** A round plans on a snapshot without locks. When it stores the plan, it drops only the parts whose courier has changed meanwhile ([ADR-0003](docs/adr/0003-plan-first-check-later.md)).
- **Every assignment has a reason.** With each offer the engine keeps the couriers that it compared, what each would have cost, and the rule that stood in the way ([ADR-0011](docs/adr/0011-people-can-overrule-the-plan.md)).
- **An instance dies, and no order is stuck.** Instances share the city by leases. In twelve kills, an order in the zone of the dead one had an offer after 10.6 seconds in the median and 22.4 at worst ([ADR-0014](docs/adr/0014-zones-and-leases.md)).
- **A courier index of our own.** The 10 nearest of 10,000 moving couriers in 23 microseconds, compared with PostGIS ([ADR-0006](docs/adr/0006-an-index-of-our-own.md)).
- **Real streets.** Travel times come from the road network of Ljubljana, which ships with the program ([ADR-0007](docs/adr/0007-travel-times-on-streets.md)).
- **Three strategies on the same ten days.** Planning whole routes brought 94.5 % of the orders in time, the nearest courier 89.3 %. For small cases there is a comparison with the exact optimum ([docs/strategies.md](docs/strategies.md)).
- **Phones are not trusted.** Positions that come late, twice, in the wrong order or from the other end of the city are recognized ([ADR-0004](docs/adr/0004-where-couriers-are.md)).

## Demo

<img src="docs/images/demo.webp" alt="Recording of the console: couriers move on the map, an order is opened with the cost of each courier, and a dispatcher gives it to another courier with a reason and a confirm step" width="900">

The recording shows the real console against a running stack with the simulated city. A dispatcher opens an order, sees what each courier would cost, and gives it to somebody else.

## Features

- **Orders** with a pickup, a drop-off, a ready time, a promised window and a size. **Couriers** with shifts, a vehicle, a capacity and a live position.
- **Batching.** One route holds several orders if no promise breaks.
- **Offers** that a courier accepts, rejects or lets expire.
- **Reassignment** when a courier is silent, falls behind, gives an order back or ends the shift.
- **Arrival times** that change as couriers move, and a warning when a promise is at risk.
- **Manual override.** Assign, unassign, pin, unpin and cancel. The console always asks for a reason and a confirmation.
- **Live streams** for dispatchers and for recipients (server-sent events). A recipient sees the courier only while the order is on the way ([ADR-0013](docs/adr/0013-what-a-recipient-may-see.md)).
- **API keys** with roles for reading, shops, couriers, dispatchers and administration. Only hashes are stored.
- **A city simulator** with a fixed seed: rushes at noon, late kitchens, traffic, rejections and lost signals.
- **Web console** for desktop and phone, with a map that asks no other host for anything.

Non-goals: payments, courier payroll, learned arrival times and native apps.

## Architecture

```mermaid
flowchart LR
  UI["Web console<br/>React + TypeScript"]
  SHOP["Shops"]
  PHONE["Phones of couriers"]
  subgraph Service["Kerbline (Spring Boot, any number of instances)"]
    API["HTTP API and live streams"]
    JUDGE["Judges positions"]
    INDEX["Couriers in memory<br/>grid index"]
    PLAN["Planner<br/>one round per second<br/>for the zones it holds"]
  end
  K[("Kafka<br/>positions")]
  R[("Redis<br/>last places, news")]
  PG[("PostgreSQL<br/>orders, routes, offers,<br/>leases, history")]
  OBS["Prometheus / Tempo / Grafana"]

  UI -- "board, stream, overrides" --> API
  SHOP -- orders --> API
  PHONE -- "positions, answers" --> API
  API --> K --> JUDGE --> R --> INDEX --> PLAN
  API <--> PG
  PLAN -- "snapshot, then offers" --> PG
  Service -.-> OBS
```

**Critical path: the world changes while a round plans**

```mermaid
sequenceDiagram
  participant P as Planner
  participant DB as PostgreSQL
  participant D as Dispatcher
  P->>DB: renew leases, read orders and couriers with their versions
  Note over P: plans for half a second at most, without locks
  D->>DB: gives an order to K-07, whose version grows
  P->>DB: offer to K-07: other version, dropped
  P->>DB: offer to K-10: same version and same lease, stored
  Note over P: the dropped order is planned again in the next round
```

States, failure cases and the data flow are in [docs/architecture.md](docs/architecture.md), the reasons are in [docs/adr/](docs/adr/).

## Guarantees

| Promise | Holds because |
|---|---|
| An order has at most one courier | The domain refuses anything else, and so do a unique index and triggers in the database. A test lets planners, answers and cancellations race ([ADR-0001](docs/adr/0001-postgresql-is-the-truth.md)) |
| No courier carries more than what fits, and every pickup comes before its drop-off | The database checks each route when it is stored. Property tests check every route that a strategy makes |
| A new order never breaks the promise of an accepted one | The same rules hold for all strategies ([ADR-0008](docs/adr/0008-three-strategies-one-set-of-rules.md)). Only a dispatcher may break a promise, after a warning |
| Nobody is planned with a place that is older than a minute | Older readings do not count ([ADR-0004](docs/adr/0004-where-couriers-are.md)) |
| A frozen instance cannot store an old plan | Each lease has an epoch that is checked in the same transaction ([ADR-0014](docs/adr/0014-zones-and-leases.md)) |
| An override that is not based on the current plan is refused | It carries the version of the courier that the dispatcher saw |

## Screenshots

Taken from the running stack with its simulated city in a headless browser. All orders and couriers are invented.

### Why this courier

The cost of each courier in parts, and what stood in the way of the others.

![Order 4254, offered to K-10: its route on the map, a table with the cost of each courier, and couriers that are out because a promise would break](docs/images/order.png)

### Override

An override needs a reason.

![Dialog to give order 4251 to another courier, with arrival times, costs and a reason](docs/images/override.png)

If it breaks a promise, the console says so before anything is stored.

![Warning before the confirmation: K-08 would arrive four minutes after the promise ends](docs/images/promise.png)

### Phone

<p>
  <img src="docs/images/live-phone.png" alt="Live operations on a phone" width="260">
  <img src="docs/images/order-phone.png" alt="An order and its costs on a phone" width="260">
  <img src="docs/images/override-phone.png" alt="An override on a phone" width="260">
</p>

## Modules

| Module | Contents |
|---|---|
| `domain` | Orders, routes and the judgement of positions. It depends on the JDK only |
| `geo` | Grid index, road graph and travel times. JDK only |
| `planning` | The three strategies and the rules that all of them keep to. No framework |
| `server` | API, positions, planning rounds, offers, zones and streams |
| `simulator` | Invented days for the comparison, the living city of the demo, and the load test |
| `web` | The console. Its API types are generated from [docs/openapi.json](docs/openapi.json), which a test keeps current |

## Tech stack

| Area | Choice |
|---|---|
| Language | Java 25, TypeScript |
| Service | Spring Boot 4.2, Spring Security, explicit SQL with `JdbcClient` |
| Data | PostgreSQL 18, Flyway, Kafka 4.4, Redis 8. PostGIS only for the comparison |
| Live | Server-sent events ([why](docs/adr/0012-changes-as-they-happen.md)) |
| Console | React 19, Vite, TanStack Query, plain CSS, canvas map |
| Observability | Micrometer, OpenTelemetry, Grafana |
| Tests | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright |

## Quick start

**Requirements:** Docker with Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Kerbline.git
cd Kerbline
docker compose up --build --wait
```

Open http://localhost:3000 and choose "Open the sample city". Sixteen simulated couriers and their orders start to move within a minute. The API is on http://localhost:8080, and its documentation on http://localhost:8080/docs.

Send an order of your own (Linux or Git Bash):

```sh
KEY="Authorization: Bearer demo-admin-key-change-me-0123456789"
JSON="Content-Type: application/json"
at() { date -u -d "$1" +%Y-%m-%dT%H:%M:%SZ; }

curl localhost:8080/v1/orders -H "$KEY" -H "$JSON" -d "{
  \"reference\": \"first-order\", \"size\": 1,
  \"pickup\":  {\"name\": \"Copper Ladle\", \"latitude\": 46.0510, \"longitude\": 14.5060},
  \"dropoff\": {\"name\": \"9 Cinder Row\", \"latitude\": 46.0560, \"longitude\": 14.5100},
  \"readyAt\": \"$(at now)\", \"dueFrom\": \"$(at now)\", \"dueUntil\": \"$(at '+45 minutes')\"}"
```

A second later it has an offer. Put the `id` from the answer into this address to see who was compared:

```sh
curl localhost:8080/v1/orders/$ID/history -H "$KEY"
```

```json
{"assignments": [{"courierId": "K-08", "madeBy": "matching", "candidates": [
  {"courierId": "K-08", "chosen": true,  "cost": {"riding": 10.7, "waiting": -9.1, "delay": 5.6, "tight": 0.0, "late": 0.0, "total": 8.9}},
  {"courierId": "K-11", "chosen": false, "cost": {"riding": 12.3, "waiting": -10.1, "delay": 6.2, "tight": 0.0, "late": 0.0, "total": 10.3}}]}]}
```

(Shortened. The numbers depend on the moment.)

| Setting | Meaning |
|---|---|
| `KERBLINE_PORT`, `KERBLINE_WEB_PORT`, `KERBLINE_GRAFANA_PORT` | Ports on the host: 8080, 3000 and 3001 |
| `docker compose --profile two up --build --wait` | Adds a second instance, which shares the zones |
| `docker compose stop city` | Stops the simulated city |
| `docker compose down -v` | Stops everything and deletes the data |

## Observability

```sh
KERBLINE_TELEMETRY=true docker compose --profile observability up --build --wait
```

Grafana on http://localhost:3001 has a dashboard named Kerbline: promises kept, the oldest order without a courier, couriers without a signal, planning rounds, zones that changed hands, and the delay of positions.

<img src="docs/images/grafana.png" alt="Grafana dashboard of Kerbline with the simulated city" width="900">

## Benchmarks

One desktop computer (AMD Ryzen 5 7600) ran the server, its databases and the load at the same time.

| Measurement | Result |
|---|---:|
| Positions judged by one instance, 4 senders | 45,955/s, visible after 10.5 ms (p50), 20.9 ms (p99) |
| Positions judged by one instance, 16 senders | 114,892/s, visible after 81.3 ms (p50), 221.4 ms (p99) |
| The 10 nearest of 10,000 couriers | 23 µs (p50), at most 67 µs (p99) |
| From killing an instance until its zone has an offer again | 10.6 s (median of 12), 22.4 s (longest) |

Positions came in batches of 100 for twelve seconds. Method, all rows and what the numbers do not say: [docs/benchmarks.md](docs/benchmarks.md).

The strategies on ten simulated days with 300 orders each and 30 couriers:

| Strategy | In time | Kilometers for an order |
|---|---:|---:|
| Nearest courier | 89.3 % | 4.47 |
| Batched matching (default) | 94.5 % | 3.50 |
| Insertion with local search | 93.3 % | 3.51 |

These days are invented. They compare the strategies with each other and do not predict how a real city would do: [docs/strategies.md](docs/strategies.md).

## Running tests

```sh
./gradlew build                        # formatting, static analysis, all tests; needs Docker
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # console
docker compose stop city               # the browser tests need a quiet stack
pnpm e2e                               # console against the running stack
```

`scripts/smoke.sh` checks a running stack from the outside. `scripts/failure/` kills an instance and stops Redis, Kafka and PostgreSQL.

## CI

Every pull request has to pass these jobs:

| Job | Checks |
|---|---|
| `build` | Error Prone with warnings as errors, formatting, unit, property and integration tests against real PostgreSQL, Kafka and Redis |
| `web` | Types, lint, formatting, component tests, production build |
| `stack` | The Compose stack with two instances from the outside: smoke test, one instance is killed, browser tests on desktop and phone with accessibility checks, the simulated city |
| `dependencies` | Known vulnerabilities in the locked dependencies of both builds |

## Security notes

- The keys and passwords in `docker-compose.yml` are examples. Do not use them anywhere else.
- The console of the demo stack hands out the example key. Set `KERBLINE_SAMPLE_KEY` to an empty value to stop that.
- A key for shops is good for the orders of all shops. It belongs to the system of the operator and not to a single shop.
- Positions are personal data. Raw readings are deleted after a day, and a recipient sees a courier only while the own order is on the way.
- The service runs with a database role that cannot change the tables. Migrations run in a process of their own with another role.
- Compose publishes the ports only on the loopback address. Health and metrics are on a separate port that is not published. Put TLS in front of the service, because keys travel in a header.

## Project status

| Phase | Scope | Status |
|---|---|---|
| 1 | Orders, couriers, positions, nearest courier | Done |
| 2 | Spatial index, road graph, travel times, arrival times | Done |
| 3 | Batched matching, routes with several stops, comparison of strategies | Done |
| 4 | Offers, reassignment, manual override, explanations, live streams | Done |
| 5 | Zones and failover, observability, failure and load tests | Done |
| 6 | Web console | Done |

### Known limitations

- Travel times know the streets and not the traffic of the moment.
- Only the streets of Ljubljana are included. Elsewhere the engine uses the straight line, made longer by a third. Another city needs a new road file and a new map for the console.
- After an instance dies, its zones wait for up to ten seconds, the length of a lease.
- Zones have the same size, not the same number of orders. A busy center can be more work than all the rest.
- The console draws the ways of all couriers only while there are few of them. After that it draws the chosen one.
- The history names a key, not a person. Give each dispatcher a key of their own.

## Project structure

```
domain/       orders, routes, positions
geo/          index of couriers, streets, travel times
planning/     strategies and rules
server/       the service, its migrations and tests
simulator/    comparison, sample city, load test
web/          the console
deploy/       Grafana dashboard
scripts/      smoke test, failure tests, tools for the maps
docs/         architecture, strategies, benchmarks, decisions
```

## Documentation

| Document | Contents |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parts, states, planning rounds and what happens when something fails |
| [docs/strategies.md](docs/strategies.md) | The strategies on simulated days and against the exact optimum |
| [docs/benchmarks.md](docs/benchmarks.md) | Failover, outages, load and lookups, with the commands |
| [docs/adr/](docs/adr/) | Decision records |

## Contributing

Issues and pull requests are welcome. Run the tests above first. A change of the API also needs a new `docs/openapi.json` and `pnpm api` in `web`; a test says when it is missing. Migrations that are on `main` are never edited.

## License

The code is released under the [MIT License](LICENSE). The road file in `geo/src/main/resources/maps` and the map in `web/src/map/ljubljana.map.json` are made from [OpenStreetMap](https://www.openstreetmap.org/copyright) data, © OpenStreetMap contributors, and are available under the [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/).
