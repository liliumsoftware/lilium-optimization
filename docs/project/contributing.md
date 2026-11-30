---
description: >-
  How to contribute to lilium-optimization.
---

# Contributing

--8<-- "README.md:contributing"

## Before you open a pull request

- Every behaviour change needs tests. New algorithm tests should assert through the independent oracle
  `support/PlanInvariants` rather than trusting `getCost()`, and route-changing templates belong in the `constraint`
  test package sweep.
- Behaviour changes are opt-in: new strategies are protected hooks that default to the previous behaviour.
- Performance or behaviour-preserving refactors of an algorithm must produce identical `SolutionReport` digests
  against the previous build (see [benchmarks](../performance/benchmarks.md)).

## Website

This site is built from `docs/` with [Zensical](https://zensical.org), which reads `mkdocs.yml`. Zensical is the one
Python package of the project; everything else (asset generators, the link checker, the local server) is Java. To
preview the site:

```bash
python3 -m venv .venv && .venv/bin/pip install -r docs/requirements.txt   # Zensical, once
docs/build-site.sh --serve        # http://127.0.0.1:8000
```

The animations replay real library results. After changing an algorithm, regenerate them as described in
`docs/demo/README.md`.
