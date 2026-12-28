# ADR-0006: An index of our own for couriers

Status: accepted

## Context

A strategy asks for each order which couriers are near. Couriers move all the time, and their places are only in memory ([ADR-0004](0004-where-couriers-are.md)).

## Decision

**A grid with cells of 500 m.** A search begins in the cell of the shop and goes outwards, ring by ring, until nobody outside can be nearer. It gives couriers one after the other, so a strategy takes as many as it needs.

It is made anew from each snapshot. So it is never older than the plan, and nobody has to keep it up to date or repair it.

## Measured

10,000 couriers in the city and 300 searches for the nearest 8, one after the other, against PostGIS 3.7 in a container on the same machine. Both gave the same answer every time.

| | Grid | PostGIS |
| --- | --- | --- |
| Bring in all places | 2.2 ms | 93 ms |
| Median of a search | 39 µs | 659 µs |

`SpatialComparisonTest` compares the answers in every build and prints the times. They depend on the machine, but the way to the database and back is always a large part of them.

## Alternatives

- **PostGIS.** Right for places that stay, and with more to ask than who is near. Here it would need a write for every place of every courier, and a question over the network for each order. The database image has it, so a later version can use it.
- **H3 or S2.** Their cells have about the same size everywhere on the earth, which does not matter within one city.
- **Comparing with everybody.** Good enough for a hundred couriers. With thousands of them and hundreds of orders, it is most of the work of a round.

## Consequences

- The size of a cell fits a city. A search is right with any size, but slower if nearly all couriers are in one cell.
- It does not look across the 180th meridian.
