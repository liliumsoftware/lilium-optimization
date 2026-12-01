---
description: >-
  The cost matrix of lilium-optimization, integral costs, nearest-neighbour ranking, and the opt-in capabilities edge-additive costs and resource-independent costs.
---

# The cost model

<p class="lead">One <code>PathCostCalculation</code> serves every algorithm of a run. It is built once from your
matrix, published as an immutable snapshot, and queried millions of times.</p>

--8<-- "docs/demo/diagrams/cost-matrix.html"

## Building the matrix

Call `initializeCostMatrix(allNodes)` with **every** node (both depot stops and every customer) before any algorithm
runs. It calls your `getCostMatrix(nodes)` hook once, then:

- stores the matrix as one flat primitive array: 32-bit cells when every value fits (about 24.8 days in milliseconds,
  or 2,147,483 km in metres, per edge), 64-bit cells otherwise;
- ranks the nearest neighbours of every node, which bounds the exchange, relocate, 2-opt* and ALNS neighbourhoods;
- publishes both together through one volatile reference, so a query sees either the complete old state or the
  complete new one.

Do not re-initialize while algorithms are using the calculation: a query that reads several edges may then mix both
matrices.

## Integral costs

Costs are `long` everywhere. Provider cells may be any `Number` (or nested arrays of numbers); a fractional value
such as `5.9` is truncated to `5`, so choose an integral unit (milliseconds, metres, cents) rather than seconds or
kilometres. Sums over edges are always `long`, and an overflow fails loudly instead of wrapping.

A route's cost is `CostCalculation#calculateCost(plan)`, by default the sum of `calculateCost(plan, from, to)` over
consecutive stops, which by default is the matrix edge. Override the three-argument form for costs that depend on the
route (a slower vehicle, a toll per route); `Planable#getCost()` must always agree with it for the current stops.

## Capabilities you declare

The library never assumes a property of your costs that an arbitrary consumer's costs might not have. Faster
evaluation is unlocked by declarations that you make, and a false declaration is detected rather than silently
used.

### Edge-additive costs

Override `CostCalculation#isEdgeAdditive()` to return `true` when every route's cost is the plain sum of matrix edges
over its consecutive stops, whatever the route, its vehicle or its zone. An asymmetric matrix is fine; a cost per
vehicle or a fixed cost per route rules it out.

Then 2-opt (closed and open), Or-opt, 2-opt*, insertion and ALNS worst removal price every candidate from the matrix
in O(1), and only build, recost and check the candidates that can be accepted, with results identical to full
evaluation. When a built candidate's recost disagrees with its edge sum, the algorithm throws
`IllegalStateException` instead of steering the search with wrong costs.

### Costs independent of the vehicle

Override `isCostIndependentOfResources()` in exchange, relocate and ALNS when a route costs the same whatever vehicle
drives it. Candidates are then judged by cost before the fleet is re-assigned, which skips the expensive assignment
for almost every candidate. Leave the default when a slower or dearer vehicle changes the cost.

### Cheap vetoes

Every candidate the fleet refuses costs a copy of every route and an assignment run. On capacity-bound fleets,
override Clarke-Wright's `isMergeable(first, second)` and 2-opt*'s `supports(first, second, i, j)` with a load check
the assignment implies, such as "the combined load exceeds the largest vehicle". A veto that refuses only what the
assignment would refuse leaves the result unchanged: on 2,000 customers it took Clarke-Wright from 22.6 s and 10.2 GB
allocated to 7.1 s and 1.8 GB.

## Real road costs

Plug any source into `getCostMatrix`: the bundled [OSRM client](../algorithms/utilities.md#osrm-routing-client), a
matrix service, a database table or a formula. The animations on this site use integer Manhattan distances between
the stops; the drawn streets are only an illustration.
