---
description: >-
  Build routes from scratch with Clarke-Wright savings, re-plan on a freed fleet, place new customers with cheapest or regret insertion, and re-seed with k-medoids.
---

# Construction

<p class="lead">Construction turns customers into routes. It always runs to completion: an <code>interrupt()</code>
never leaves customers unplanned.</p>

## Clarke-Wright savings

`clarkewright.AbstractClarkeWrightAlgorithm` is the main way to build a plan set from scratch. Every customer starts
on its own return trip from the depot. For every ordered pair of customers the algorithm computes a *saving*: the
cost avoided by driving from the end of one route straight to the start of another instead of returning to the
depot in between. It walks the savings from largest to smallest and merges two routes whenever the fleet can still
take the result.

<figure class="lo-player" data-story="clarke-wright" markdown>
![Clarke-Wright savings: eighteen stops merged into three routes, one vehicle each.](../assets/demos/clarke-wright.png)
</figure>

The animation shows every merge of one actual run (vehicles of six stops; the local search is 2-opt). Grey dotted
routes have no vehicle yet; the cost falls with every merge because each one replaces two depot returns by a direct
connection.

**How this variant behaves**

- It is the *parallel*, *directed* savings algorithm: all routes grow at once, a saving `(i, j)` joins the route
  that ends at `i` to the one that begins at `j`, and routes are never reversed, so asymmetric costs are handled
  correctly. The local search reorders each merged route.
- A **λ/β sweep** varies the weight of the direct edge (λ) and blends the two orientations of a pair (β). Every
  combination of the grid runs in parallel on its own copy; the best plan set wins (most customers served, then
  cheapest), ties going to the combination listed first.
- Under `OptimizationType.LOCATION_ZONE` savings never span zones, and every zone picks its own best λ/β.
- Every saving whose two routes can still get a vehicle is merged, including zero and negative ones: fewer routes are
  preferred over cost. Override `isMergeable(Saving)` to keep positive savings only.
- A saving refused because no vehicle was free is tried again after later merges, which serves more customers on a
  tight fleet.

**You implement** `getInitialPlans(depot, customers)` (one mutable list of single-customer routes),
`getNewPlan(route, stops)` (rebuild a route with new stops) and `planComparator()` (an order for ties).

**Optional overrides**

| Hook                         | Default         | Override to                                                                                                                                               |
|------------------------------|-----------------|-----------------------------------------------------------------------------------------------------------------------------------------------------------|
| `isMergeable(first, second)` | `true`          | veto merges your fleet would refuse anyway (for example "combined load exceeds the largest vehicle"): same result, far less work on capacity-bound fleets |
| `isMergeable(saving)`        | `true`          | skip savings, for example the non-positive ones                                                                                                           |
| `savingsNeighbors()`         | `0` (all pairs) | build savings only between each customer and its k nearest neighbours: O(n·k) memory instead of O(n²)                                                     |
| `isRouteFeasible(route)`     | `true`          | enforce a route rule on every merge (see [constraints](../guides/constraints.md))                                                                         |
| `isRejectedSavingRetried()`  | `true`          | walk the savings once only                                                                                                                                |

**Zone policy of the short constructor.** The constructor without an `OptimizationType` uses `LOCATION_ZONE`. Pass
`OptimizationType.NO_RESTRICTION`
explicitly when your stops have no zones, as the [quick start](../getting-started/quick-start.md) does.

## Partial Clarke-Wright

`clarkewright.AbstractPartialClarkeWrightAlgorithm` plans the customers an existing plan set does not cover, on the
part of the fleet that set leaves free. When nothing can be planned on the free units, it tries resource hand-overs:
it moves a route to an idle unit to free the unit it held, and plans again. The goal is to serve more customers with
idle vehicles, not to lower the cost.

## Insertion

`insertion.AbstractInsertionAlgorithm` places customers into existing routes. Every legal position of every route is
probed on a copy; a route offers its cheapest feasible slot, and the cheapest of those wins.

<figure class="lo-player" data-story="insertion" markdown>
![Cheapest and regret insertion of five new stops into three planned routes.](../assets/demos/insertion.png)
</figure>

The `regret` flag chooses the policy:

- **Cheapest** (`false`): each customer goes to its own best slot, in order (or in the order of `nodeComparator()`).
- **Regret** (`true`): each round inserts first the customer that would lose most by waiting, measured as the gaps
  between its best slot and its slots in every other route, summed. It avoids leaving hard-to-place customers for
  last. In the animation regret insertion finds the cheaper plan; on other inputs cheapest insertion does, so try both.

Insertion only checks your route rule for slots that beat the best feasible slot of a route so far, which gives the
same result as checking every slot. With [edge-additive costs](../guides/cost-model.md#edge-additive-costs) each slot
is priced in O(1) from the matrix.

**You implement** `createEmptyInsertionCandidate(route, customer)` and `createInsertionCandidate(route, candidate,
customer)`, which wrap a probe in your `InsertionCandidate` type. **Optional:** `supports(route, customer)` to skip
routes cheaply, `comparator()` to rank the per-route winners differently, `nodeComparator()` to fix an insertion
order.

Insertion never changes a route's vehicle, so a customer that only fits a larger idle vehicle is not inserted. Use it
as the repair step of [destroy and repair](inter-route.md#destroy-and-repair) and [ALNS](alns.md), and for
customers that arrive after planning.

## K-medoids

`cluster.AbstractKMedoidsAlgorithm` re-seeds a plan set. Each round takes the *medoid* of every route (the customer
with the smallest summed cost to the route's other customers), starts one new route per medoid, and offers every
other customer to the nearest medoids first. Rounds repeat until the set of medoids stops changing; the number of
routes is fixed by the input.

<figure class="lo-player" data-story="k-medoids" markdown>
![K-medoids: three routes that each mixed all districts re-seeded around their medoids, cost from 2,036 to 1,430.](../assets/demos/k-medoids.png)
</figure>

The best round is returned: the plan set serving the most customers, then the cheapest. It may serve fewer customers
than its input when a seed cannot absorb them; recover those with `BaseAlgorithmRunner#getUnplannedNodes`.

**You implement** `getNewPlan(depot, medoid)`: a new route that serves one customer.
