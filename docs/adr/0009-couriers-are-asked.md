# ADR-0009: Couriers are asked, and the order is reserved meanwhile

Status: accepted

## Context

A courier can say no, or not look at the phone. Until the answer nobody knows who will bring the order, but the next planning round begins a second later.

## Decision

**A round makes an offer.** Its orders become `OFFERED` and are put into the route of the courier at once, so they take room and time there, and no other round sees them as free. An offer has all new orders of one courier, and the answer is for all of them.

**One question at a time.** Couriers with an open offer are left out of planning until they have answered. After 40 seconds without an answer the offer is over. An answer that comes later is refused with `offer_closed`, even if the job that closes offers has not run yet.

**Whoever does not want an order is not asked for it again for ten minutes.** The same is true if they did not answer, gave it back, were lost, fell behind, or if a dispatcher took it from them. Without this the plan would ask the same person again and again, because they are still the nearest.

## Alternatives

- **Assigning without asking.** Simpler, and right for employed couriers. `KERBLINE_OFFER_TIMEOUT` cannot switch the question off, but a phone can accept at once.
- **Asking several couriers, and the first one wins.** Faster when many say no. But several routes would have to keep room for the same order, and couriers lose what they have just accepted.
- **Reserving nothing until the answer.** Then the answer can come too late for the order, or the route has changed and the promise with it.

## Consequences

- A courier who does not answer takes nothing else for 40 seconds, and the order loses that time.
- The database refuses an order that is `OFFERED` without an open offer, and an open offer without orders.
