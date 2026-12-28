# Comparing the strategies

**These are invented days. They compare the strategies with each other and do not predict how a real city would do.**

## Ten days in Ljubljana

`simulator` invents shops, homes, orders with peaks at lunch and dinner, kitchens that are late for 15 % of the orders, couriers with shifts on bikes, scooters and cars, traffic that the planner does not know, phones without a signal, and couriers who do not want one of twenty orders. The same seed is the same day, so all strategies get the same ten days with 30 couriers on each. At any time a third to two thirds of them are at work.

| Orders a day | Strategy | In time | Late ones, minutes | Not delivered | Moved | Kilometers for an order | Waiting for an order, minutes | Planning p50 / p99 / longest, ms |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 200 | nearest | 96.4 % | 2.9 | 0 | 114 | 4.25 | 4.2 | 1.4 / 21.4 / 113 |
| 200 | matching | 97.3 % | 1.6 | 0 | 59 | 3.55 | 1.9 | 1.6 / 13.9 / 36 |
| 200 | insertion | 97.0 % | 1.7 | 0 | 50 | 3.53 | 2.0 | 1.5 / 6.6 / 20 |
| 200 | matching, nobody helps | 94.3 % | 2.4 | 0 | 0 | 3.54 | 1.9 | 0.9 / 3.2 / 10 |
| 300 | nearest | 89.3 % | 13.2 | 14 | 1710 | 4.47 | 2.6 | 1.3 / 17.4 / 155 |
| 300 | matching | 94.5 % | 3.9 | 0 | 177 | 3.50 | 1.3 | 1.5 / 6.8 / 12 |
| 300 | insertion | 92.5 % | 4.4 | 0 | 349 | 3.51 | 1.4 | 1.8 / 8.0 / 23 |
| 300 | matching, nobody helps | 89.2 % | 3.6 | 0 | 0 | 3.51 | 1.5 | 1.5 / 5.2 / 12 |
| 400 | nearest | 72.3 % | 23.5 | 257 | 11648 | 4.56 | 1.8 | 3.9 / 22.9 / 181 |
| 400 | matching | 85.0 % | 12.2 | 100 | 2402 | 3.50 | 1.1 | 2.4 / 13.7 / 28 |
| 400 | insertion | 84.1 % | 12.0 | 107 | 2627 | 3.50 | 1.1 | 2.8 / 24.5 / 43 |
| 400 | matching, nobody helps | 75.4 % | 8.7 | 105 | 0 | 3.52 | 1.2 | 2.0 / 14.7 / 21 |

A delivery counts when the courier is at the door, as in the plan: the two minutes there come after it. "Late ones, minutes" is how late the late orders were on average. "Not delivered" is the sum of all ten days, out of 2,000, 3,000 and 4,000 orders: mostly those that nobody could finish before the end of the shift. "Moved" is how often an order was taken from a courier who had fallen behind, because somebody else could still keep the promise ([ADR-0010](adr/0010-when-an-order-changes-hands.md)); one order can be moved more than once. In the rows with "nobody helps" that never happens.

**What it says:**

- Putting an order into a route instead of behind it saves a fifth of the way, and brings more orders in time.
- Moving orders away from couriers who have fallen behind brings three to ten of a hundred orders more in time. With 300 orders and more, the ones that are still late are later than before: the easy ones were saved, and the hard ones remain.
- `matching` and `insertion` are within two points of each other. That is no difference: other bicycle lanes on 44 of 24,450 streets moved single rows by up to four points. Most rounds have one or two new orders, and then both find the same.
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
