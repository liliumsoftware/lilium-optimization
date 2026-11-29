/*
 * Copyright the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.ToIntFunction;

/**
 * Measures the opt-in assignment options of {@link TrackableAssignment} against the default on seeded instance
 * families where the greedy step is known to struggle: {@code isAugmentingPathRepair} (augmenting-path matching after a
 * greedy refusal) and {@code isExactIdleUnitDetection} (exact idle-unit test for zone groups).
 *
 * <p>Families (customers uniform in a square, one customer = one unit of load):
 * <ul>
 * <li>{@code hetero-bestfit}: heterogeneous fleet (capacities 5, 8, 12, 16), smallest fitting unit first, a quarter of
 * spare capacity. The fit relation is nested, so greedy best fit already assigns whenever possible: the control.</li>
 * <li>{@code hetero-largest}: the same fleet, largest unit first.</li>
 * <li>{@code tight-largest}: largest unit first, only 5 % spare capacity.</li>
 * <li>{@code regions-bestfit}: four angular regions; each unit may serve two adjacent regions only (a non-nested
 * relation), smallest fitting unit first.</li>
 * </ul>
 * Scenarios: {@code cw} (Clarke-Wright with 2-opt), {@code pipeline} (Clarke-Wright, exchange, relocate, merge) on
 * every family, and on a zoned variant of {@code regions-bestfit} (routes never mix regions) an exchange from one
 * common Clarke-Wright start, zone-grouped ({@code apply(plans, 4)}) and ungrouped.
 *
 * <p>Per run it prints the plan-set assignment calls ({@code assign(List)}, {@code assign(List, List)},
 * {@code assignGreedy}, {@code assignAndExchange}, {@code assignWithTrackables(List, List)}; outermost calls only)
 * and their success rate, the customers served, the routes, the total cost recomputed by {@link PlanInvariants}, the
 * calls of both {@code assign} hooks, the zone groups granted a second pass, the wall time and the bytes allocated by
 * all live threads (an approximation: threads that end during the run are not counted), followed by per-configuration
 * means and a count of instances better / worse than the default. Usage:
 * {@code java … AssignmentReport [seeds] [sizes, comma separated]} (defaults 8 seeds; 50, 100 customers). A warm-up
 * pass runs first, unrecorded.
 */
public final class AssignmentReport {

    private static final int SPAN = BenchmarkProblems.SPAN;
    private static final int[] CAPACITIES = {5, 8, 12, 16};
    private static final int REGIONS = 4;

    private AssignmentReport() {
    }

