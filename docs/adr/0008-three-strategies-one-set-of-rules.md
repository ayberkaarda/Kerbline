# ADR-0008: Three strategies, one set of rules

Status: accepted

## Context

There is no best way to plan for every city and every hour. To compare strategies they have to follow the same rules and be measured in the same way.

## Decision

**One place knows the rules and the cost** (`Routing`), and strategies only search. The cost of new orders is measured in minutes on the way:

| | Weight |
| --- | --- |
| A minute more on the way | 1 |
| A minute more of waiting in front of a door | 0.5 |
| A minute that an accepted order comes later | 0.5 |
| A minute that is missing to five spare ones before the end of a promise | 2 |
| A minute after the end of a promise, if that is allowed at all | 10 |

More orders with a courier are always better than a cheaper plan with fewer.

**The strategies:**

- `nearest`: the most urgent order first, to the nearest courier who can keep the promise, at the end of the route.
- `matching`: each order at its best place in each route, and then the cheapest way to give every courier at most one of them. What is left goes through it again.
- `insertion`: first the order that would lose the most by waiting. Then a few new orders are taken out and put back in another way, again and again.

**A budget ends each round:** a number of iterations, or the time. Then the best plan so far is stored. With the same snapshot, seed and iterations the plan is the same, so a strange one can be looked at again.

**`matching` is the default.** `insertion` comes closest to the optimum in a single round with several orders, but over whole days the two are within two points of each other, and `matching` is easier to explain ([strategies.md](../strategies.md)).

## Alternatives

- **A solver such as OR-Tools or Timefold.** Good at large problems that stay. Here a round has a few new orders and half a second, and every plan has to be explained.
- **Moving orders that somebody has already accepted.** The plan would be better, but couriers would see their list change all the time. An order leaves a courier only for a reason.
- **Waiting for more orders before planning.** Better bundles, and every single order starts later.

## Consequences

- The stops of a courier keep their order, so a route can be longer than it would have to be.
- The weights are choices, not measurements.
