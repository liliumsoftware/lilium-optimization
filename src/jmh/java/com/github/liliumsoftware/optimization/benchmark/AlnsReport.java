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

import com.github.liliumsoftware.optimization.metaheuristic.AlnsAcceptance;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Compares ALNS with the existing descent pipeline on identical seeded instances: Clarke-Wright with 2-opt (the start),
 * then either exchange, relocate and destroy-repair (the pipeline of {@link Algorithms}) or ALNS for the given numbers
 * of iterations from the same start. Per run it prints the customers served, the routes, the total cost recomputed
 * independently of the library ({@link PlanInvariants#referenceTotalCost}), the time including the construction, and
 * for ALNS deterministic counters (repair batches, i.e. iterations that removed a customer; batches that could not
 * re-insert every customer; routes shown to the feasibility gate, i.e. changed routes of candidates that passed the
 * acceptance test; and the bytes allocated by the run); then per-configuration means and the count of instances on
 * which ALNS was cheaper than, as expensive as or more expensive than the pipeline.
 *
 * <p>Usage: {@code java … AlnsReport [seeds] [sizes] [iterations] [families]}, comma-separated lists (defaults: 3
 * seeds; 50, 100, 200 customers; 1 000 and 5 000 iterations; {@code uniform-tight, uniform-spare, clustered}). The
 * instances are those of {@code SolutionReport}. ALNS runs with the default parameters except the iteration count and a
 * cooling rate that ends every run at 0.2 % of the start temperature; its repair operators are a cheapest and a regret
 * insertion whose feasibility checker enforces the vehicle capacity, its local search the benchmark 2-opt. System
 * properties: {@code alns.repair=cheapest} for the cheapest insertion alone, {@code alns.maxRemoval=k} for another
 * removal cap, {@code alns.openRoutes=true} to let the repair open routes, {@code alns.acceptance=IMPROVEMENT}, {@code
 * alns.startTemperatureControl=w} for another start temperature, and {@code lilium.costFirst=true} (as for {@code
 * SolutionReport}) for the cost-first test in exchange, relocate and ALNS, which does not change any result.
 */
public final class AlnsReport {

    private AlnsReport() {
    }

    /**
     * Runs the report.
     *
     * @param args optional seed count, sizes, iteration counts and families
     */
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        List<Integer> sizes = ints(args.length > 1 ? args[1] : "50,100,200");
        List<Integer> iterationCounts = ints(args.length > 2 ? args[2] : "1000,5000");
        List<String> families = List.of((args.length > 3 ? args[3] : "uniform-tight,uniform-spare,clustered")
                .split(","));
        Map<String, double[]> totals = new LinkedHashMap<>();
        Map<String, int[]> versusPipeline = new LinkedHashMap<>();
        for (int n : sizes) {
            for (String family : families) {
                for (long seed = 1; seed <= seeds; seed++) {
                    Problems.Problem problem = problem(family, seed, n);
                    MatrixCostCalculation calculation = problem.calculation();
                    String key = family + " n=" + n;

                    long start = System.nanoTime();
                    List<TestPlan> initial = Algorithms.clarkeWright(problem, calculation,
                            Algorithms.twoOpt(calculation));
                    double initialMs = (System.nanoTime() - start) / 1e6;
                    report(totals, key, "cw+2opt", seed, initial, initialMs, null);

                    start = System.nanoTime();
                    List<TestPlan> pipeline = Algorithms.exchange(problem, calculation, initial);
                    pipeline = Algorithms.relocate(problem, calculation, pipeline);
                    pipeline = Algorithms.destroyRepair(problem, calculation, pipeline);
                    double pipelineMs = initialMs + (System.nanoTime() - start) / 1e6;
                    report(totals, key, "pipeline", seed, pipeline, pipelineMs, null);
                    long pipelineCost = PlanInvariants.referenceTotalCost(pipeline);

                    for (int iterations : iterationCounts) {
                        Counters counters = new Counters();
                        long bytes = allocatedBytes();
                        start = System.nanoTime();
                        List<TestPlan> alns = alns(problem, calculation, iterations, seed, counters)
                                .apply(new ArrayList<>(initial));
                        double alnsMs = initialMs + (System.nanoTime() - start) / 1e6;
                        counters.bytes = allocatedBytes() - bytes;
                        String name = "alns" + iterations;
                        report(totals, key, name, seed, alns, alnsMs, counters);
                        long cost = PlanInvariants.referenceTotalCost(alns);
                        int[] versus = versusPipeline.computeIfAbsent(key + " " + name, k -> new int[3]);
                        versus[Long.compare(cost, pipelineCost) + 1]++;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "%n%-44s %7s %7s %11s %10s %9s %9s %9s %8s%n", "configuration (mean over seeds)",
                "served", "routes", "cost", "ms", "batches", "failed", "gated", "MB");
        for (var total : totals.entrySet()) {
            double[] t = total.getValue();
            System.out.printf(Locale.ROOT, "AVG %-40s %7.2f %7.2f %11.1f %10.1f %9.1f %9.1f %9.1f %8.1f%n",
                    total.getKey(), t[1] / t[0], t[2] / t[0], t[3] / t[0], t[4] / t[0], t[5] / t[0], t[6] / t[0],
                    t[7] / t[0], t[8] / t[0] / 1e6);
        }
        System.out.printf(Locale.ROOT, "%n%-44s %8s %8s %8s%n", "ALNS against the pipeline", "cheaper", "equal",
                "dearer");
        for (var versus : versusPipeline.entrySet()) {
            int[] v = versus.getValue();
            System.out.printf(Locale.ROOT, "VS  %-40s %8d %8d %8d%n", versus.getKey(), v[0], v[1], v[2]);
        }
    }

    private static List<Integer> ints(String list) {
        List<Integer> values = new ArrayList<>();
        for (String value : list.split(",")) {
            values.add(Integer.parseInt(value.trim()));
        }
        return values;
    }

    private static Problems.Problem problem(String family, long seed, int n) {
        return switch (family) {
            case "uniform-tight" -> BenchmarkProblems.uniform(seed, n, 10, 0);
            case "uniform-spare" -> BenchmarkProblems.uniform(seed, n, 10, 3);
            case "clustered" -> BenchmarkProblems.clustered(seed, n, 5, 10, 1);
            default -> throw new IllegalArgumentException("Unknown family " + family);
        };
    }

    private static TestAlns alns(Problems.Problem problem, MatrixCostCalculation calculation, int iterations,
            long seed, Counters counters) {
        int capacity = problem.trackables().getFirst().getCapacity();
        List<TestInsertion> repairs = new ArrayList<>();
        repairs.add(new CountingInsertion(calculation, capacity, false, counters));
        if (!"cheapest".equals(System.getProperty("alns.repair"))) {
            repairs.add(new CountingInsertion(calculation, capacity, true, counters));
        }
        AlnsParameters defaults = AlnsParameters.defaults();
        AlnsParameters parameters = defaults.withSeed(seed).withIterations(iterations, Integer.MAX_VALUE)
                .withRemoval(defaults.minRemovalFraction(), defaults.maxRemovalFraction(),
                        Integer.getInteger("alns.maxRemoval", defaults.maxRemovalCount()))
                .withAcceptance(AlnsAcceptance.valueOf(System.getProperty("alns.acceptance",
                                defaults.acceptance().name())), Double.parseDouble(System.getProperty(
                                "alns.startTemperatureControl", String.valueOf(defaults.startTemperatureControl()))),
                        AlnsParameters.geometricCoolingRate(0.002, Math.max(1, iterations)));
        Predicate<TestPlan> countingGate = plan -> {
            counters.gated++;
            return true;
        };
        TestAlns alns = new TestAlns(calculation, problem.assignment(), Algorithms.twoOpt(calculation), repairs,
                parameters).gate(countingGate);
        if (Boolean.getBoolean("alns.openRoutes")) {
            alns.opensRoutes(problem.origin(), problem.destination());
        }
        return Algorithms.costFirst(alns);
    }

    private static void report(Map<String, double[]> totals, String key, String name, long seed,
            List<TestPlan> plans, double ms, Counters counters) {
        int served = PlanInvariants.customersOf(plans).size();
        long cost = PlanInvariants.referenceTotalCost(plans);
        System.out.printf(Locale.ROOT, "RUN %-22s seed=%-3d %-10s served=%-4d routes=%-3d cost=%-9d ms=%-9.1f%s%n",
                key, seed, name, served, plans.size(), cost, ms, counters == null ? "" : String.format(Locale.ROOT,
                        " batches=%d failed=%d gated=%d MB=%.1f", counters.batches, counters.failed,
                        counters.gated, counters.bytes / 1e6));
        double[] total = totals.computeIfAbsent(key + " " + name, k -> new double[9]);
        total[0]++;
        total[1] += served;
        total[2] += plans.size();
        total[3] += cost;
        total[4] += ms;
        if (counters != null) {
            total[5] += counters.batches;
            total[6] += counters.failed;
            total[7] += counters.gated;
            total[8] += counters.bytes;
        }
    }

    private static long allocatedBytes() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    /**
     * The deterministic work counters of one ALNS run.
     */
    private static final class Counters {
        private long batches;
        private long failed;
        private long gated;
        private long bytes;
    }

    /**
     * A repair operator that counts its batches and the batches that left a customer out.
     */
    private static final class CountingInsertion extends TestInsertion {

        private final Counters counters;

        CountingInsertion(MatrixCostCalculation calculation, int capacity, boolean regret, Counters counters) {
            super(calculation, new MaxCustomersFeasibilityChecker(capacity), regret);
            this.counters = counters;
        }

        @Override
        public List<TestNode> insert(List<TestPlan> plans, List<TestNode> customers, int... index) {
            counters.batches++;
            List<TestNode> inserted = super.insert(plans, customers, index);
            if (inserted.size() != customers.size()) {
                counters.failed++;
            }
            return inserted;
        }

    }

}
