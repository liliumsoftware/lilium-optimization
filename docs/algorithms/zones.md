---
description: >-
  Keep routes inside zones, split plans into independent zone groups optimized in parallel, and split stops too large for one vehicle.
---

# Zones and splitting

<p class="lead">Zones keep routes inside districts, depots or territories. Independent zones can then be optimized
in parallel. Splitting prepares stops that are too large for any single vehicle.</p>

## Zone rules

Every `Nodeable` and `Planable` may report a zone (`getZone()`). Under `OptimizationType.LOCATION_ZONE` the cost model
holds a neighbours map, and a customer only joins a route whose zone lists the customer's zone. The map is taken
literally: **a zone is not its own neighbour unless its list names it.**

```java
Map<String, List<String>> neighbours = Map.of(
        "West", List.of("West"),
        "East", List.of("East"),
        "South", List.of("South", "East"));   // South routes may also take East customers
```

<figure class="lo-player" data-story="zones" markdown>
![Zones: without zone rules four routes cross district borders; with them every route stays in its district.](../assets/demos/zones.png)
</figure>

The animation plans the same eighteen stops twice with vehicles of five stops. Without zone rules Clarke-Wright needs
four routes, and the fourth collects one leftover stop from each district. Under `LOCATION_ZONE`, with every zone its
own only neighbour, no
route leaves its district: six routes, at a slightly higher cost. That is the trade-off zones express.

A `null` zone is unrestricted on either side. Under `NO_RESTRICTION` zones are ignored.

## Independent groups in parallel

`split.ZoneSplitAlgorithm` partitions plans (or nodes) into groups that cannot interact: two plans share a group when
any of their zones are neighbours, transitively. `groups(plans)` returns them in input order, capped at
`maxSplitCount` (surplus groups are folded into the smallest kept ones).

`split.ZoneGroups` runs an inter-route optimizer over those groups, in parallel, against one shared fleet, and stays
deterministic:

1. **In parallel**, every group is optimized with only the units its own plans hold, so groups never compete for a
   unit and each result depends only on its own input.
2. **In order**, every group that wanted an idle unit is optimized once more, one after the other in input order,
   with access to the units still idle.

No unit is ever booked twice, and the result does not depend on thread timing. Exchange, relocate, destroy-and-repair,
2-opt* and ALNS expose it as `apply(plans, maxSplitCount)`. A grouped run trades some quality for parallelism; enable
`isExactIdleUnitDetection()` on the assignment for an exact idle-unit test.

## Stops too large for one vehicle

| Class                                 | Splits against                                     | Produces                                                                                              |
|---------------------------------------|----------------------------------------------------|-------------------------------------------------------------------------------------------------------|
| `split.AbstractSplitAlgorithm`        | the smallest suitable resource (by `comparator()`) | only nodes: each oversized stop becomes a piece that fits plus a remainder, split again until it fits |
| `split.AbstractBigNodeSplitAlgorithm` | the biggest resources first                        | single-stop plans for the carved pieces, each consuming a unit; the remainder is planned normally     |

You implement how a piece and its remainder are built (`createRemainingNode`) and whether a stop is too big
(`matchSmallestTrackable` or `matchBiggestTrackable`); the big-node variant also builds its plans (`getNewPlan`).
`AbstractBigNodeSplitAlgorithm` is stateful by design: it publishes the plans it created through
`getSingleNodePlans()`.

## Validation before planning

`validation.ValidationChecker` partitions raw nodes into valid and invalid ones before planning starts, so stops that
can never be served are filtered out once instead of being rejected over and over inside the search. You implement
`validate(node, consumer)`, report each problem to the consumer, and convert invalid nodes with `toInvalidNode`. Read
both lists of one run together with `getPartition()`.
