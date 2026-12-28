# Comparing the strategies

**These are invented days. They compare the strategies with each other and do not predict how a real city would do.**

## Ten days in Ljubljana

`simulator` invents shops, homes, orders with peaks at lunch and dinner, kitchens that are late for 15 % of the orders, couriers with shifts on bikes, scooters and cars, traffic that the planner does not know, and phones without a signal. The same seed is the same day, so all strategies get the same ten days with 30 couriers on each. At any time a third to two thirds of them are at work.

| Orders a day | Strategy | In time | Late ones, minutes | Not delivered | Kilometers for an order | Waiting for an order, minutes | Planning p50 / p99 / longest, ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 200 | nearest | 90.5 % | 3.2 | 0 | 4.33 | 4.1 | 1.4 / 24.0 / 57 |
| 200 | matching | 94.4 % | 2.5 | 0 | 3.56 | 1.9 | 2.0 / 9.9 / 25 |
| 200 | insertion | 93.5 % | 2.6 | 0 | 3.55 | 2.0 | 1.6 / 6.6 / 13 |
| 300 | nearest | 80.7 % | 7.3 | 18 | 4.48 | 2.6 | 1.5 / 19.1 / 77 |
| 300 | matching | 90.2 % | 3.8 | 0 | 3.48 | 1.5 | 2.0 / 9.6 / 18 |
| 300 | insertion | 88.1 % | 4.0 | 2 | 3.50 | 1.5 | 1.8 / 8.2 / 24 |
| 400 | nearest | 60.2 % | 12.2 | 233 | 4.48 | 1.9 | 4.0 / 24.0 / 67 |
| 400 | matching | 79.0 % | 8.5 | 77 | 3.51 | 1.1 | 2.3 / 17.2 / 26 |
| 400 | insertion | 78.5 % | 8.8 | 87 | 3.53 | 1.1 | 2.5 / 18.9 / 31 |

"Late ones, minutes" is how late the late orders were on average. "Not delivered" is the sum of all ten days, out of 2,000, 3,000 and 4,000 orders: mostly those that nobody could finish before the end of the shift.

**What it says:**

- Putting an order into a route instead of behind it saves a fifth of the way, and brings many more orders in time.
- `insertion` was not better than `matching` over the whole day, but one or two points worse. Most rounds have one or two new orders, and then both find the same. Where there are more, `insertion` makes tighter bundles, and those break more easily when traffic is worse than planned. The reason is a guess, the numbers are not.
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
| nearest | 102 of 150 | 4 | 69.3 % |
| matching | 136 of 150 | 22 | 39.7 % |
| insertion | 148 of 150 | 139 | 0.3 % |

The last column counts only snapshots with as many orders as the optimum. The snapshots are made to be hard, with little time and small vehicles. `OptimumTest` does this in every build.

## A single round with many orders

60 invented snapshots with 20 new orders and 8 couriers each, so 1,200 orders and far too few couriers:

| Strategy | Orders without a courier |
| --- | --- |
| nearest | 524 |
| matching | 293 |
| insertion | 199 |

So `insertion` is worth a try where many orders come at once: `KERBLINE_STRATEGY=insertion`.
