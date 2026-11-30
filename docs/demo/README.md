# README routing demos

The README keeps one main animation visible and a second construction animation inside an expandable section.
Both show actual algorithm results over the example domain in `src/test`. The Atlas style uses a fixed overhead map,
curving neighbourhood loops and access roads, building footprints, parks, a river, and a depot.
Each vehicle keeps the same saturated colour on its route, stops, car and legend row. Shared road sections show
parallel route traces so one vehicle's path does not hide another's. Original sedan sprites follow those traces.
All artwork is drawn in Java2D (`Atlas.java`); no external images are needed.

## Improvement

`routing-demo.gif` follows one continuous run over 18 unit-demand stops. The initial six routes each serve three
customers; vehicles have capacity eight. The starting customer order is shuffled with seed `0`.

| Stage          | Total cost | Active vehicles |
|----------------|------------|-----------------|
| Initial plans  | 2,596      | 6               |
| 2-opt          | 2,430      | 6               |
| Merge          | 1,780      | 3               |
| Exchange       | 1,404      | 3               |
| Relocate       | 1,310      | 3               |
| Destroy-repair | 1,150      | 3               |

The exporter uses `TestTwoOpt`, `TestMerge`, `TestExchange`, `TestRelocate`, and `TestDestroyRepair`.
Merge and the inter-route optimizers use 2-opt as their local search; destroy-repair uses cheapest insertion.
Exchange uses `SIMPLE`, three neighbours, chain one and crossing enabled; relocate uses `SIMPLE`, four neighbours
and chain one. Destroy-repair uses chain three and threshold zero. Every stage strictly improves this fixture;
the 56% reduction and fleet consolidation are example results, not general performance guarantees.

## Construction

`routing-construction.gif` starts with 13 unrouted stops. `TestClarkeWright` with recosting local search constructs
three routes at cost 900. `TestInsertion` in cheapest mode then inserts five new stops into the existing routes,
bringing the total to 18 stops and cost 1,130. These vehicles have capacity six. The two construction costs cover
different workloads, so the animation does not show a percentage saving.

## Validation and rendering

All routes return to the same depot. The exporter checks customer conservation, resource assignment, capacity,
and costs using `PlanInvariants`. The renderer independently checks costs, customer coordinates, capacity and distinct
vehicles before drawing. The fixed illustrative road network uses smooth street segments and connects every stop
through a curved access lane. Dijkstra paths through that network provide the route overlays and car trajectories;
the renderer verifies that each leg starts and ends at the correct stop. Algorithm costs still use the fixture's
integer Manhattan matrix, independently of the illustrated road lengths.
Cars illustrate traversal of each completed stage; they do not trace accepted search moves or real vehicle telemetry.
Playback timing is for readability, not a benchmark. GIFs render at 1,000 × 600 and 90 ms per frame. Every stage has
26 moving frames and four crossfade frames, including the transition back to the start. Cars keep moving and a step
progress bar advances throughout; there are no extended frame holds. The improvement demo lasts 16.2 seconds and
construction lasts 8.1 seconds. A shared 160-colour palette, with reserved colours for all vehicles, no dithering,
and unchanged backgrounds keeps the files compact and avoids flicker.

## Regeneration

Every tool here is Java: a single-file or multi-file source program run with `java docs/demo/<Tool>.java`, which
needs JDK 22 or later (the library itself needs 21). `RenderReadme` and `RenderSite` share `Atlas.java` and need the
DejaVu Sans regular and bold fonts installed. From the repository root:

```bash
./mvnw -q test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/demo-classpath.txt
CP="target/classes:target/test-classes:$(cat target/demo-classpath.txt)"
java -cp "$CP" docs/demo/ExportRoutingDemo.java target/routing-demo.json
java -cp "$CP" docs/demo/RenderReadme.java target/routing-demo.json
```

This replaces both GIFs and their PNG stills under `docs/images/`. The exported JSON is temporary and stays in
`target/`. No routing server or network cost source is used. Rendering both animations takes a few minutes. The GIFs
store only the rectangle that changed in each frame, with unchanged pixels transparent; the palette is a median cut
of the stills plus reserved tints of every vehicle colour, without dithering. The building layout uses a Mersenne
Twister seeded like the original Python renderer, so the map is the same picture.

# Website assets

