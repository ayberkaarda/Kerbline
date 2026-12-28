# ADR-0007: Travel times on streets

Status: accepted

## Context

A river, a railway or a one-way street makes a neighbour far away. A plan that measures straight lines promises what nobody can keep. A planning round asks for thousands of rides.

## Decision

- **Travel times are behind an interface** (`TravelTimes`), with two implementations: the streets, and the straight line made longer by a third.
- **The streets are a file in the repository,** 12,193 junctions and 16,139 roads of Ljubljana from OpenStreetMap. A script makes it, so everybody can check it or take another city.
- **Each vehicle has a network of its own,** with one-way streets, bicycle paths and speeds with lights and corners in them. Only junctions that can all reach each other belong to it, so nobody is sent into a street without an exit.
- **Every ride ends at a stop, and stops stay where they are.** The first question about a stop runs Dijkstra's algorithm once from the stop outwards, against the direction of the streets. After that the time from anywhere to this stop is a lookup.
- **A\* finds a single way** with the line to draw. A test compares it with the lookup for 900 random rides.

## Measured

Median on the streets of Ljubljana:

| | |
| --- | --- |
| A ride to a new stop | 0.7 ms |
| A ride to a stop that is known | 3 µs |
| One way with A\* | 0.5 ms |

## Alternatives

- **A\* for every ride.** An order that is compared with twenty couriers needs forty or more rides, so the lookup wins from the second one on.
- **Contraction hierarchies.** Faster for a country. For one city they are much more code for a millisecond.
- **OSRM or Valhalla.** Better maps and turn restrictions, but one more service that has to run, and to be up, for every plan.

## Consequences

- Each remembered stop needs about 100 KB, so a thousand of them need 100 MB. `kerbline.planning.stops` sets the limit.
- Speeds are guesses for each class of street. There is no traffic, and turn restrictions are not in the file.
- Whoever shows a way has to show where the map is from. The API sends the text along.
