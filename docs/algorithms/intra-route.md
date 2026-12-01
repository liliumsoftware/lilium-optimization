---
description: >-
  Improve the stop order of a single route with 2-opt, open-route 2-opt and Or-opt.
---

# Within a route

<p class="lead">Local search reorders the stops of one route. It is also the building block other algorithms call
on every route they change.</p>

All three algorithms extend `localsearch.LocalSearchAlgorithm`, take a `FeasibilityChecker` (asked about every
cheaper candidate in its final order), never modify the route you pass in, and use first improvement: the first
strictly cheaper, feasible candidate is accepted and the scan restarts, until a full pass finds nothing. The result
is a local optimum of the neighbourhood, never worse than the input.

## 2-opt

`localsearch.AbstractTwoOptAlgorithm` reverses the stretch of stops between two positions. On a route that crosses
itself, reversing the stretch between the two crossing edges removes the crossing.

<figure class="lo-player" data-story="two-opt" markdown>
![2-opt: three tangled district routes untangled by twelve reversals.](../assets/demos/two-opt.png)
</figure>

Each step of the animation is one reversal the library accepted, recorded through its feasibility checker. The origin
always stays first, and a trailing destination stays last.

**You implement** `twoOptSwap(route, i, j)`: apply the reversal to the copy you are given. The helper
`calculateTwoOptSwap(route, i, j)` returns the new stop order:

```java
@Override
protected Route twoOptSwap(Route route, int i, int j) {
    List<Stop> reversed = calculateTwoOptSwap(route, i, j);
    route.getNodes().clear();
    route.getNodes().addAll(reversed);
    return route;
}
```

Every candidate is recosted in full, so 2-opt is correct for asymmetric and route-dependent costs. When the cost
model declares [edge-additive costs](../guides/cost-model.md#edge-additive-costs), each reversal is priced in O(1) from
prefix sums and only improving candidates are built, with identical results.

## 2-opt for open routes

`localsearch.AbstractOpenTwoOptAlgorithm` is the variant for routes that do not return to the depot. An open path
has no closing edge, so for every pair of positions it tries three candidates: the segment reversed in place, the
segment moved to the end, and the tail reversed in front of the segment. The cheapest feasible one is kept. **You
implement** `getPlan(route, stops)`.

## Or-opt

`localsearch.AbstractOrOptAlgorithm` moves a short segment (1 to `maxSegmentLength` customers) to another position of
the same route, and with `reverse` also tries it reversed. It catches what 2-opt cannot: a stop or two that sit at
the wrong place in an otherwise good order.

<figure class="lo-player" data-story="or-opt" markdown>
![Or-opt: segments of each route moved to where they fit best.](../assets/demos/or-opt.png)
</figure>

The search order is fixed (segment start ascending, longest segment first, target ascending, forward before
reversed), so results are deterministic. Depot stops never move. **You implement** `getPlan(route, stops)`: a copy
of the route with the given stop order.

```java
// MyOrOpt extends AbstractOrOptAlgorithm: (costs, checker, maxSegmentLength, reverse)
MyOrOpt orOpt = new MyOrOpt(costs, rule, 3, true);   // segments of up to 3 customers, also reversed
plans.replaceAll(route -> orOpt.apply(twoOpt.apply(route)));
```

Running 2-opt first and Or-opt after it is the usual order.

## Using a local search inside other algorithms

Clarke-Wright, exchange, relocate, 2-opt*, destroy-and-repair, merge and ALNS take a `LocalSearchAlgorithm` and run
it on every route a move changes. Any of the three above qualifies, and so does your own subclass. Two rules apply:

- `apply` must not modify the route it is given (return a new route, or the argument itself unchanged);
- it should be idempotent: improving its own result returns an equal route. Override `needsLocalSearch` in
  Clarke-Wright when yours is not.
