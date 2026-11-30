---
description: >-
  Install lilium-optimization, run your first route plan and learn the three interfaces the library is built on.
---

# Get started

<p class="lead">lilium-optimization is a framework of abstract algorithm templates. You implement a handful of small
interfaces against your own entities and a cost source; the library supplies the search.</p>

1. [Installation](installation.md): requirements, building from source and the Maven dependency.
2. [Quick start](quick-start.md): a complete, compiling first plan with Clarke-Wright and 2-opt, in about
   200 lines of your own code.
3. [Core concepts](concepts.md): the three domain interfaces, the cost model, how algorithms are composed, and the
   rules every search relies on.

When you have a first plan, [build a pipeline](../guides/pipeline.md) that improves it, and read
[constraints and feasibility](../guides/constraints.md) to enforce your own rules on every move.

## Goals

--8<-- "README.md:goals"
