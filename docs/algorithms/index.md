---
description: >-
  Every algorithm in lilium-optimization, what it does, and which one to use when.
---

# Algorithms

<p class="lead">Construction turns customers into routes. Improvement makes existing routes cheaper, within a route
or between routes. Around them sit resource assignment, zone splitting and pre-planning checks.</p>

## Which one when

| You have                                    | You want                                     | Use                                                                                                                    |
|---------------------------------------------|----------------------------------------------|------------------------------------------------------------------------------------------------------------------------|
| customers and a fleet                       | a first set of routes                        | [Clarke-Wright savings](construction.md#clarke-wright-savings)                                                         |
| routes, and new customers arrive            | to place them without re-planning            | [cheapest or regret insertion](construction.md#insertion)                                                              |
| routes, part of the fleet freed             | to re-plan those customers on fewer vehicles | [partial Clarke-Wright](construction.md#partial-clarke-wright)                                                         |
| routes with a poor stop order               | each route in a better order                 | [2-opt](intra-route.md#2-opt), [Or-opt](intra-route.md#or-opt)                                                         |
| routes that share the work badly            | a better division between routes             | [exchange](inter-route.md#exchange), [relocate](inter-route.md#relocate), [2-opt*](inter-route.md#2-opt-tail-exchange) |
| a local optimum you want to escape          | a larger neighbourhood                       | [destroy and repair](inter-route.md#destroy-and-repair), [ALNS](alns.md)                                               |
| too many half-empty vehicles                | fewer routes                                 | [merge](merge-balance.md#merge)                                                                                        |
| an uneven workload                          | similar routes                               | [balance](merge-balance.md#balance)                                                                                    |
| districts or depots that must stay separate | routes within zones, planned in parallel     | [zones and splitting](zones.md)                                                                                        |

A typical pipeline chains several of them: construct with Clarke-Wright, then run exchange, relocate,
destroy-and-repair and merge, and finish with ALNS when you have the time budget. See
[building a pipeline](../guides/pipeline.md).

## Features

--8<-- "README.md:features"

## Catalog

--8<-- "README.md:catalog"

Costs of one pass of each algorithm are listed under [complexity](../performance/complexity.md).
