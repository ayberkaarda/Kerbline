# ADR-0003: Plan without locks, check when storing

Status: accepted

## Context

A planning round takes a while, and meanwhile couriers pick up, orders are cancelled and other planners work. Holding locks for so long would stop everybody.

## Decision

- **A round reads a snapshot,** in one transaction that sees one state of the database, and plans on it without any lock.
- **Each courier has a version** that changes with every change of the route or the shift. The plan names the version that it was made for.
- **Each courier is stored in a transaction of its own.** If the version is another one, this part is void. If only an order is gone, because it was cancelled or somebody else has it, the courier gets the rest.
- **What was not stored is planned again** in the next round, a second later.

A strategy sees only the snapshot, so the same snapshot leads to the same plan.

## Alternatives

- **One transaction for the whole plan.** One cancelled order would void the work for a whole city.
- **Locking couriers while planning.** A courier who reports a pickup would wait for the planner.

## Consequences

- Several planners may work at the same time. They waste time when they want the same courier, but they never do harm. A test runs four of them against couriers and cancellations.
- If a cancelled order is taken out of a plan, the rest of the route is still possible but perhaps not the best one.