    /**
     * Runs the report.
     *
     * @param args optional seed count and comma-separated customer counts
     */
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 8;
        String[] sizes = (args.length > 1 ? args[1] : "50,100").split(",");
        warmUp();
        Map<String, Summary> summaries = new LinkedHashMap<>();
        for (String size : sizes) {
            int n = Integer.parseInt(size.trim());
            for (Family family : Family.values()) {
                for (long seed = 1; seed <= seeds; seed++) {
                    Instance instance = Instance.of(family, seed, n, false);
                    for (Config config : List.of(Config.DEFAULT, Config.AUGMENTING)) {
                        record(summaries, "cw", family.label, n, seed, config, measure(instance, config,
                                (assignment, calculation) -> clarkeWright(instance, calculation, assignment)));
                        record(summaries, "pipeline", family.label, n, seed, config, measure(instance, config,
                                (assignment, calculation) -> pipeline(instance, calculation, assignment)));
                    }
                }
            }
            for (long seed = 1; seed <= seeds; seed++) {
                Instance instance = Instance.of(Family.REGIONS_BESTFIT, seed, n, true);
                MatrixCostCalculation start = instance.calculation();
                List<TestPlan> plans = new TestClarkeWright(start, instance.assignment(Config.DEFAULT),
                        Algorithms.twoOpt(start), instance.destination, OptimizationType.LOCATION_ZONE)
                        .plan(instance.origin, instance.customers);
                for (Config config : Config.values()) {
                    record(summaries, "zoned-exchange-grouped", "regions-zoned", n, seed, config, measure(instance,
                            config, (assignment, calculation) -> exchange(calculation, assignment, plans, REGIONS)));
                    if (!config.exact) {
                        record(summaries, "zoned-exchange-single", "regions-zoned", n, seed, config, measure(
                                instance, config, (assignment, calculation) -> exchange(calculation, assignment,
                                        plans, 1)));
                    }
                }
            }
        }
        print(summaries);
    }

    /**
     * Runs every scenario once on a small instance, unrecorded, so the first measured runs are not dominated by
     * class loading and JIT compilation.
     */
    private static void warmUp() {
        for (Family family : Family.values()) {
            Instance instance = Instance.of(family, 0, 40, false);
            for (Config config : Config.values()) {
                measure(instance, config, (assignment, calculation) -> pipeline(instance, calculation, assignment));
            }
        }
        Instance zoned = Instance.of(Family.REGIONS_BESTFIT, 0, 80, true);
        MatrixCostCalculation start = zoned.calculation();
        List<TestPlan> plans = new TestClarkeWright(start, zoned.assignment(Config.DEFAULT), Algorithms.twoOpt(start),
                zoned.destination, OptimizationType.LOCATION_ZONE).plan(zoned.origin, zoned.customers);
        for (Config config : Config.values()) {
            measure(zoned, config, (assignment, calculation) -> exchange(calculation, assignment, plans, REGIONS));
        }
    }

    // ---------------------------------------------------------------- scenarios

    private static List<TestPlan> clarkeWright(Instance instance, MatrixCostCalculation calculation,
            MeasuredAssignment assignment) {
        return new ArrayList<>(new TestClarkeWright(calculation, assignment, Algorithms.twoOpt(calculation),
                instance.destination, instance.type()).plan(instance.origin, instance.customers));
    }

    private static List<TestPlan> pipeline(Instance instance, MatrixCostCalculation calculation,
            MeasuredAssignment assignment) {
        List<TestPlan> plans = clarkeWright(instance, calculation, assignment);
        plans = new ArrayList<>(new TestExchange(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN, true).apply(plans));
        plans = new ArrayList<>(new TestRelocate(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN).apply(plans));
        return new ArrayList<>(new TestMerge(calculation, assignment, Algorithms.twoOpt(calculation)).apply(plans));
    }

    private static List<TestPlan> exchange(MatrixCostCalculation calculation, MeasuredAssignment assignment,
            List<TestPlan> start, int maxSplitCount) {
        List<TestPlan> plans = new ArrayList<>(start.stream().map(TestPlan::copy).toList());
        return new ArrayList<>(new TestExchange(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN, true).apply(plans, maxSplitCount));
    }

    // ---------------------------------------------------------------- measurement

    private static Result measure(Instance instance, Config config, Scenario scenario) {
        MatrixCostCalculation calculation = instance.calculation();
        MeasuredAssignment assignment = instance.assignment(config);
        long bytes = allocatedBytes();
        long start = System.nanoTime();
        List<TestPlan> plans = scenario.run(assignment, calculation);
        final long nanos = System.nanoTime() - start;
        bytes = allocatedBytes() - bytes;
        return new Result(assignment.setCalls.get(), assignment.setSuccesses.get(),
                PlanInvariants.customersOf(plans).size(), plans.size(), PlanInvariants.referenceTotalCost(plans),
                assignment.hookCalls.get(), assignment.secondPasses.get(), nanos / 1e6, bytes,
                instance.isValid(plans));
    }

    /**
     * Bytes allocated so far by all live threads (the Clarke-Wright sweep and zone groups run on pool threads).
     */
    private static long allocatedBytes() {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long total = 0;
        for (long bytes : bean.getThreadAllocatedBytes(bean.getAllThreadIds())) {
            total += Math.max(bytes, 0);
        }
        return total;
    }

    private static void record(Map<String, Summary> summaries, String scenario, String family, int n, long seed,
            Config config, Result result) {
        System.out.printf(Locale.ROOT, "RUN %-24s %-16s n=%-4d seed=%-3d %-10s calls=%-6d ok=%-6d served=%-4d"
                        + " routes=%-3d cost=%-8d hooks=%-9d pass2=%-2d valid=%s ms=%.1f MB=%.1f%n", scenario, family,
                n, seed, config.label, result.calls, result.successes, result.served, result.routes, result.cost,
                result.hooks, result.secondPasses, result.valid, result.ms, result.bytes / 1e6);
        String key = scenario + " " + family + " n=" + n;
        Summary summary = summaries.computeIfAbsent(key + " " + config.label, k -> new Summary());
        summary.add(result);
        if (config != Config.DEFAULT) {
            Result reference = summaries.get(key + " " + Config.DEFAULT.label).last;
            summary.compare(result, reference);
        }
    }

    private static void print(Map<String, Summary> summaries) {
        System.out.printf(Locale.ROOT, "%n%-52s %4s %8s %6s %7s %6s %10s %10s %5s %8s %8s %13s %13s %5s%n",
                "scenario family size config (means)", "runs", "calls", "ok%", "served", "routes", "cost", "hooks",
                "pass2", "ms", "MB", "served +/-", "cost -/+", "valid");
        for (var entry : summaries.entrySet()) {
            Summary s = entry.getValue();
            System.out.printf(Locale.ROOT, "AVG %-48s %4d %8.0f %6.1f %7.2f %6.2f %10.0f %10.0f %5.2f %8.1f %8.1f"
                            + " %13s %13s %5s%n", entry.getKey(), s.runs, s.calls / s.runs,
                    s.calls == 0 ? 100.0 : 100.0 * s.successes / s.calls, s.served / s.runs, s.routes / s.runs,
                    s.cost / s.runs, s.hooks / s.runs, s.secondPasses / s.runs, s.ms / s.runs, s.bytes / s.runs / 1e6,
                    s.compared ? s.moreServed + "/" + s.lessServed : "-",
                    s.compared ? s.lowerCost + "/" + s.higherCost : "-", s.invalid == 0 ? "yes" : "NO");
        }
    }

    // ---------------------------------------------------------------- model

    /**
     * The configurations measured: the two opt-in hooks, each on or off.
     */
    private enum Config {
        DEFAULT("default", false, false),
        AUGMENTING("augment", true, false),
        EXACT("exact", false, true),
        BOTH("aug+exact", true, true);

        private final String label;
        private final boolean augmenting;
        private final boolean exact;

        Config(String label, boolean augmenting, boolean exact) {
            this.label = label;
            this.augmenting = augmenting;
            this.exact = exact;
        }
    }

    /**
     * The instance families.
     */
    private enum Family {
        HETERO_BESTFIT("hetero-bestfit", 1.25, false, false),
        HETERO_LARGEST("hetero-largest", 1.25, true, false),
        TIGHT_LARGEST("tight-largest", 1.05, true, false),
        REGIONS_BESTFIT("regions-bestfit", 1.25, false, true);

        private final String label;
        private final double slack;
        private final boolean largestFirst;
        private final boolean regions;

        Family(String label, double slack, boolean largestFirst, boolean regions) {
            this.label = label;
            this.slack = slack;
            this.largestFirst = largestFirst;
            this.regions = regions;
        }
    }

    /**
     * One scenario run against a fresh assignment and cost model.
     */
    @FunctionalInterface
    private interface Scenario {
        List<TestPlan> run(MeasuredAssignment assignment, MatrixCostCalculation calculation);
    }

    /**
     * What one run produced.
     */
    private record Result(long calls, long successes, int served, int routes, long cost, long hooks,
                          long secondPasses, double ms, long bytes, boolean valid) {
    }

    /**
     * Running sums for one scenario, family, size and configuration.
     */
    private static final class Summary {
        private int runs;
        private double calls;
        private double successes;
        private double served;
        private double routes;
        private double cost;
        private double hooks;
        private double secondPasses;
        private double ms;
        private double bytes;
        private int invalid;
        private boolean compared;
        private int moreServed;
        private int lessServed;
        private int lowerCost;
        private int higherCost;
        private Result last;

        void add(Result result) {
            runs++;
            calls += result.calls;
            successes += result.successes;
            served += result.served;
            routes += result.routes;
            cost += result.cost;
            hooks += result.hooks;
            secondPasses += result.secondPasses;
            ms += result.ms;
            bytes += result.bytes;
            invalid += result.valid ? 0 : 1;
            last = result;
        }

        void compare(Result result, Result reference) {
            compared = true;
            moreServed += result.served > reference.served ? 1 : 0;
            lessServed += result.served < reference.served ? 1 : 0;
            lowerCost += result.served == reference.served && result.cost < reference.cost ? 1 : 0;
            higherCost += result.served == reference.served && result.cost > reference.cost ? 1 : 0;
        }
    }

    /**
     * A seeded instance: depot in the middle, customers uniform in the square, a heterogeneous fleet.
     */
    private static final class Instance {
        private final Family family;
        private final boolean zoned;
        private final TestNode origin = TestNode.origin("O", 0, 0);
        private final TestNode destination = TestNode.destination("D", 0, 0);
        private final List<TestNode> customers = new ArrayList<>();
        private final List<TestTrackable> fleet = new ArrayList<>();
        /**
         * Per unit code, the regions it may serve (bit mask); every region without the regions rule.
         */
        private final Map<String, Integer> regionsOf = new LinkedHashMap<>();

        private Instance(Family family, boolean zoned) {
            this.family = family;
            this.zoned = zoned;
        }

        static Instance of(Family family, long seed, int n, boolean zoned) {
            Instance instance = new Instance(family, zoned);
            Random random = new Random(seed * 31 + family.ordinal());
            for (int i = 0; i < n; i++) {
                int x = random.nextInt(SPAN) - SPAN / 2;
                int y = random.nextInt(SPAN) - SPAN / 2;
                instance.customers.add(TestNode.customer("C" + i, "R" + region(x, y), x, y, 1));
            }
            int capacity = 0;
            for (int u = 0; capacity < n * family.slack; u++) {
                int size = CAPACITIES[random.nextInt(CAPACITIES.length)];
                instance.fleet.add(new TestTrackable("T" + u, size));
                instance.regionsOf.put("T" + u, family.regions ? (1 << (u % REGIONS)) | (1 << ((u + 1) % REGIONS))
                        : (1 << REGIONS) - 1);
                capacity += size;
            }
            return instance;
        }

        private static int region(int x, int y) {
            double angle = Math.atan2(y, x) + Math.PI;
            return Math.min(REGIONS - 1, (int) (angle / (2 * Math.PI) * REGIONS));
        }

        OptimizationType type() {
            return zoned ? OptimizationType.LOCATION_ZONE : OptimizationType.NO_RESTRICTION;
        }

        MatrixCostCalculation calculation() {
            Map<String, List<String>> neighbours = new LinkedHashMap<>();
            for (int r = 0; r < REGIONS; r++) {
                neighbours.put("R" + r, List.of("R" + r));
            }
            MatrixCostCalculation calculation = zoned ? new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                    neighbours) : new MatrixCostCalculation();
            List<TestNode> nodes = new ArrayList<>(List.of(origin));
            nodes.addAll(customers);
            nodes.add(destination);
            calculation.initializeCostMatrix(nodes);
            return calculation;
        }

        boolean fits(TestPlan plan, TestTrackable unit) {
            if (!CapacityRules.fits(plan, unit)) {
                return false;
            }
            int allowed = regionsOf.get(unit.getCode());
            for (TestNode customer : plan.getCustomers()) {
                if ((allowed & (1 << Integer.parseInt(customer.getZone().substring(1)))) == 0) {
                    return false;
                }
            }
            return true;
        }

        MeasuredAssignment assignment(Config config) {
            Comparator<TestTrackable> comparator = family.largestFirst ? CapacityRules.comparator().reversed()
                    : CapacityRules.comparator();
            return new MeasuredAssignment(fleet, this::fits, comparator, config,
                    unit -> regionsOf.get(unit.getCode()));
        }

        /**
         * Every plan holds a distinct unit that fits it, and no customer is served twice.
         */
        boolean isValid(List<TestPlan> plans) {
            Set<TestTrackable> units = new HashSet<>();
            Set<String> served = new HashSet<>();
            for (TestPlan plan : plans) {
                TestTrackable unit = plan.getTrackable();
                if (unit == null || !units.add(unit) || !fits(plan, unit)) {
                    return false;
                }
                for (TestNode customer : plan.getCustomers()) {
                    if (!served.add(customer.getCode())) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    /**
     * The capacity rule of {@code TestAssignment} plus an optional regions rule, with both opt-in hooks configurable
     * and counters for the report. Units of one capacity and region set form one category.
     */
    private static final class MeasuredAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private final BiPredicate<TestPlan, TestTrackable> fits;
        private final Comparator<TestTrackable> comparator;
        private final Config config;
        private final ToIntFunction<TestTrackable> regions;
        private final AtomicLong hookCalls = new AtomicLong();
        private final AtomicLong setCalls = new AtomicLong();
        private final AtomicLong setSuccesses = new AtomicLong();
        private final AtomicLong secondPasses = new AtomicLong();
        private final ThreadLocal<int[]> depth = ThreadLocal.withInitial(() -> new int[1]);

        MeasuredAssignment(List<TestTrackable> fleet, BiPredicate<TestPlan, TestTrackable> fits,
                Comparator<TestTrackable> comparator, Config config,
                ToIntFunction<TestTrackable> regions) {
            super(fleet);
            this.fits = fits;
            this.comparator = comparator;
            this.config = config;
            this.regions = regions;
        }

        /**
         * Counts an outermost plan-set call and its outcome.
         */
        private boolean counted(BooleanSupplier call) {
            int[] level = depth.get();
            level[0]++;
            try {
                boolean result = call.getAsBoolean();
                if (level[0] == 1) {
                    setCalls.incrementAndGet();
                    setSuccesses.addAndGet(result ? 1 : 0);
                }
                return result;
            } finally {
                level[0]--;
            }
        }

        @Override
        public boolean assign(List<TestPlan> plans) {
            return counted(() -> super.assign(plans));
        }

        @Override
        public boolean assign(List<TestPlan> otherPlans, List<TestPlan> plans) {
            return counted(() -> super.assign(otherPlans, plans));
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            hookCalls.incrementAndGet();
            boolean fit = fits.test(plan, trackable);
            plan.setTrackable(fit ? trackable : null);
            return fit;
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
            hookCalls.incrementAndGet();
            for (TestTrackable trackable : trackables) {
                if (fits.test(plan, trackable)) {
                    plan.setTrackable(trackable);
                    return true;
                }
            }
            plan.setTrackable(null);
            return false;
        }

        @Override
        public boolean assignGreedy(List<TestPlan> otherPlans, List<TestPlan> plans) {
            return counted(() -> super.assignGreedy(otherPlans, plans));
        }

        @Override
        public boolean assignAndExchange(List<TestPlan> plans) {
            return counted(() -> super.assignAndExchange(plans));
        }

        @Override
        public boolean assignWithTrackables(List<TestPlan> plans, List<TestTrackable> trackables) {
            return counted(() -> super.assignWithTrackables(plans, trackables));
        }

        @Override
        public boolean wantedIdleUnits(List<TestPlan> otherPlans) {
            boolean wanted = super.wantedIdleUnits(otherPlans);
            secondPasses.addAndGet(wanted ? 1 : 0);
            return wanted;
        }

        @Override
        public boolean wantedFreedUnits(List<TestPlan> otherPlans, List<TestPlan> plans) {
            boolean wanted = super.wantedFreedUnits(otherPlans, plans);
            secondPasses.addAndGet(wanted ? 1 : 0);
            return wanted;
        }

        @Override
        protected boolean isAugmentingPathRepair() {
            return config.augmenting;
        }

        @Override
        protected boolean isExactIdleUnitDetection() {
            return config.exact;
        }

        @Override
        protected Comparator<TestTrackable> comparator(TestPlan plan) {
            return comparator;
        }

        @Override
        protected TrackableCategory getCategory(TestTrackable trackable) {
            return new UnitKind(trackable.getCapacity(), regions.applyAsInt(trackable));
        }
    }

    /**
     * The category of a unit: its capacity and the regions it may serve.
     *
     * @param capacity the capacity
     * @param regions  the regions, as a bit mask
     */
    private record UnitKind(int capacity, int regions) implements TrackableCategory {
    }

}
