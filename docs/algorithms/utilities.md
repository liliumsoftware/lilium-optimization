---
description: >-
  The concrete utilities in lilium-optimization: an OSRM routing client with a GeoJSON model, a 3-D shelf bin-packing heuristic and a plan code generator.
---

# Utilities

<p class="lead">A few concrete classes complete the templates: a client for an OSRM routing server, a GeoJSON model,
a box-packing heuristic and a plan code generator.</p>

## OSRM routing client

`routing.RoutingProvider` is a thin HTTP client for an [OSRM](https://project-osrm.org/) server. It returns the
all-pairs duration matrix (`/table`), route geometry (`/route`) and single-trip durations and distances. OSRM
answers in seconds; the client converts to integer **milliseconds**, the library's cost unit. A typical
`getCostMatrix` maps your stops to GeoJSON `Point`s:

```java
final class RoadDurations extends PathCostCalculation<Route, Stop, Integer> {

    private final RoutingProvider osrm = new RoutingProvider("http://localhost:5000", JsonMapper.builder().build());

    RoadDurations() {
        super(OptimizationType.NO_RESTRICTION, Map.of());
    }

    @Override
    protected Integer[][] getCostMatrix(List<Stop> stops) {
        int[][] durations = osrm.getCostMatrix(stops.stream()
                .map(stop -> new Point(stop.longitude(), stop.latitude())).toList());
        Integer[][] matrix = new Integer[durations.length][];
        for (int i = 0; i < durations.length; i++) {
            matrix[i] = Arrays.stream(durations[i]).boxed().toArray(Integer[]::new);
        }
        return matrix;
    }
}
```

`RoutingProvider` needs `tools.jackson.core:jackson-databind` 3.x, an optional dependency of the library. Every call
is bounded by a request timeout (30 s by default) and a response size limit (512 MiB by default); one thread-safe
`HttpClient` serves all threads, and the provider is `AutoCloseable`. Any error, including one unroutable pair,
surfaces as a `RoutingException`. The request URL grows with the number of points; very large matrices need chunking
on your side.

The GeoJSON model (`Point`, `LineString`, `MultiPoint`, `LngLatAlt`, `Geometry`, `Crs`) binds OSRM's responses and is
usable on its own.

## Bin packing

`packing.BinPacking` places 3-D boxes (`Bin`) into one `Container` with a shelf heuristic: largest footprint first,
row by row along the container length, level by level upwards, rotating a box 90° in the horizontal plane when that
is the only way it fits.

```java
BinPacking<Truck, Crate> packing = new BinPacking<>(truck);
List<Position<Crate>> placements = packing.pack(crates);   // where each crate goes
boolean fits = packing.isValid(crates);                     // every crate placed?
int howMany = packing.getCount(crate);                      // identical crates that fit
```

It is a fast feasibility check, not an optimal packer: use it inside an `assign` hook or a `FeasibilityChecker` to ask
"does this load fit this vehicle?".

## Plan codes

`generator.DateTimePlanCodeGenerator` produces plan codes from a timestamp and a random suffix. Codes from one
instance are distinct and increasing even when the clock has not advanced, from any number of threads: share one
instance per process. `BaseAlgorithmRunner` uses a `PlanCodeGenerator` to name the plans it finalizes.
