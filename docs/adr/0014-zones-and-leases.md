# ADR-0014: Zones, and leases in PostgreSQL

Status: accepted

## Context

Several instances have to share the work, and when one dies the others have to go on. Two instances that plan the same orders do no harm, because every offer is checked when it is stored ([ADR-0003](0003-plan-first-check-later.md)), but one of them works for nothing.

## Decision

**A zone is a square of three kilometers.** An order belongs to the zone of its pickup, from the beginning to the end. The database works that out, so there is no list of zones to keep.

**One instance plans a zone, by a lease of ten seconds** in the table `zone`. Each instance renews its leases at the start of each round. It looks at which instances are alive, takes no more than its part of the zones, and gives back what is too much. Nobody is the leader, and only the clock of the database counts.

**The epoch of a zone grows with every new holder**, and an offer is stored only if its zone still has the epoch that the round began with. The lease must not be over either. So an instance that was frozen for a minute cannot store what it had planned before, even if nobody else has taken its zones yet.

**Couriers belong to no zone.** A round plans with everybody who is in its zones or up to three kilometers beyond the border. So an order at the border gets the same couriers as one in the middle, and two instances can plan with the same courier. The version of the courier lets only the first one through, and the other plans the order again a second later.

**An order that has waited in vain for three minutes may go to anybody**, wherever they are. The round then plans with all couriers, and other orders of the same round may go to them too.

**When an instance is stopped**, it gives its zones back at once. When it is killed, they are free after ten seconds at most, and the next round of another instance takes them. [benchmarks.md](../benchmarks.md) has the times.

## Alternatives

- **The partitions of a Kafka topic with orders, one for each zone.** Kafka shares them out by itself. But the orders are in PostgreSQL, so a rebalance and a transaction would have to agree, and the epoch would be needed as well.
- **One instance plans and the others wait.** Simpler, and enough for one city. Then more instances do not help with more orders.
- **Couriers belong to zones too.** No conflicts at all, and couriers at the border ride past orders of their neighbours.
- **Locks in Redis.** Another place that has to be right, for something that the database can do.

## Consequences

- An instance without a zone still answers requests, judges positions and looks for couriers who are lost or behind.
- With one instance, orders at first get couriers within three kilometers of its zones only. That is far for a delivery anyway.
- Zones have the same size and not the same number of orders. A busy center can be more work than all the rest.
- If PostgreSQL is away nobody plans, with or without leases.