The website (`mkdocs.yml`, `docs/`) replays actual library results in an interactive route player instead of GIFs:
crisp SVG routes over the same Atlas map, drawn in step by step, with a cost readout, keyboard-accessible controls,
a dark map for the dark scheme, and no motion under `prefers-reduced-motion`.

| Source                  | Output                                                              | Content                                                   |
|-------------------------|---------------------------------------------------------------------|-----------------------------------------------------------|
| `ExportSiteDemos.java`  | `target/site-demos.json`                                            | one story per algorithm, every stage an actual plan set   |
| `RenderSite.java`       | `docs/assets/demos/*.json`, `*.png`                                 | player data, light and dark map, a poster per story       |
| `Diagrams.java`         | `docs/demo/diagrams/*.html`                                         | architecture diagrams as inline SVG                       |
| `Charts.java`           | `docs/demo/charts/*.html`, `docs/overrides/partials/chart-gap.html` | evaluation charts from `evaluation/*.md`                  |
| `CheckSite.java`        | (a report)                                                          | every page, link, anchor, asset and story of a built site |
| `route-player.test.mjs` | (a report)                                                          | the route player, driven through every stage in jsdom     |

## Algorithm stories

`ExportSiteDemos` uses the same eighteen stops as the README demos (three districts: 01–06 west, 07–12 east, 13–18
south), so every story shares one map. Each story starts from a fixture built to show its algorithm, runs the
algorithm through the test support classes, and checks every stage with `PlanInvariants` (customers served once,
distinct vehicles within capacity, library cost equal to the independent cost). `RenderSite` validates every stage again
without the library before writing it.

Where an algorithm accepts several moves in one call, the intermediate stages are recorded rather than invented:
Clarke-Wright through a recording local search (it runs on every route a merge changes; the recorded merges must
rebuild exactly the returned plans), 2-opt and Or-opt through a recording feasibility checker (each first-improvement
move that lowers the cost; the last one must equal the returned route). The other stories show the input and the
result of one `apply` call.

| Story            | Algorithm                            | Stages | Cost                  |
|------------------|--------------------------------------|--------|-----------------------|
| `pipeline`       | the README improvement run           | 6      | 2,596 → 1,150         |
| `clarke-wright`  | Clarke-Wright with 2-opt             | 18     | 3,586 → 1,130         |
| `insertion`      | cheapest and regret insertion        | 3      | 1,034 → 1,150 / 1,130 |
| `two-opt`        | 2-opt                                | 13     | 1,696 → 1,150         |
| `or-opt`         | Or-opt                               | 6      | 1,230 → 1,130         |
| `exchange`       | exchange                             | 2      | 1,444 → 1,260         |
| `relocate`       | relocate                             | 2      | 1,314 → 1,174         |
| `two-opt-star`   | 2-opt*                               | 2      | 1,100 → 750           |
| `destroy-repair` | destroy and repair                   | 2      | 1,328 → 1,228         |
| `merge`          | merge                                | 2      | 1,690 → 1,174         |
| `balance`        | node balance                         | 2      | 1,244 → 1,194         |
| `k-medoids`      | k-medoids                            | 2      | 2,036 → 1,430         |
| `alns`           | ALNS, seed 7, 1,500 iterations       | 2      | 1,810 → 1,130         |
| `zones`          | Clarke-Wright without and with zones | 3      | 1,420 / 1,440         |

## Regenerating the website assets

From the repository root, with the classpath of the README section above:

```bash
java -cp "$CP" docs/demo/ExportRoutingDemo.java target/routing-demo.json
java -cp "$CP" docs/demo/ExportSiteDemos.java target/site-demos.json
java -cp "$CP" docs/demo/RenderSite.java target/routing-demo.json target/site-demos.json
java docs/demo/Diagrams.java
java docs/demo/Charts.java
```

`RenderSite` writes indexed PNGs (128-colour palettes, maximum compression): Java's image I/O has no WebP writer.
Then build and check the site with `docs/build-site.sh`. The route-player test is JavaScript, like the player it tests,
and runs on Node with jsdom (see the header of `route-player.test.mjs`).

The brand assets in `docs/assets/brand/` (the mark, the favicon, the 1200 × 630 social card and the touch icon) and
the self-hosted Overpass fonts in `docs/assets/fonts/` (SIL Open Font License, `OFL.txt`) are committed as they are.
