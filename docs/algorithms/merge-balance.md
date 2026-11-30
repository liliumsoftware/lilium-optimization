---
description: >-
  Fuse routes onto fewer vehicles, separate routes along zone boundaries, and balance stop counts or capacity between routes.
---

# Merge and balance

<p class="lead">These algorithms shape the fleet: fewer, fuller vehicles, routes that respect zone boundaries, or a
fairer share of the work.</p>

## Merge

`merge.AbstractMergeAlgorithm` fuses two routes into one when that lowers the total cost and the fleet can still be
assigned. The merged route drops the first route's return to the depot and the second route's departure, goes
through the local search, and the vehicles of the smaller plan set are re-assigned.

<figure class="lo-player" data-story="merge" markdown>
![Merge: six half-empty routes fused into three full ones.](../assets/demos/merge.png)
</figure>

Only routes in neighbouring zones are merged by default (`supports(first, second)`); every pair is tried in both
orientations, and the scan restarts after every accepted merge. Every accepted merge removes a route, so merge always
terminates. Merge needs no hook of its own.

## Un-merge along zone boundaries

Two companions separate routes that mix zones. They apply only under `LOCATION_ZONE` and only to real zones (not
`null`, not the default `"NoZone"`), and they do not compare costs: a move is kept when the fleet can still be
assigned and your route rule accepts the changed routes.

- `merge.AbstractSingleUnMergeAlgorithm`: when one route serves exactly one zone that another route also serves, the
  other route's customers in that zone move onto the single-zone route.
- `merge.AbstractDoubleUnMergeAlgorithm`: when two routes serve exactly the same two zones, they swap customers so
  that each ends up with one zone.

## Balance

Balancing trades cost for evenness. Each step moves one customer from a larger route into a smaller one, placed at
its best position by the insertion algorithm; among the admissible transfers it keeps the cheapest.

<figure class="lo-player" data-story="balance" markdown>
![Node balance: routes of ten, six and two stops evened out to six each.](../assets/demos/balance.png)
</figure>

- `balance.AbstractNodeBalanceAlgorithm` balances **stop counts**: while the largest and smallest route differ by at
  least `threshold` customers, it hands a customer from a route at least two larger to the smallest one. Every
  transfer strictly evens the counts out, so it always terminates; the best state seen is returned.
- `balance.AbstractCapacityBalanceAlgorithm` balances **capacity**, a measure you supply with
  `getCapacity(route)` (for example the load a route carries): while a route sits below `minCapacity`, it receives a
  customer from another route, as long as the total shortfall below the floor strictly shrinks.

In the animation balancing even lowered the cost, because the starting routes were poor; usually it raises it a
little. Both balancers implement `getMessage(route)` for logging.
