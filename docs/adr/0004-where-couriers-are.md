# ADR-0004: Where couriers are

Status: accepted

## Context

Every phone sends its place every few seconds. The network delays, repeats and swaps the messages, and a receiver between houses jumps across the city. All instances need the newest place at once. Where somebody was all day is personal, and hardly anybody needs it.

## Decision

- **The API writes readings to Kafka** and answers when they are safe there. The key is the courier, so the readings of a courier stay in order, and a peak waits in Kafka and not in the database.
- **One consumer judges each reading** and remembers the last believed one of each courier in Redis:

  | Verdict | When |
  | --- | --- |
  | duplicate, out of order | not newer than the last one |
  | too old | older than 60 s when it arrived |
  | from the future | more than 10 s ahead of the server |
  | impossible | faster than 45 m/s since the last one, with 150 m for the noise |

- **Three impossible readings that agree with each other are believed,** because then the one before them was the wrong one.
- **Redis tells all instances,** which keep the places in memory. News that nobody heard are not repeated, so each instance also reads everything again every ten seconds, and when it starts.
- **A place counts for 60 s.** Whoever was not heard of for longer gets no new orders and keeps the ones they have.
- **Nobody stores a trace.** Redis forgets a courier after ten minutes, Kafka deletes readings after 24 hours (`KERBLINE_KEEP_POSITIONS`), and PostgreSQL never sees a place of a courier.

## Alternatives

- **Every reading into PostgreSQL.** Thousands of writes per second for data that is worthless after a minute, and a trace that somebody has to protect.
- **Each instance reads Kafka and judges on its own.** After a restart one of them would believe another reading than the others.
- **No Redis, only the memory of the instances.** After a restart nobody would have a place until all phones have sent again.

## Consequences

- When another instance takes over some couriers, one that hangs can overwrite a place in Redis with an older one. The next reading a few seconds later puts that right.
- Without Redis no new place arrives, and after 60 s nobody is planned with. The readings wait in Kafka.
- Kafka deletes whole segments of up to an hour, so a reading can stay for up to an hour longer than the setting says.
