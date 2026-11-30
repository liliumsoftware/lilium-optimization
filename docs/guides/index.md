---
description: >-
  Guides for building route-planning pipelines with lilium-optimization: composition, constraints, costs, cancellation and thread-safety.
---

# Guides

<p class="lead">How to put the algorithms together and keep your own rules on every move.</p>

- [Building a pipeline](pipeline.md): the canonical order of construction and improvement, with working code.
- [Constraints and feasibility](constraints.md): what the library enforces, what you provide, and where each rule
  belongs.
- [The cost model](cost-model.md): the cost matrix, integral costs, and the capabilities that make the search faster.
- [Cancellation and interruption](cancellation.md): stop a run, or get the best plans so far within a time budget.
- [Thread-safety](thread-safety.md): which objects may be shared, and how.
- [Usage contracts](contracts.md): the complete list of rules your implementations must follow.
