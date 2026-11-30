---
description: >-
  The three domain interfaces, the cost model, how lilium-optimization's algorithms are composed, and the rules every search relies on.
---

# Core concepts

<p class="lead">Nothing in the library runs on its own. Every algorithm is a template over three interfaces you
implement, and every search is driven by one shared cost model.</p>

## Templates over your domain

--8<-- "README.md:interfaces"

--8<-- "docs/demo/diagrams/domain.html"

The [quick start](quick-start.md) shows a minimal, compiling version of each piece. The reference implementation
of every hook, used by the test suite, lives in `src/test/java/com/github/liliumsoftware/optimization/support`.

## One cost model, shared by every algorithm

`PathCostCalculation` is passed to every algorithm. You call `initializeCostMatrix(allNodes)` once, with **every**
node (depots and customers), before any algorithm runs. It asks your `getCostMatrix` hook for the all-pairs costs,
stores them as one flat primitive array (32-bit cells when every value fits, 64-bit otherwise), ranks the nearest
neighbours of every node, and publishes both together as one immutable snapshot.

Costs are integral `long` values everywhere: milliseconds or metres, never fractions. The library never infers a
property of your cost function; faster evaluation strategies are opt-in capabilities you declare. Read
[the cost model](../guides/cost-model.md) for the details.

## Algorithms are composed, not configured

Inter-route algorithms are built from smaller ones. Exchange, relocate, destroy-and-repair, merge, 2-opt* and ALNS
take the cost model, a resource assignment, a local search (applied to every route a move changes) and often an
insertion algorithm (which repairs). Clarke-Wright takes a local search to improve each merged route.

--8<-- "docs/demo/diagrams/composition.html"

A pipeline is therefore a sequence of `apply` calls on templates you instantiated once. See
[building a pipeline](../guides/pipeline.md).

## Construction and improvement

| Kind         | Algorithms                                                                                     | Input → output                        | On `interrupt()`              |
|--------------|------------------------------------------------------------------------------------------------|---------------------------------------|-------------------------------|
| Construction | Clarke-Wright, partial Clarke-Wright, insertion                                                | customers → routes                    | runs to completion            |
| Improvement  | 2-opt, Or-opt, exchange, relocate, 2-opt*, destroy-and-repair, merge, balance, k-medoids, ALNS | routes → routes, never more expensive | returns the best plans so far |

Construction always completes, so an interrupt never leaves customers unplanned. Improvement algorithms only accept
strict improvements, so their result is never worse than their input. See
[cancellation and interruption](../guides/cancellation.md).

## Rules every search relies on

- **Moves are built on deep copies** and accepted by comparing costs. A shallow `copy()` silently corrupts results.
- **Your plan list is mutated, your plans are not.** Inter-route algorithms replace elements of the list you pass in,
  so pass an `ArrayList` you own; the plan objects you put in are never modified.
- **`getCost()` is live.** It must equal the cost of the current `getNodes()`, never a value cached before a change.
- **Loops end on progress, not on equality.** Plans are located by position or identity, so `Planable#equals` may be
  value-, code- or identity-based, as long as two plans of one run are never equal (plan codes are unique).
- **Determinism.** No randomness without a seed; parallel work (the Clarke-Wright λ/β sweep, zone groups) is merged in
  input order. The same input and configuration give the same plans.

The complete list is in [usage contracts](../guides/contracts.md).

## The runner

`BaseAlgorithmRunner` is an optional skeleton for your orchestrator: it owns the cost model, a plan code generator and
a list of plan modifiers; `initialize(...)` builds the cost matrix from the depot, the customers and any extra nodes,
`finalizePlans(...)` runs the modifiers, and `cancel()` / `interrupt()` reach every algorithm you list in
`algorithms()`. Calling `interrupt(Duration)` periodically enforces a time budget.

## Where things live

Every package of `com.github.liliumsoftware.optimization` is listed in [package structure](../reference/packages.md);
the [API reference](../reference/api.md) documents every hook.
