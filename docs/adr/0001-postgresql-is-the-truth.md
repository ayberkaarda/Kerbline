# ADR-0001: PostgreSQL is the truth, and refuses what is impossible

Status: accepted

## Context

An order has at most one courier, and no courier carries more than what fits. Several planners, couriers and dispatchers change the same rows at the same time, and later versions of the program will have mistakes that this one has not.

## Decision

- **Orders, assignments and routes are in PostgreSQL.** Everything in memory or in Redis can be thrown away and built again.
- **One courier for each order** is a partial unique index: at most one row of `assignment` for an order has no end.
- **Capacity** is a check on every stop. Each row of `route_stop` says how many units are on board after it, next to the capacity of the courier.
- **The whole route is checked when a transaction ends.** A deferred constraint trigger rides the route once: the load of every row has to be true, a pickup comes before its drop-off, and no order of the courier is forgotten. It locks the row of the courier first, so two transactions cannot look past each other.
- **The domain checks the same.** `Route` cannot be created for a route that nobody can ride, so a mistake is found long before the database refuses it.

Every change locks in the same order: first the courier, then orders by number.

## Alternatives

- **Only the sum of all orders of a courier as a limit.** Easy to check in one row, but wrong: somebody who brings four units, comes back and takes four others never carries eight.
- **`SERIALIZABLE` transactions and rules in the program alone.** They keep planners apart, but nothing stops a wrong program or a repair by hand.

## Consequences

- A trigger rides the route again for each changed row. Routes have few stops, so this costs little.
- An operator who repairs data by hand gets the same errors.
