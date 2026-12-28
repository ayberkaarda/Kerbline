# ADR-0005: When nobody can keep a promise

Status: accepted

## Context

Sometimes no courier can bring an order in time. If a strategy only makes plans that keep all promises, such an order would wait forever.

## Decision

- **For three minutes the order waits** for somebody who can keep the promise. A courier may come on duty or become free.
- **After that it may be late,** and goes to the courier with whom it is the least late.
- **It never makes another order late.** Only its own promise is given up.
- **Orders that are ready later than in 30 minutes are not planned yet,** so the three minutes begin when planning does.

## Alternatives

- **Take the least late courier at once.** The order would be late although somebody becomes free a minute later.
- **Ask a dispatcher.** They can always step in, but an order must not be stuck at night because nobody looks.
