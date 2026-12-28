# ADR-0002: One program, with planning outside of the framework

Status: accepted

## Context

Planning, the API and the positions share the same couriers. Planning is also the part that has to be tried with thousands of invented days.

## Decision

- **One program** that runs as often as needed. All instances do everything.
- **`domain` and `planning` need only the JDK.** Orders, routes, travel times and strategies know neither Spring nor a database, so the comparison of strategies runs the same code as production.
- **`server`** has the packages `orders`, `positions` and `dispatch`, which must not depend on each other in a circle. A test checks that.

## Alternatives

- **A service of its own for planning.** It would need a copy of all orders and routes, and its plans would be older when they arrive. Nothing here needs that yet.
