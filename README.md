# lilium-optimization

Vehicle-routing and plan-optimization heuristics for Java, maintained
by [Lilium Software](https://github.com/liliumsoftware).

The library is a **framework of abstract algorithm templates**. You implement a handful of small interfaces against your
own entities (stops, routes, vehicles) and a cost source, and the library supplies construction, improvement, assignment
and partitioning heuristics that operate on them. The few concrete classes are self-contained utilities: a GeoJSON
model and an OSRM HTTP client for obtaining travel-time matrices, the zone splitter, a shelf bin-packing heuristic and
a date-time plan-code generator.

## Goals

- Correct, predictable heuristics with explicit contracts (what is mutated, what is copied, when a move is accepted).
- Domain independence: the library never depends on a persistence layer, a web framework or a specific routing engine.
- Deterministic behaviour so results are reproducible for a given input and configuration.
- Cooperative cancellation and graceful interruption of long-running searches.

## Features

- **Construction**: Clarke-Wright savings with a λ/β parameter sweep and zone locality, partial-fleet re-planning,
  k-medoids seeding, cheapest and regret insertion (the regret is summed over every plan; there is no `k`).
- **Improvement**: 2-opt for closed and open routes, inter-route exchange and relocate (segment moves with neighbour
  limits), destroy-and-repair (large neighbourhood search), route merging and zone-boundary un-merging, load balancing
  by customer count or capacity.
- **Resources**: assignment of vehicles/drivers to routes with relocate / exchange / reassign repair passes, multi-unit
  resources, unlimited fleets, second-dispatch (re-use after return), substitute lookup.
- **Pre-processing**: pre-planning validation, splitting of oversized stops against the smallest or biggest resource,
  partitioning into independent zone groups that are optimized in parallel against one shared fleet.
- **Cost model**: all-pairs cost matrix with nearest-neighbour ranking, zone predicates and medoids; costs are integral
  (e.g. milliseconds), stored as 32-bit cells when they fit and 64-bit cells otherwise.
- **Extras**: a shelf heuristic for packing 3-D boxes into a container, GeoJSON model classes, and an OSRM client
  (`/route`, `/table`).

## Algorithm catalog

| Package        | Class                                                                                  | Purpose                                                                                                          |
|----------------|----------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------|
| `clarkewright` | `AbstractClarkeWrightAlgorithm`                                                        | Parallel, directed savings construction; λ/β grid evaluated in parallel; per-zone parameters under `LOCATION_ZONE`. |
| `clarkewright` | `AbstractPartialClarkeWrightAlgorithm`                                                 | Re-plans freed customers against a restricted part of the fleet to consolidate work.                             |
| `cluster`      | `AbstractKMedoidsAlgorithm`                                                            | Re-seeds plans around their medoids and re-inserts every other customer; repeats until the medoid set is stable. |
| `insertion`    | `AbstractInsertionAlgorithm`                                                           | Cheapest or regret insertion (regret summed over all plans) of unrouted customers into existing plans.           |
| `localsearch`  | `AbstractTwoOptAlgorithm`                                                              | First-improvement 2-opt on a closed tour.                                                                        |
| `localsearch`  | `AbstractOpenTwoOptAlgorithm`                                                          | 2-opt variant for open routes (destination fixed last; reversal plus two relocation moves).                      |
| `optimization` | `AbstractExchangeAlgorithm`                                                            | Swaps customer segments between two routes.                                                                      |
| `optimization` | `AbstractRelocateAlgorithm`                                                            | Moves a customer segment from one route to another, in either direction.                                         |
| `optimization` | `AbstractDestroyRepairAlgorithm`                                                       | Removes the worst-placed chain of customers and re-inserts them with the insertion algorithm.                    |
| `merge`        | `AbstractMergeAlgorithm`                                                               | Fuses two routes when that lowers total cost and resources can still be assigned.                                |
| `merge`        | `AbstractSingleUnMergeAlgorithm`, `AbstractDoubleUnMergeAlgorithm`                     | Separate routes along one or two zone boundaries.                                                                |
| `balance`      | `AbstractNodeBalanceAlgorithm`, `AbstractCapacityBalanceAlgorithm`                     | Even out customer counts or capacity usage between routes.                                                       |
| `assignment`   | `TrackableAssignment` (+ `Infinite…`, `SecondDispatch…`, `TrackableAlternativeFinder`) | Resource-to-route assignment and repair.                                                                         |
| `split`        | `AbstractSplitAlgorithm`, `AbstractBigNodeSplitAlgorithm`                              | Split stops that no single resource can serve.                                                                   |
| `split`        | `ZoneSplitAlgorithm`, `ZoneGroups`                                                     | Group routes/nodes into non-interacting zone groups; run an optimizer over the groups in parallel.               |
| `calculation`  | `PathCostCalculation`                                                                  | Cost matrix, closest-node ranking, zone predicates, medoids.                                                     |
| `validation`   | `ValidationChecker`                                                                    | Partition raw nodes into valid and invalid before planning.                                                      |
| `feasibility`  | `FeasibilityChecker`                                                                   | Per-route feasibility used inside every move (hot path).                                                         |
| `packing`      | `BinPacking`                                                                           | Shelf heuristic for 3-D boxes; reports placements and how many identical boxes fit.                              |
| `routing`      | `RoutingProvider`, GeoJSON model                                                       | OSRM client returning millisecond matrices, durations, distances and route geometry.                             |
| root           | `BaseAlgorithm`, `BaseAlgorithmRunner`                                                 | Cancel/interrupt signals; pipeline skeleton (initialize → plan → finalize).                                      |

## Requirements

|                                   | Minimum | Verified with                          |
|-----------------------------------|---------|----------------------------------------|
| Java (runtime and compile target) | **21**  | OpenJDK 25 (CI builds on 21 and 25)    |
| Maven (via the wrapper)           | 3.9.9   | 3.10.1 (bundled wrapper configuration) |

Runtime dependencies: `org.slf4j:slf4j-api` (always), `tools.jackson.core:jackson-databind` 3.x (only if you use the
`routing` package; declared `optional`). Lombok is compile-time only.

## Maven dependency

The artifact is **not published to Maven Central** at this time. Build and install it locally, then depend on it:

```xml
<dependency>
    <groupId>com.github.liliumsoftware</groupId>
    <artifactId>lilium-optimization</artifactId>
    <version>3.1.0</version>
</dependency>
```

If you use `RoutingProvider` or the GeoJSON classes, also add `tools.jackson.core:jackson-databind` (3.x) to your
project.

## Installation

```bash
git clone https://github.com/liliumsoftware/lilium-optimization.git
cd lilium-optimization
./mvnw clean install          # Linux/macOS
mvnw.cmd clean install        # Windows
```

## Usage

Every algorithm is parameterized by three self-typed interfaces you implement:

| Interface           | Represents                                   | Must provide                                                                                       |
|---------------------|----------------------------------------------|----------------------------------------------------------------------------------------------------|
| `Nodeable<N>`       | a stop (`ORIGIN`, `CUSTOMER`, `DESTINATION`) | unique `getCode()`, `getType()`, optional `getZone()`, deep `copy()`, `equals` by value or by code |
| `Planable<P, N, T>` | route `[ORIGIN, ]CUSTOMER…[, DESTINATION]`   | unique `getCode()`, mutable `getNodes()`, `getTrackable()`, `getCost()`, deep `copy()`             |
| `Trackable<T>`      | a resource (vehicle, driver)                 | `getCode()`, deep `copy()`, `equals` by code and index; optionally `getCount()`, `isReturns()`     |

Then subclass `PathCostCalculation` (supply the all-pairs matrix), `TrackableAssignment` (decide whether a resource fits
a route) and the algorithm templates you need (supply the `getNewPlan`-style factory hooks). A complete, compiling set
of such implementations lives in the test sources under `src/test/java/com/github/liliumsoftware/optimization/support`
(`TestNode`, `TestPlan`, `TestTrackable`, `MatrixCostCalculation`, `TestAssignment`, `TestClarkeWright`, …).

Using those implementations, an end-to-end run looks like this (taken from `PlanningPipelineTest`):

```java
Problems.Problem problem = Problems.capacityConstrained();          // depot, customers, fleet
MatrixCostCalculation calculation = problem.calculation();          // initializeCostMatrix(...) already called
TestAssignment assignment = problem.assignment();

// 1. Construct routes with Clarke-Wright, improving each merged route with 2-opt.
List<TestPlan> plans = new ArrayList<>(new TestClarkeWright(calculation, assignment,
        new TestTwoOpt(calculation, new AlwaysFeasibleChecker()),
        problem.destination(), OptimizationType.NO_RESTRICTION)
        .plan(problem.origin(), problem.customers()));

// 2. Improve between routes.
TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
plans = new ArrayList<>(new TestExchange(calculation, assignment, new RecostingLocalSearch(calculation),
        insertion, ExchangeRelocateType.SIMPLE, 4, 2, true).apply(plans));
plans = new ArrayList<>(new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
        insertion, ExchangeRelocateType.TWO_OPT, 4, 2).apply(plans));
plans = new ArrayList<>(new TestDestroyRepair(calculation, assignment, new RecostingLocalSearch(calculation),
        insertion, 2, 0).apply(plans));
plans = new ArrayList<>(new TestMerge(calculation, assignment, new RecostingLocalSearch(calculation)).apply(plans));
```

Contracts every caller must respect:

- Call `PathCostCalculation#initializeCostMatrix` with **every** node (depots and customers) before any algorithm runs.
- The cost model is integer-valued by design: `calculateCost` and `getCost()` return `long`. Provider cells may be any
  `Number` (`int[][]` from OSRM, `Long[][]`, nested arrays); the matrix is kept as one flat `int[]` when every cell fits
  in 32 bits (enough for about 24.8 days in milliseconds or 2 147 483 km in metres per edge, 4 bytes per cell) and as a
  `long[]` otherwise (8 bytes per cell). Sums over edges are always `long`. Choose an integral unit such as milliseconds
  or metres; a fractional cell like `5.9` would be stored as `5`.
- `copy()` must be a deep copy; moves are built on copies and accepted by comparing costs, so a shallow copy corrupts
  the search.
- `getCost()` must equal the sum of the consecutive edge costs of the *current* `getNodes()`: several moves mutate the
  node list of a copy and compare `getCost()` directly, so a cost cached before the mutation corrupts the search.
- `FeasibilityChecker#getResult` must be free of side effects: it runs on the hot path and the library skips it for
  candidates that cannot win anyway (insertion only checks slots that beat the best one so far).
- The `FeasibilityChecker` judges the routes that insertion builds and the reversals 2-opt tries. Routes built by
  *splicing* are not shown to it: the `SIMPLE` and `TWO_OPT` moves of exchange and relocate, merge, un-merge and the
  Clarke-Wright merges accept a route when its resources can be assigned (and, where costs are compared, the cost
  drops). A rule every route must obey (a load limit, a maximum duration) therefore belongs in the
  `TrackableAssignment#assign` hooks as well, typically by delegating to the same check.
- `LocalSearchAlgorithm#apply` must not modify the plan it is given (return a new plan or the argument itself):
  destroy-repair passes it the plan objects of your list. It should also be *idempotent* (improving its own result
  returns an equal plan, as the 2-opt variants are): after a merge Clarke-Wright re-runs it only on the merged route
  and on routes whose resource changed. Override `needsLocalSearch` to return `true` for a local search that is not.
- Inter-route algorithms mutate the plan list you pass in; pass a mutable `ArrayList` you own. They build every move on
  copies and commit by replacing list elements, so the plan objects you passed in are not modified.
- Equality contract. `Planable#equals` may be value-based, code-based or identity-based (entities with
  framework-managed identity): every search loop terminates on accepted-move progress, never on plan equality. Most
  steps locate a plan by position or identity; a few still look an element of a list up in that same list with
  `equals` (`indexOf`, `contains`, `remove` in insertion, exchange/relocate, merge/un-merge and assignment), which
  works for any of the three as long as two different plans of one run are never equal: plan codes must be unique
  within a run. A `Nodeable` copy must be `equals` to its source (by value or by code), because customers
  are still matched by `equals` when computing unplanned customers and medoids, and customer codes must be unique:
  batches with two customers sharing a code are rejected with `IllegalArgumentException`. `Trackable#equals` must tell
  units apart by code and index; a resource that was never expanded reports index `0`, the index of the first pool unit.
- Zones. Under `OptimizationType.LOCATION_ZONE` the neighbours matrix is taken literally: a zone is **not** its own
  neighbour unless its list names it (`Map.of("Z1", List.of("Z1", "Z2"))`). A `null` zone is unrestricted on either
  side of `isSameZone` / `isNeighbor`; the zone splitter groups two plans if any of their zones (a plan's own zone
  and its customers' zones) lists the other. A customer only moves into a plan whose zone lists the customer's zone:
  insertion checks every customer it places, and the splice moves of exchange and relocate check every stop of the
  moved segment.
- Resource order. The list-based `TrackableAssignment` overloads offer each plan the pool sorted by `comparator(plan)`;
  `InfiniteTrackableAssignment` offers every plan the whole fleet, also sorted by `comparator(plan)`, and never
  withdraws a unit.
- Call `cancel()` to abort (throws `CancelException` inside the loops) or `interrupt()` to stop gracefully. Improvement
  algorithms (local search, exchange/relocate, destroy-repair, merge, balance, k-medoids) return their best result so
  far; construction (Clarke-Wright, insertion) always completes, so an interrupt never leaves customers unplanned. Both
  may be invoked from another thread. A Java thread interrupt of the planning thread counts as a cancel too,
  including while a zone-grouped run (`apply(plans, maxSplitCount)`) waits for its groups on pool threads.
- Overridden acceptance hooks (`compare…` in assignment, exchange/relocate and destroy-repair) must accept *strict*
  improvements only. A hook that accepts ties cannot loop forever, though: assignment repair, exchange/relocate and
  destroy-repair stop at a cap (100 000 accepted moves or passes, logged at WARN).
- Cost and resources. If a plan's cost does not depend on the resource it is assigned (the usual case: the cost is
  the sum of the matrix edges), override `isCostIndependentOfResources()` of the exchange and relocate templates to
  return `true`: candidates are then judged by cost before the fleet is re-assigned, which skips the expensive
  assignment for almost every candidate. Leave the default when a slower or dearer vehicle changes the cost.

Cost models can opt into edge-sum evaluation through <code>isEdgeAdditive()</code>. The default is false.

Route-changing templates expose <code>isRouteFeasible</code> for stop and resource changes.

Insertion and 2-opt use directed edge deltas when the cost model declares edge additivity.

Fleet assignment supports optional augmenting-path matching and exact idle-unit detection.

<code>AbstractAlnsAlgorithm</code> combines destroy and repair operators with seeded selection and configurable acceptance.

Or-opt moves a short segment within a route and checks its edge cost and feasibility.

2-opt* exchanges the customer tails of two routes, preserving each origin and destination.

Set <code>savingsNeighbors()</code> to a positive limit for a granular savings list. The default considers every pair.

The Clarke-Wright <code>isMergeable(first, second)</code> hook can reject a pair before assigning the fleet.

## Package structure

```
com.github.liliumsoftware.optimization
├── BaseAlgorithm, BaseAlgorithmRunner, OptimizationType
├── assignment      resource assignment and repair
├── balance         load balancing
├── calculation     cost matrix (CostCalculation, PathCostCalculation)
├── clarkewright    savings construction
├── cluster         k-medoids
├── domain          Nodeable, Planable, Trackable, Bin, Container, …
├── exception       CancelException, PlanningException, ObjectError
├── feasibility     FeasibilityChecker, FeasibilityResult
├── generator       plan code generation
├── insertion       cheapest / regret insertion
├── localsearch     2-opt
├── merge           merge / un-merge
├── optimization    exchange, relocate, destroy-repair
├── packing         bin packing
├── routing         OSRM client and GeoJSON model
├── split           node splitting, zone grouping
└── validation      pre-planning validation
```

## Algorithm complexity

n = customers, m = routes, k = `chain`, c = cost of one feasibility check. Figures describe one pass; most algorithms
restart after each accepted move and run to a local fixed point, so total time depends on how many improvements exist.

| Algorithm                                          | Per pass                                                                                                                 |
|----------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------|
| `PathCostCalculation#initializeCostMatrix`         | O(n² log n) time; O(n²) space: 4 or 8 bytes per matrix cell plus one ranking reference per cell                          |
| Clarke-Wright savings                              | O(n² log n) to build and sort savings; each saving finds its two routes in O(1); each merge attempt copies the plan list and runs one assignment; an accepted merge runs the local search on the routes it changed |
| Cheapest insertion of one customer                 | O(m · n · c) with a plan copy per probed slot                                                                            |
| 2-opt (closed/open)                                | O(n²) reversals per pass, each recosted in O(n)                                                                          |
| Exchange / relocate                                | about n² start pairs in two orientations and up to n² · k candidates per scan (n² · k² with `cross`), each copying all plans and running one assignment (skipped for candidates that do not lower the cost when `isCostIndependentOfResources()` is `true`); `neighbors` prunes targets |
| Destroy-and-repair                                 | O(n · k) destroyed chains per pass, each repaired by insertion                                                           |
| Merge                                              | O(m²) candidate fusions per pass                                                                                         |
| Assignment repair (relocate / exchange / reassign) | relocate and exchange: O(m²) pairs per pass, each probe copying all m plans; reassign: one probe per plan and idle unit; each repeats until no change |
| `BinPacking#pack`                                  | O(b · rows) for b boxes: a row scans the unplaced boxes until its remaining length cannot take the smallest one          |
| `BinPacking#getCount`                              | O(log k) packings for an answer of k                                                                                     |

## Build

```bash
./mvnw clean verify              # checkstyle, compile, tests, enforcer, JAR + sources + Javadoc JAR
./mvnw clean verify -Pcoverage   # + JaCoCo report in target/site/jacoco; fails below the coverage minimums
./mvnw verify -Panalysis         # + SpotBugs, PMD and copy-paste detection; any finding fails the build
./mvnw clean test-compile -Perrorprone      # compile main and test sources with Error Prone
./mvnw test -Pmutation           # + PIT mutation testing, report under target/pit-reports (takes several minutes)
./mvnw verify -Papi-compat -DskipTests      # Revapi: public API against the last release (see below)
./mvnw verify -Pdependency-check -DskipTests  # OWASP Dependency-Check (needs NVD_API_KEY in the environment)
./mvnw javadoc:javadoc           # API docs under target/reports/apidocs
./mvnw checkstyle:check          # style check alone (it also runs in every build, in the validate phase)
```

Every build enforces Maven ≥ 3.9.9 and JDK ≥ 21, dependency convergence, an explicit version for every plugin, and
a ban on logging backends, legacy logging APIs and JUnit 4 outside test scope (a library must not choose its
consumers' logging). Every violation of `checkstyle.xml` fails the build, for main and test sources alike: the rules
are Google's Checkstyle configuration adapted to this project (4-space indentation, 120-column lines, imports grouped
as third-party, then `java`/`javax`, then static, no unused imports, Javadoc with every `@param` and `@return` on main
sources; in tests only the fixtures' methods may go undocumented). The Javadoc is generated from delomboked sources,
so members Lombok generates appear in it, and any other `doclint` finding (broken reference, malformed HTML) fails the
build. The compiler runs with every lint category except annotation processing (`-Xlint:all,-processing`).
`.editorconfig` carries the matching IntelliJ settings, so reformatting in IntelliJ keeps the build green. Archives are
reproducible (`project.build.outputTimestamp`). A test JVM that runs longer than 20 minutes is stopped, so a search
loop that no longer terminates fails the build instead of hanging it.

The opt-in profiles keep the default build fast and its dependency set small; none of their tools reaches the published
artifact, whose only runtime dependencies are SLF4J and, optionally, Jackson.

| Profile            | Tool                                            | Configuration                                                                                |
|--------------------|-------------------------------------------------|----------------------------------------------------------------------------------------------|
| `coverage`         | JaCoCo                                          | minimums in `jacoco.minimum.line` / `jacoco.minimum.branch` (`pom.xml`)                      |
| `analysis`         | SpotBugs (effort Max, every priority), PMD, CPD | `spotbugs-exclude.xml` and `pmd-ruleset.xml` list each deliberate exception with its reason  |
| `errorprone`       | Error Prone (forked compiler)                   | checks that contradict a deliberate convention are switched off in the profile, with reasons |
| `mutation`         | PIT                                             | `-Dpit.threads=N` for more workers                                                           |
| `api-compat`       | Revapi against `api.baseline.version`           | `revapi.json` holds the justified differences since that release                             |
| `dependency-check` | OWASP Dependency-Check                          | fails on CVSS ≥ 7; needs an NVD API key in `NVD_API_KEY`                                     |
| `benchmark`        | JMH                                             | sources in `src/jmh/java` (see Benchmarks)                                                   |

The artifact is not on Maven Central, so the API check needs the baseline release in the local repository once:

```bash
git worktree add ../lilium-optimization-3.1.0 v3.1.0
(cd ../lilium-optimization-3.1.0 && ./mvnw install -DskipTests)
./mvnw verify -Papi-compat -DskipTests
```

## Testing

```bash
./mvnw test
./mvnw test -Dtest=ClarkeWrightAlgorithmTest
```

The suite (JUnit Jupiter 6, AssertJ) is deterministic throughout. It checks algorithm behaviour with oracles that
are independent of the library: a Manhattan-distance oracle computed from coordinates (`PlanInvariants`), an
explicit-matrix oracle for asymmetric and non-metric costs, brute-force enumeration on small instances (true optimum
for ordering, exhaustive neighbourhoods for "this result is a local optimum"), and reference re-implementations where
an optimisation must not change a result. Around them sit hand-verifiable fixtures with the arithmetic in comments,
seeded property sweeps, an end-to-end pipeline test and a loopback fake OSRM server. Mutation testing with PIT is
available as the opt-in `mutation` profile (see Build).

## Benchmarks

JMH benchmarks live in `src/jmh/java`, outside the test suite, and are only compiled by the `benchmark` profile:

```bash
./mvnw -Pbenchmark test-compile exec:exec@jmh                                  # everything (long)
./mvnw -Pbenchmark test-compile exec:exec@jmh -Djmh.args="ClarkeWright -p customers=100,500 -prof gc"
```

They cover the cost matrix (build, route cost, closest-node rank), Clarke-Wright (savings generation and sorting, the
merge walk alone, the construction with 2-opt) from 10 to 1 000 customers, 2-opt on routes of 10 to 200 stops,
cheapest and regret insertion, and each inter-route algorithm and the whole pipeline. The instances are seeded
(`BenchmarkProblems`), so two builds are always measured on identical data; run them on a quiet machine and compare
like with like (same JDK, same flags), because the absolute numbers depend on the hardware.

`SolutionReport` (same source set) is the companion for solution *quality*: it runs every configuration over a grid of
seeded instances and prints customers served, routes, independently recomputed cost and a digest of each solution, so
the output of two builds can be compared with `diff`:

```bash
./mvnw -q -Pbenchmark test-compile dependency:build-classpath -Dmdep.includeScope=test -Dmdep.outputFile=target/cp.txt
java -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
    com.github.liliumsoftware.optimization.benchmark.SolutionReport 20 20,50,100
```

## Maven Wrapper

The repository ships the Maven Wrapper 3.3.4 (`only-script` type: no binary JAR is committed). `./mvnw` downloads Apache
Maven 3.10.1 on first use into `~/.m2/wrapper` and verifies its SHA-256 (`distributionSha256Sum` in
`.mvn/wrapper/maven-wrapper.properties`). No global Maven installation is required.

To upgrade the wrapped Maven version, change `distributionUrl` and `distributionSha256Sum` together.

## Contributing

1. Fork and create a branch from `develop` named `feature/<short-description>` (or `hotfix/<short-description>` from
   `main`).
2. Keep one logical change per branch; include tests and Javadoc with the change.
3. Run `./mvnw clean verify` before opening a pull request.
4. Use single-line, Conventional-Commit style messages: `feat: …`, `fix: …`, `test: …`, `docs: …`, `build: …`,
   `refactor: …`, `chore: …`.
5. Public behaviour changes must update the README and Javadoc in the same change.

## Git Flow

| Branch          | Purpose                                                                                                |
|-----------------|--------------------------------------------------------------------------------------------------------|
| `main`          | released versions only; every commit on `main` is a release or hotfix merge and carries a `vX.Y.Z` tag |
| `develop`       | integration branch for the next release                                                                |
| `feature/*`     | one coherent feature, branched from and merged back into `develop`                                     |
| `release/X.Y.Z` | stabilization of a release, branched from `develop`, merged into `main` and back into `develop`        |
| `hotfix/*`      | fixes to a released version, branched from `main`, merged into `main` and `develop`                    |

## Release procedure

Releases use the [Maven Release Plugin](https://maven.apache.org/maven-release/maven-release-plugin/) on a Git Flow
release branch. The plugin is configured to tag as `vX.Y.Z`, to **not push** and to **not deploy**; those steps are
deliberate manual actions.

```bash
git checkout -b release/1.0.0 develop
./mvnw release:prepare          # checks the tree is clean, runs `clean verify`, sets 1.0.0 in the POM,
                                #  commits "chore: prepare release v1.0.0", tags v1.0.0, sets 1.0.1-SNAPSHOT
                                #  and commits "chore: prepare for next development iteration"
./mvnw release:perform          # checks out tag v1.0.0 from the local repository and runs `verify` on it
git checkout main && git merge --no-ff v1.0.0      # the tagged release, not the branch (it already holds the snapshot)
git checkout develop && git merge --no-ff release/1.0.0
git branch -d release/1.0.0
```

Pushing branches/tags and publishing artifacts to a repository require explicit configuration (`distributionManagement`,
credentials) that this project does not ship.

## Versioning

Semantic Versioning (`MAJOR.MINOR.PATCH`): a new backward-compatible capability bumps MINOR, a backward-compatible fix
bumps PATCH, a breaking public API change bumps MAJOR. Tags are `vX.Y.Z`. The latest release is `3.1.0`; development
continues on `develop` as `3.2.0-SNAPSHOT` (new protected hooks and public methods).
lists what changes between releases, behaviour changes first.

## Thread-safety

Every class in the library is safe to share between threads. The guarantees, by class family:

| Classes                                                                                                                      | Guarantee                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
|------------------------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| All `Abstract*Algorithm` templates, `LocalSearchAlgorithm`, `ZoneSplitAlgorithm`, `BinPacking`, `TrackableAlternativeFinder` | No mutable instance state beyond the two signal flags below; one instance may run concurrently on independent inputs. The plan lists you pass in are mutated, so never share one input list between concurrent runs. The zone-group entry points (`apply(plans, maxSplitCount)`) run their groups in parallel (see `ZoneGroups`).                                                                                                                                                                                                                                                                                          |
| `DateTimePlanCodeGenerator`                                                                                                  | Thread-safe. It keeps the timestamp of the last code it generated in an atomic reference, so the codes one instance generates are distinct and increasing even when the clock has not advanced between two calls; share one instance per process.                                                                                                                                                                                                                                                                                                                                                                          |
| `BaseAlgorithm#cancel()` / `interrupt()`                                                                                     | Volatile flags, safe to raise from any thread. They are scoped to the instance: cancelling stops every run in progress on that instance, and the flags are never reset. Use one set of algorithm instances per planning run when runs must be cancellable independently (this is what `BaseAlgorithmRunner` subclasses normally do).                                                                                                                                                                                                                                                                                       |
| `AbstractPartialClarkeWrightAlgorithm`                                                                                       | Its restricted resource pool is per call and is handed explicitly to the parallel λ/β sweep workers; concurrent `apply` calls on one instance cannot see each other's pool.                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| `PathCostCalculation`                                                                                                        | The matrix and the ranking are built privately and published together as one immutable snapshot through a single volatile reference. `initializeCostMatrix` may run at any time while other threads query; a single query (one edge cost, one ranking) sees the complete old state or the complete new one, never a mix. A query that reads several edges (`calculateCost(plan)`, `getMedoid`, `calculateMedoidToOthersCost`) reads the snapshot per edge, so re-initializing while it runs may mix both matrices or fail on a code the new matrix lacks: do not re-initialize while algorithms are using the calculation. |
| `TrackableAssignment`                                                                                                        | Each `assign…` call copies the pool into a private working list; the pool reference is volatile and the second-dispatch mutators are synchronized. `getTrackables()` is unmodifiable. Zone groups run against one fleet through `ZoneGroups`: first in parallel, each group limited to the units its own plans hold, then one after the other in input order with access to the idle units, so no unit is ever booked twice and the result does not depend on thread timing.                                                                                                                                               |
| `ValidationChecker`, `AbstractBigNodeSplitAlgorithm`                                                                         | Stateful by design (they publish results through getters). Entry points are synchronized, results are built completely before publication, and the getters return unmodifiable lists / snapshots; `ValidationChecker` publishes its valid and invalid lists together through one volatile reference, and `AbstractBigNodeSplitAlgorithm` records the plans of a call only once the call has completed and never hands out a unit consumed by an earlier call. Use one instance per run when you need several results side by side. Read both lists of one validation run together with `ValidationChecker#getPartition()`; the two separate getters can straddle a concurrent `validate`.                                                                                         |
| `RoutingProvider`                                                                                                            | One thread-safe `HttpClient` per provider, per-thread coordinate formatter; usable from any thread. `AutoCloseable`; a caller-supplied client is never closed by the provider. Every call is bounded by a request timeout covering the whole exchange, response body included: 30 s by default, any duration you pass, or none with `NO_REQUEST_TIMEOUT`. A response body is read into memory up to the response limit (512 MiB by default, configurable, `NO_RESPONSE_LIMIT` for none); a larger answer ends the call with a `RoutingException`. Text quoted from the server in exception messages and logs is truncated.                                                                                                                                                       |
| GeoJSON model (`Point`, `LngLatAlt`, `Geometry`, `Crs`, …), `InsertionCandidate`, records                                    | Value objects. Records are immutable; `InsertionCandidate` (Lombok `@Data`, final fields) is shallowly immutable — the plans it references are mutable. The GeoJSON beans have setters for Jackson binding: treat them as immutable after construction/deserialization, or confine mutation to one thread.                                                                                                                                                                                                                                                                                                                 |

Your own `Nodeable`/`Planable`/`Trackable` implementations must honour the same rule: the library mutates only the
copies it creates through `copy()`, so `copy()` must return an independent object.

## Known limitations

- Heuristics, not exact methods: every algorithm returns a feasible solution that is at best a local optimum of its
  own neighbourhood and depends on input order and parameters. Nothing here proves or claims a global optimum.
- Clarke-Wright is the parallel savings algorithm in its directed form: a saving joins the route that ends at one
  customer to the route that begins at another and never reverses a route, which is right for asymmetric costs and,
  on symmetric ones, forgoes the tail-to-tail joins of the undirected textbook version (the local search reorders
  the merged route instead).
- Clarke-Wright merges every saving whose routes can still be assigned a resource, including zero and negative savings:
  fewer routes are preferred over cost (λ and β only change the order in which merges are tried). With open routes,
  routes without an origin stop, λ > 1 or non-metric matrices a merge may therefore raise the total cost. Override
  `isMergeable` to keep only positive savings.
- A fleet that cannot serve every customer leaves customers out: Clarke-Wright drops the routes that get no resource
  (recover them with `getUnplannedNodes`). It retries savings that were refused while every unit was taken, which
  serves more customers on tight fleets than a single walk, but it is still a greedy packing.
- Resource assignment is greedy with repair passes, not a maximum matching: it can fail to assign a plan set for
  which an assignment exists that needs two or more simultaneous hand-overs, and the search then treats that
  candidate as not servable.
- Zone-grouped runs (`apply(plans, maxSplitCount)`) trade quality for parallelism: a group is given a second pass
  with the idle units only when a cheap per-plan test sees that it wanted one, so a grouped run can stop short of
  what the same optimizer finds on all plans as one group. The result is always valid.
- K-medoids returns its best round (most customers served, then lowest cost), which may still serve fewer customers
  than its input (recover them with `getUnplannedNodes`).
- `RoutingProvider` targets the OSRM HTTP API response shape; other routing engines need their own client. One
  unroutable pair fails the whole matrix request, and the request URL grows with the number of points (no chunking).
- Costs are integral `long`s; a fractional provider cell is truncated. Savings are computed in `double`, exact for
  costs below 2⁵³.

## Documentation

- Javadoc: `./mvnw javadoc:javadoc` → `target/reports/apidocs/index.html`

## License

Apache License, Version 2.0 — see `LICENSE`.
