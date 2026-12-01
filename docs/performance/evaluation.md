---
description: >-
  Solution quality of lilium-optimization configurations on eight seeded instance families, and the gap to the exact optimum on small instances.
---

# Evaluation

<p class="lead">How good are the plans? The <code>Evaluation</code> harness runs every configuration on seeded
instance families, recomputes each cost with an independent oracle, validates every solution, and compares the
results in pairs.</p>

## Against the default pipeline

--8<-- "docs/demo/charts/eval-100.html"

- **ALNS pays off everywhere**: after the default pipeline it lowered the cost on every one of the 24 instances, by
  1.2 % (geographical) to 5.7 % (uniform) on average. It also takes far longer: tens of seconds per instance against
  under a second for the pipeline.
- **The opt-in switches** (edge-additive costs, Or-opt, the Clarke-Wright merge veto, 2-opt* with a load veto,
  cost-first exchange and relocate) stay within 0.1 % of the default pipeline or beat it, by up to 2.4 %, in less than
  half its time.
- **Construction alone** is 1 % to 9 % more expensive than the pipeline; 2-opt and Or-opt close most of that gap for
  very little time.

## Against the exact optimum

--8<-- "docs/demo/charts/gap.html"

On instances small enough for a brute-force solver, the default pipeline is 0.29 % above the optimum on average, and
the pipeline followed by ALNS 0.06 %: on five of the eight families it found the optimum on every instance.

## The instance families

| Family         | What it models                                                       |
|----------------|----------------------------------------------------------------------|
| `uniform`      | customers spread uniformly                                           |
| `clustered`    | customers in clusters                                                |
| `geographical` | a synthetic metropolitan region with road-detour distances in metres |
| `asymmetric`   | directed costs: slopes and one-way streets                           |
| `tight`        | a fleet that barely covers the demand                                |
| `spare`        | a fleet with plenty of slack                                         |
| `mixed`        | vehicles of different capacities                                     |
| `demand`       | capacity counted in demand units rather than stops                   |

Every family is seeded and documented in `InstanceFamilies` in the test sources, so two builds are always measured on
identical data.

## Reproduce it

The numbers above come from these runs; the raw tables are in
[`docs/demo/evaluation`](https://github.com/liliumsoftware/lilium-optimization/tree/main/docs/demo/evaluation). They
are measurements of these instances, not guarantees for yours: the cost function, the constraints and the instance
shape decide what pays off.

```bash
./mvnw -q -Pbenchmark test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/cp.txt
java -Xmx8g -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
    com.github.liliumsoftware.optimization.benchmark.Evaluation --sizes=100 --seeds=3 --budget=120 --out=target/eval-100
java -Xmx8g -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
    com.github.liliumsoftware.optimization.benchmark.Evaluation --sizes=8 --seeds=20 --budget=30 --out=target/eval-tiny
java docs/demo/Charts.java      # after copying the two .md reports to docs/demo/evaluation/
```

See [benchmarks](benchmarks.md) for the configurations, metrics and budgets of the harness.
