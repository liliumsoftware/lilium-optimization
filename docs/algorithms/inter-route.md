---
description: >-
  Improve how work is divided between routes with exchange, relocate, 2-opt* tail exchange and destroy-and-repair.
---

# Between routes

<p class="lead">Inter-route algorithms move customers between routes. Each move is built on copies, re-assigned to
the fleet, checked against your route rule, and kept only when the total cost falls.</p>

These algorithms share one shape. Each takes the cost model, a `TrackableAssignment`, a local search (run on the
routes a move changes) and, except 2-opt*, an insertion algorithm. Each mutates the list you pass in by replacing
elements, never the route objects in it, so pass an `ArrayList` you own:

```java
plans = new ArrayList<>(exchange.apply(plans));
```

They restart after every accepted move and stop at a local optimum, or at the best plans so far when interrupted.

## Exchange

`optimization.AbstractExchangeAlgorithm` swaps a segment of one route with a segment of another, so both routes give
up customers and receive others.

<figure class="lo-player" data-story="exchange" markdown>
![Exchange: swaps between three routes of six stops lower the cost from 1,444 to 1,260.](../assets/demos/exchange.png)
</figure>

## Relocate

`optimization.AbstractRelocateAlgorithm` moves a segment from one route into another. A route left without customers
is dropped, so relocate can also reduce the fleet.

<figure class="lo-player" data-story="relocate" markdown>
![Relocate: two stray stops moved from the west route to the routes that serve their districts.](../assets/demos/relocate.png)
</figure>

### Parameters of exchange and relocate

| Parameter   | Meaning                                                                                                                                                                                                           |
|-------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| `type`      | how the segment is put back: `SIMPLE` splices it in place; `TWO_OPT` splices it, then runs both routes through the local search before judging; `INSERTION` re-inserts each customer with the insertion algorithm |
| `neighbors` | a move is tried only when its anchor stop is among this many nearest nodes of the moved segment's first stop; the main lever on running time                                                                      |
| `chain`     | the longest segment moved, in stops                                                                                                                                                                               |
| `cross`     | exchange only: whether both segments may be longer than one stop                                                                                                                                                  |

Override `isCostIndependentOfResources()` to return `true` when a route's cost does not depend on its vehicle (the
usual case): candidates are then judged by cost before the fleet is re-assigned, which skips the expensive assignment
for almost every candidate. Override `isRouteFeasible` to enforce your route rule; see
[constraints](../guides/constraints.md).

## 2-opt* (tail exchange)

`optimization.AbstractTwoOptStarAlgorithm` cuts two routes and swaps their tails (Potvin and Rousseau). Each route
keeps its own origin and destination, so it is correct for several depots, open routes and asymmetric costs, and it
can empty a route.

<figure class="lo-player" data-story="two-opt-star" markdown>
![2-opt*: two routes that each started in one district and ended in the other, cut and reconnected.](../assets/demos/two-opt-star.png)
</figure>

**You implement** `getPlan(route, stops)`. `neighbors` limits the cut pairs to near stops (`0` tries every pair).
On a capacity-bound fleet, override `supports(first, second, i, j)` with a cheap load check the fleet implies: a veto
that only refuses what the assignment would refuse leaves the result unchanged and skips most refused attempts.

## Destroy and repair

`optimization.AbstractDestroyRepairAlgorithm` removes a chain of up to `chain` customers from one route, chosen where
the customers are worst placed, and re-inserts them with your insertion algorithm. It reaches moves that single swaps
and relocations cannot. Routes with at most `chain` customers are destroyed whole, which can dissolve them: in the
animation the short west route disappears and the fleet shrinks from three vehicles to two.

<figure class="lo-player" data-story="destroy-repair" markdown>
![Destroy and repair: a short route of three stops dissolved and its stops reinserted, saving one vehicle.](../assets/demos/destroy-repair.png)
</figure>

`threshold` is the minimum rank a customer needs to start a chain in the ranked step; `0` considers every customer.
Override `getRank` / `getCostRank` to change how badly placed a customer is judged to be.

For a larger, randomised version of the same idea, use [ALNS](alns.md).
