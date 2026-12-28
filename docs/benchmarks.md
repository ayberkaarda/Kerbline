# Measurements

What happens when parts of the system stop, and how many positions one instance takes. How well couriers are planned is in [strategies.md](strategies.md).

Everything ran on one desktop computer: AMD Ryzen 5 7600 (12 threads), Docker with 15 GB of memory, on Windows 11. The server, Kafka (one broker), Redis, PostgreSQL and the program that sends the load shared these 12 threads. Read the numbers as an order of size. A real installation has a network between its parts and more than one copy of each.

## An instance dies

[`scripts/failure/instance.sh`](../scripts/failure/instance.sh) kills one of two instances with `docker kill`, so it cannot say goodbye. Then an order comes in for one of its zones, with a courier nearby, and the clock runs from the kill until that order is offered to the courier.

Twelve kills, in seconds: 9.8, 9.8, 10.0, 10.2, 10.3, 10.6, 10.6, 10.7, 10.9, 11.4, 11.5 and 22.4. **No order was stuck, and the median is 10.6 seconds.**

Most of this is the lease of a zone, which is 10 seconds (`kerbline.zones.lease`). A shorter one is faster, but then a long pause of a healthy instance costs it its zones. The one slow case was not examined further. An instance that is stopped in the usual way gives its zones back at once.

An instance that only seemed dead and wakes up later cannot do harm: each change is checked against the epoch of the lease in the same transaction. See [ADR 14](adr/0014-zones-and-leases.md).

## Redis, Kafka or PostgreSQL stops

[`scripts/failure/dependencies.sh`](../scripts/failure/dependencies.sh) stops them one after the other.

| Stopped    | What still works                                                | What does not                                             | Works again after the start |
| ---------- | --------------------------------------------------------------- | --------------------------------------------------------- | --------------------------: |
| Redis      | Orders get couriers. Positions are taken (202) and wait in Kafka | New positions are not seen                                |                         1 s |
| Kafka      | Orders get couriers                                             | Phones get 503 for positions and send them again          |                         3 s |
| PostgreSQL | Nothing that matters                                            | The API answers 503                                       |                        10 s |

Nobody had to restart the server. The times are from one run.

## Positions

10,000 couriers move through the city and send batches of 100 positions to one instance, each sender as fast as it gets answers. Each run took 12 seconds. "Judged and visible" counts until the last position has gone through Kafka, was compared with the one before, and is stored. The delay is measured on separate couriers: from sending a position until the API shows it.

| Senders | Judged and visible | Request p50 | Request p99 | Delay p50 | Delay p99 |
| ------: | -----------------: | ----------: | ----------: | --------: | --------: |
|       1 |            9,190/s |      9.3 ms |     23.6 ms |   13.7 ms |   39.1 ms |
|       2 |           22,015/s |      8.6 ms |     17.0 ms |    9.8 ms |   26.2 ms |
|       4 |           45,955/s |      8.4 ms |     13.7 ms |   10.5 ms |   20.9 ms |
|       8 |           81,766/s |      9.3 ms |     16.7 ms |   17.6 ms |   42.0 ms |
|      16 |          114,892/s |     11.7 ms |     48.9 ms |   81.3 ms |  221.4 ms |

- All 3.4 million positions were believed, as the server counts them (`kerbline_positions_total`). The tool itself only sees that they were taken. Positions that are dropped would be less work, so the tool only makes moves that are possible.
- The delay is measured one position after the other. While one is stuck, the tool sends no other, so a short stall counts once, and the p99 of phones that go on sending would be higher.
- With 16 senders the delay grows: the instance is close to what it can do here. The first line includes the time in which the server had just started.
- 10,000 couriers who send every 5 seconds are 2,000 positions a second. Real phones send one position in a request, not 100, and that costs more per position. This was not measured.
- The runs are short. They say nothing about hours of load.

## Who is near

The [index of couriers](adr/0006-an-index-of-our-own.md) in memory, with 10,000 couriers of whom one moves before each question. The 10 nearest take 23 microseconds (p50), and 53 to 67 microseconds at p99, over five runs with 150,000 questions each.

## Try it

```bash
docker compose --profile two up -d --build --wait server server-2
scripts/failure/instance.sh
scripts/failure/dependencies.sh

docker compose stop server-2
./gradlew :simulator:installDist
java -cp "simulator/build/install/simulator/lib/*" dev.kerbline.simulator.Load 12 16 10000
```

The last three numbers are seconds, senders and couriers. `KERBLINE_API` is the address of the server if it is not `http://localhost:8080`.
