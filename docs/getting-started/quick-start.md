---
description: >-
  A complete first route plan with lilium-optimization, from your own entity classes to three routes.
---

# Quick start

<p class="lead">This page builds a complete first plan: eight customers, three vans, one depot. Clarke-Wright savings
constructs the routes and 2-opt improves each one. Every line below is taken from a test that runs in the build
(<code>QuickStartExampleTest</code>), so it compiles as shown.</p>

You will write seven small classes. Four describe your domain, three adapt algorithm templates. In a real
application the first four are usually your existing entities, or thin wrappers around them.

| You write           | It extends or implements                                   | It answers                                                   |
|---------------------|------------------------------------------------------------|--------------------------------------------------------------|
| `Stop`              | `Nodeable<Stop>`                                           | Which stop is this, and is it the depot or a customer?       |
| `Vehicle`           | `Trackable<Vehicle>`                                       | Which resource drives a route?                               |
| `Route`             | `Planable<Route, Stop, Vehicle>`                           | Which stops, in which order, on which vehicle, at what cost? |
| `Distances`         | `PathCostCalculation`                                      | What does it cost to go from one stop to another?            |
| `Fleet`             | `TrackableAssignment`                                      | May this vehicle drive this route?                           |
| `FitsVehicle`       | `FeasibilityChecker`                                       | Does this route, in this order, break one of your rules?     |
| `TwoOpt`, `Savings` | `AbstractTwoOptAlgorithm`, `AbstractClarkeWrightAlgorithm` | How is a route rebuilt after a move?                         |

## 1. Stops

A stop is a `Nodeable`: a unique code, a type (`ORIGIN`, `CUSTOMER` or `DESTINATION`) and a deep copy that is
`equals` to its source. The depot appears twice, as the origin and as the destination of every route.

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:stop"
```

## 2. Vehicles

A vehicle is a `Trackable`. `equals` must tell units apart by code and index; a record compares all its fields,
and a single-unit resource always has index `0`, so the record's `equals` is right here.

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:vehicle"
```

## 3. Routes

A route is a `Planable`. Two rules matter most: `getNodes()` returns the live, mutable list, and `getCost()` is
always the cost of the stops as they are now. The algorithms build moves on copies, reorder their stops and compare
`getCost()` directly, so a cached cost would mislead the search.

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:route"
```

## 4. Costs

`PathCostCalculation` asks you for an all-pairs matrix once, then stores it compactly with a nearest-neighbour
ranking. Costs are integers: choose milliseconds or metres, never fractions. In production this is where you call
OSRM (the library ships a [client](../algorithms/utilities.md#osrm-routing-client)) or read a matrix you already have.

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:costs"
```

## 5. The fleet

`TrackableAssignment` decides which vehicle may drive which route. The library handles the bookkeeping (no unit is
booked twice, refused assignments are repaired by swapping vehicles); you only answer "does it fit?".

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:fleet"
```

## 6. A route rule

A `FeasibilityChecker` judges a route in its final order. Here it repeats the capacity rule; in your application it
is where maximum duration, time windows or driver shifts live. See
[constraints and feasibility](../guides/constraints.md).

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:checker"
```

## 7. The algorithms

Templates do the searching. You supply the few domain-specific steps: how a reversed route is built for 2-opt, and
how routes are created and rebuilt for Clarke-Wright. `getInitialPlans` must return a mutable list.

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:algorithms"
```

## Run it

Initialize the cost matrix with **every** node, then plan:

```java
--8<-- "src/test/java/com/github/liliumsoftware/optimization/website/QuickStartExampleTest.java:run"
```

Output:

```text
R-B on van-1: [B, C, A], cost 230
R-D on van-2: [D, F, E], cost 250
R-G on van-3: [G, H], cost 150
```

Three routes, one per van, each within its capacity of three stops. The result is deterministic: the same input and
configuration always give these routes.

## Next steps

- [Build a pipeline](../guides/pipeline.md): improve the routes between each other with exchange, relocate,
  destroy-and-repair, merge or ALNS.
- [Core concepts](concepts.md): the contracts behind what you just wrote.
- [Constraints and feasibility](../guides/constraints.md): enforce capacity, duration or time windows on every move.
