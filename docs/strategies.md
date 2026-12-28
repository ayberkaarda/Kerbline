# Comparing the strategies

**These are invented days. They compare the strategies with each other and do not predict how a real city would do.**

## Ten days in Ljubljana

`simulator` invents shops, homes, orders with peaks at lunch and dinner, kitchens that are late for 15 % of the orders, couriers with shifts on bikes, scooters and cars, traffic that the planner does not know, phones without a signal, and couriers who do not want one of twenty orders. The same seed is the same day, so all strategies get the same ten days with 30 couriers on each. At any time a third to two thirds of them are at work.

| Orders a day | Strategy | In time | Late ones, minutes | Not delivered | Moved | Kilometers for an order | Waiting for an order, minutes | Planning p50 / p99 / longest, ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 200 | nearest | 95.3 % | 3.3 | 0 | 223 | 4.30 | 4.0 | 1.4 / 19.3 / 91 |
| 200 | matching | 97.4 % | 1.4 | 0 | 52 | 3.58 | 1.9 | 2.1 / 9.9 / 37 |
| 200 | insertion | 97.0 % | 1.8 | 0 | 69 | 3.56 | 1.9 | 1.4 / 5.5 / 10 |
| 200 | matching, nobody helps | 94.1 % | 2.5 | 0 | 0 | 3.57 | 1.9 | 0.9 / 2.9 / 4 |
| 300 | nearest | 88.4 % | 12.6 | 26 | 1884 | 4.52 | 2.6 | 1.4 / 15.7 / 83 |
| 300 | matching | 92.7 % | 5.0 | 4 | 445 | 3.53 | 1.4 | 1.6 / 5.9 / 9 |
| 300 | insertion | 93.3 % | 5.3 | 2 | 413 | 3.51 | 1.4 | 1.5 / 7.3 / 22 |
| 300 | matching, nobody helps | 88.4 % | 3.8 | 2 | 0 | 3.53 | 1.5 | 1.3 / 4.7 / 7 |
| 400 | nearest | 75.4 % | 22.3 | 235 | 10652 | 4.55 | 1.8 | 2.6 / 16.3 / 68 |
| 400 | matching | 84.7 % | 10.8 | 83 | 2663 | 3.55 | 1.1 | 2.2 / 15.9 / 25 |
| 400 | insertion | 84.6 % | 11.7 | 97 | 3115 | 3.54 | 1.1 | 2.4 / 27.5 / 49 |
| 400 | matching, nobody helps | 79.4 % | 8.6 | 75 | 0 | 3.55 | 1.2 | 1.9 / 16.3 / 25 |

"Late ones, minutes" is how late the late orders were on average. "Not delivered" is the sum of all ten days, out of 2,000, 3,000 and 4,000 orders: mostly those that nobody could finish before the end of the shift. "Moved" is how often an order went to somebody else because its courier had fallen behind ([ADR-0010](adr/0010-when-an-order-changes-hands.md)); one order can be moved more than once. In the rows with "nobody helps" that never happens.

**What it says:**

- Putting an order into a route instead of behind it saves a fifth of the way, and brings more orders in time.
- Moving orders away from couriers who have fallen behind brings three to five of a hundred orders more in time. With 300 orders and more, the ones that are still late are later than before: the easy ones were saved, and the hard ones remain.
- `matching` and `insertion` are within a point of each other. Most rounds have one or two new orders, and then both find the same.
- With 400 orders there are not enough couriers, and no strategy can change that.

Every row ran in a process of its own next to two others, with four days at a time, on an AMD Ryzen 5 7600 with six cores and 32 GB of memory. Planning times depend on that, the other columns do not.

```bash
./gradlew :simulator:installDist
simulator/build/install/simulator/bin/simulator 10 30 200 300 400   # days, couriers, orders a day
```

## The exact optimum

For very few orders every possible route can be tried. 150 invented snapshots with three couriers, who may have an order already, and four new orders:

| Strategy | As many orders as the optimum | The optimum itself | Cost above the optimum |
| --- | --- | --- | --- |
| nearest | 106 of 150 | 3 | 38.4 % |
| matching | 143 of 150 | 25 | 36.4 % |
| insertion | 149 of 150 | 122 | 1.4 % |

The last column counts only snapshots with as many orders as the optimum. The snapshots are made to be hard, with little time and small vehicles. `OptimumTest` does this in every build.

## A single round with many orders

60 invented snapshots with 20 new orders and 8 couriers each, so 1,200 orders and far too few couriers:

| Strategy | Orders without a courier |
| --- | --- |
| nearest | 507 |
| matching | 243 |
| insertion | 140 |

So `insertion` is worth a try where many orders come at once: `KERBLINE_STRATEGY=insertion`.
