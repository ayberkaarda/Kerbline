# ADR-0010: When an order changes hands

Status: accepted

## Context

Couriers get a flat tyre, ride into a tunnel or stand in traffic. If orders never change hands, promises are broken that somebody else could keep. If they change hands whenever a new plan is a little better, couriers cannot trust their list.

## Decision

An order leaves its courier only for one of these reasons:

| Reason | When |
| --- | --- |
| `REJECTED`, `EXPIRED` | The answer was no, or there was none |
| `GIVEN_BACK` | The courier cannot do it after all |
| `COURIER_LOST` | No position for three minutes |
| `FELL_BEHIND` | It would come more than two minutes too late, **and** somebody else can still bring it in time |
| `SHIFT_ENDED` | The courier went home, or the shift was over for three minutes and nobody has heard that |
| `UNASSIGNED` | A dispatcher said so |

**Never on board.** What is on board stays where it is, even if the phone is silent. Only the person who carries it can deliver it.

**Never pinned**, except by the courier or a dispatcher, and when the shift is over.

**Silence of many is not their fault.** If more than half of the couriers on duty are silent, or this instance could not read from Redis in the last 30 seconds, nobody loses anything for being lost.

The order goes back to the ones without a courier, and the next round plans it like any other. In the simulator, helping those who have fallen behind brings three to ten of a hundred orders more in time ([strategies.md](../strategies.md)).

## Alternatives

- **Planning everything anew in each round.** Better on paper, and the list of a courier changes all the time.
- **Moving an order directly to the new courier.** They might say no, and then the order needs the way back anyway.

## Consequences

- Between two couriers an order belongs to nobody for about a second.
- Each instance looks at the whole city, whatever its zones are. Two of them can find the same order, and the version of the courier lets only one of them act.
