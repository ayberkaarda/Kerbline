# ADR-0013: What a recipient may see

Status: accepted

## Context

Recipients want to know when the bell rings. They have no account. The place of a courier is personal data.

## Decision

**A link with a signature.** `GET /v1/orders/{id}/tracking` gives the shop a token: the number of the order and 128 bits of an HMAC. Nothing is stored for it, and nobody can work out the link of a neighbour. All instances need the same `KERBLINE_TRACKING_SECRET`.

**Only what they need:** the shop, the promise, the arrival to the minute, and the state. The place of the courier only while the order is on board, and no place from before the pickup, so nobody can follow a person through the city. No name or ID of the courier, no other stops, and not that somebody was asked and said no.

**It ends.** Two hours after the delivery the answer is `410`, and a page that is still open hears nothing more.

## Consequences

- Whoever has the link can look. It belongs into a message to the recipient and nowhere else.
- A single link cannot be taken back. A new secret takes back all of them.
- While the courier brings something to somebody else first, the recipient sees that as a detour on the map.
