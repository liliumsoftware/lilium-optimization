---
description: >-
  Where capacity, duration, time windows, depots and zones belong in lilium-optimization, and how the route feasibility gate enforces them on every move.
---

# Constraints and feasibility

<p class="lead">The library knows no demand, weight, time window, depot or driver rule. It provides the search, the
bookkeeping and two hooks; every domain rule is your code behind those hooks.</p>

## How a move is accepted

--8<-- "docs/demo/diagrams/acceptance.html"

Your route rule is asked last, only about candidates that already beat the current cost and found vehicles, and only
about the routes the move changed. That keeps the hot path cheap: a checker that simulates a whole route (time
windows, shifts) runs a few times per accepted move, not once per candidate.

## The two hooks

--8<-- "README.md:constraints"

## Wiring the gate

Every route-changing template has `protected boolean isRouteFeasible(P plan)`. 2-opt, open 2-opt, Or-opt, 2-opt* and
insertion answer it with the `FeasibilityChecker` they are given; every other template accepts every route by
default. To enforce a route rule everywhere, override it in each of them:

```java
final class Exchange extends AbstractExchangeAlgorithm<Route, Stop> {

    private final FeasibilityChecker<Route> rule;

    // constructor: pass the cost model, fleet, local search, insertion and parameters to super(...)

    @Override
    protected boolean isRouteFeasible(Route route) {
        return rule.getResult(route).isFeasible();
    }
}
```

and give the same checker to the local search and the insertion algorithm you nest inside. Then no returned route
breaks the rule unless it is an input route left unchanged, so the number of infeasible routes never grows. Wiring it
costs about one to two checker calls per accepted move.

The test sources contain a complete, validated example: `support/ConstraintModel`, `ConstraintChecker` and
`ConstraintAssignment`, run by the `constraint` test package against capacity per vehicle, maximum distance and
duration, time windows, multiple depots, zones with capacity and asymmetric costs.
