---
description: >-
  Chain Clarke-Wright, local search, exchange, relocate, destroy-and-repair, merge, 2-opt*, Or-opt and ALNS into a route-planning pipeline.
---

# Building a pipeline

<p class="lead">A pipeline instantiates each template once and chains <code>apply</code> calls. Every step takes the
plans of the previous one and returns plans that are never more expensive.</p>

--8<-- "docs/demo/diagrams/pipeline.html"

## The canonical order

Construct, improve each route, improve between routes, consolidate:

1. **Clarke-Wright** with a local search builds the first routes.
2. **Exchange** and **relocate** divide the work better between routes.
3. **Destroy-and-repair** escapes the local optimum the swaps reached.
4. **Merge** removes vehicles whose routes can be fused.
5. Optionally **ALNS** spends a time budget on a wider search.

The homepage animation is one such run: 2-opt, merge, exchange, relocate and destroy-and-repair take eighteen stops
from six vehicles to three and lower the cost by 56 %.

## A complete pipeline

The examples on this page use the reference implementations of the test sources (`TestClarkeWright`, `TestExchange`,
…), which are subclasses of the templates like the ones in the [quick start](../getting-started/quick-start.md).

--8<-- "README.md:example"

## The 3.2.0 operators

--8<-- "README.md:example-additions"

## Practical advice

- **Pass a list you own.** Inter-route algorithms replace elements of the list you pass in; wrap results in
  `new ArrayList<>(…)` as above and never share one input list between concurrent runs.
- **One set of instances per run** when runs must be cancellable independently: the cancel and interrupt flags are
  never reset.
- **Wire your route rule once** and give it to every template that changes routes. See
  [constraints](constraints.md).
- **Declare cost capabilities that are true.** `isEdgeAdditive()` and `isCostIndependentOfResources()` make the
  search much faster without changing its result, but only when they hold. See [the cost model](cost-model.md).
- **Run expensive steps last.** ALNS gives the largest improvement but costs the most per call; feed it a good plan set
  and give it an iteration or time budget.
- **Measure on your own data.** The [evaluation](../performance/evaluation.md) compares configurations on seeded
  instance families; your costs and constraints decide what pays off.
