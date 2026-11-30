---
description: >-
  Adaptive large neighbourhood search (ALNS) in lilium-optimization, seeded and deterministic, never worse than its input.
---

# Adaptive large neighbourhood search

<p class="lead"><code>metaheuristic.AbstractAlnsAlgorithm</code> improves a complete plan set by repeatedly removing a
part of it and repairing it with your insertion algorithms. It is seeded, deterministic, and never returns plans more
expensive than its input.</p>

<figure class="lo-player" data-story="alns" markdown>
![ALNS: a badly mixed plan set improved by 1,500 seeded iterations into one route per district.](../assets/demos/alns.png)
</figure>

## One iteration

1. Pick a destroy operator and a repair operator by roulette wheel over their adaptive weights, and a removal count.
2. Remove that many customers from a copy of the current plan set; routes left empty are dropped.
3. Re-insert them with the repair operator (one of *your* insertion algorithms), whose `FeasibilityChecker` and zone
   rules judge every insertion. The iteration is rejected unless every removed customer is placed.
4. Run the local search on every changed route, and re-assign the fleet; the iteration is rejected if that fails.
5. Apply the acceptance criterion to the total cost. A candidate about to be accepted must still pass
   `isRouteFeasible` for every route that changed.
6. Score the two operators, update their weights at the end of each segment, and cool the temperature.

The best plan set seen is remembered and returned. Under simulated annealing the current solution may temporarily be
worse than the best one; the result never is.

## Operators and acceptance

| Destroy operator | Removes                                                                                                                              |
|------------------|--------------------------------------------------------------------------------------------------------------------------------------|
| `RANDOM`         | customers chosen uniformly                                                                                                           |
| `WORST`          | the customers whose removal saves the most (edge costs only with [edge-additive costs](../guides/cost-model.md#edge-additive-costs)) |
| `RELATED`        | customers close to each other (Shaw removal), using the nearest-neighbour ranking                                                    |
| `ROUTE`          | whole routes                                                                                                                         |

Acceptance is `SIMULATED_ANNEALING` (default) or `IMPROVEMENT` (only strictly cheaper candidates).

## Configuration

`AlnsParameters.defaults()` gives the values of Ropke and Pisinger (2006), scaled to this library: seed `0`,
1,000 iterations, removal of 5 to 40 % of the customers capped at 15, all four destroy operators, segments of 100
iterations, simulated annealing with a start temperature control of 0.002 and a cooling rate of 0.99375. The
`with…` methods return modified copies:

```java
AlnsParameters parameters = AlnsParameters.defaults()
        .withSeed(42)
        .withIterations(5_000, 1_000);   // at most 5,000 iterations, stop after 1,000 without a new best

plans = new MyAlns(costs, fleet, twoOpt,
        List.of(cheapestInsertion, regretInsertion),  // the repair operators
        parameters).apply(plans);
```

The default start temperature is tuned for 1,000 to 5,000 iterations. When you change the iteration count
substantially, compute a matching cooling rate with `AlnsParameters.geometricCoolingRate(endFraction, iterations)`.

## Contracts

- **Deterministic.** One generator seeded with `AlnsParameters#seed` per run, drawn in a fixed order; ties are
  broken by position, never by hash order. The same seed and input give the same result on every JVM. Nothing runs in
  parallel inside a run.
- **Never worse, same customers.** ALNS improves an existing plan set and never adds customers its input does not
  serve.
- **Time budgets.** Stop after a number of iterations, after a stall, or call `interrupt()` to get the best plans so
  far; call `BaseAlgorithmRunner#interrupt(Duration)` periodically to enforce a time limit.
- **Opening routes.** By default the number of routes never grows. Override `newPlan(plans)` to offer the repair one
  empty route per iteration.
- **Mutation.** Like the other inter-route algorithms, `apply(plans)` replaces the elements of the list you pass in
  and never modifies the plan objects in it.

ALNS needs no hook of its own: subclass it with the generic types of your domain. Override `isRouteFeasible` to apply
your route rule, and `isCostIndependentOfResources()` when a route's cost does not depend on its vehicle.
