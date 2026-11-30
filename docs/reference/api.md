---
description: >-
  The Javadoc of lilium-optimization, generated from the sources of this release.
---

# API reference

<p class="lead">The Javadoc documents every template, hook and contract, with the guarantees of each method.</p>

[Open the Javadoc](../api/index.html){ .md-button .md-button--primary }

Good starting points:

| Type                                                                                                                                                                                                                                                   | Why                                                 |
|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------|
| [`Nodeable`](../api/com/github/liliumsoftware/optimization/domain/Nodeable.html), [`Planable`](../api/com/github/liliumsoftware/optimization/domain/Planable.html), [`Trackable`](../api/com/github/liliumsoftware/optimization/domain/Trackable.html) | the three interfaces you implement                  |
| [`PathCostCalculation`](../api/com/github/liliumsoftware/optimization/calculation/PathCostCalculation.html)                                                                                                                                            | the cost model                                      |
| [`TrackableAssignment`](../api/com/github/liliumsoftware/optimization/assignment/TrackableAssignment.html)                                                                                                                                             | resource assignment                                 |
| [`FeasibilityChecker`](../api/com/github/liliumsoftware/optimization/feasibility/FeasibilityChecker.html)                                                                                                                                              | your route rules, and where each template asks them |
| [`AbstractClarkeWrightAlgorithm`](../api/com/github/liliumsoftware/optimization/clarkewright/AbstractClarkeWrightAlgorithm.html)                                                                                                                       | construction                                        |
| [`AbstractAlnsAlgorithm`](../api/com/github/liliumsoftware/optimization/metaheuristic/AbstractAlnsAlgorithm.html)                                                                                                                                      | the metaheuristic                                   |
| [`BaseAlgorithm`](../api/com/github/liliumsoftware/optimization/BaseAlgorithm.html), [`BaseAlgorithmRunner`](../api/com/github/liliumsoftware/optimization/BaseAlgorithmRunner.html)                                                                   | cancellation, interruption, orchestration           |

The Javadoc on this site is built from the same release as the pages. To build it locally:

```bash
./mvnw -DskipTests package    # target/reports/apidocs/index.html
```
