# ADR-0011: People can overrule the plan, and the plan explains itself

Status: accepted

## Context

A dispatcher knows things that the plan does not: a door that is hard to find, a courier who is already there. Nobody trusts a plan that cannot say why, or that undoes in the next second what a person has decided.

## Decision

**The plan stores its reasons.** With each offer up to eight couriers are kept, with the cost that each would have had, split into its parts, and the rule that stood in the way. They are kept as they were at that moment, because later nobody can work them out again.

**A dispatcher sees the same for now**, for everybody on duty: when they would arrive, what it costs, and whose promise would break.

**Only what is impossible is refused.** An order that does not fit into the box, or a courier who is not on duty. A broken promise is shown and allowed.

**The version of the courier goes with the decision.** If the courier has got something else since the dispatcher looked, the answer is `changed`, and they look again.

**A reason is required.** It is stored with the name of the key, in a table that the program can only add to. A pin keeps the order with its courier until a dispatcher takes it off again. Cancelling may have a reason too. The console asks for one, but the program of a shop need not give any.

## Consequences

- The courier is not asked. Giving it back is still possible.
- The candidates take about two kilobytes for each offer.
- Names in the history are names of keys. Whoever wants to know the person gives each person a key.
