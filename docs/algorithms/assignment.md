---
description: >-
  How lilium-optimization assigns vehicles and drivers to routes, repairs refused assignments, and handles unlimited fleets and second dispatch.
---

# Resource assignment

<p class="lead">Every algorithm that creates or changes routes asks <code>assignment.TrackableAssignment</code> whether
the fleet can still serve the result. You answer "does this vehicle fit this route?"; the library does the
bookkeeping.</p>

## What you implement

| Hook                      | Answers                                                                                               |
|---------------------------|-------------------------------------------------------------------------------------------------------|
| `assign(route, vehicle)`  | may this unit drive this route? Set it on the route and return `true`, or clear it and return `false` |
| `assign(route, vehicles)` | the same for a list of candidate units, offered in `comparator` order                                 |
| `comparator(route)`       | the order in which units are offered to a route (for example smallest vehicle first)                  |
| `getCategory(vehicle)`    | which units are interchangeable: swapping two units of one category can never help                    |

The [quick start](../getting-started/quick-start.md#5-the-fleet) shows a complete capacity-based implementation.

## What the library guarantees

- No unit is booked twice.
- **Multi-unit resources.** A `Trackable` whose `getCount()` is `n` is expanded into `n` units numbered
  `0 … n − 1` with `setIndex`; implement `getIndex`, `setIndex` and `equals` by code and index for such resources. A
  count of `0` marks a resource as unavailable.
- **Repair.** When a greedy assignment is refused, relocate, exchange and reassign passes try to hand units over
  between routes before giving up.
- **Augmenting paths (opt-in).** Override `isAugmentingPathRepair()` to complete a refused assignment with an
  augmenting-path maximum matching over the same pool. It finds an assignment whenever your hooks admit one, at the
  price of up to m·u extra hook calls per refused call; a successful greedy assignment is never touched.

## Variants

| Class                               | Use it when                                                                                                                     |
|-------------------------------------|---------------------------------------------------------------------------------------------------------------------------------|
| `TrackableAssignment`               | the fleet is limited: every unit drives at most one route                                                                       |
| `InfiniteTrackableAssignment`       | the number of vehicles is not a constraint: every route is offered the whole fleet and assignment never fails for lack of units |
| `SecondDispatchTrackableAssignment` | returning vehicles may drive a second run after a first planning round (`isReturns()` and `isSupportSecondDispatch()`)          |
| `TrackableAlternativeFinder`        | you need the codes of resources that could stand in for an unavailable one (`isAlternative`)                                    |

Read the assignment rules in [constraints and feasibility](../guides/constraints.md) for what belongs in `assign`
and what belongs in a `FeasibilityChecker`.
