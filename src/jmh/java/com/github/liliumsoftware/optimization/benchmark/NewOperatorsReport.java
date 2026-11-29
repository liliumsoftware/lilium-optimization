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

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

/**
 * Quality and time of the 2-opt* and Or-opt operators next to the existing ones, on seeded instances, printed as
 * markdown tables. Costs are recomputed independently of the library ({@link PlanInvariants#referenceTotalCost}); times
 * are wall-clock milliseconds of one run (indicative only on a shared machine); allocation is the bytes allocated by
 * the running thread ({@code com.sun.management.ThreadMXBean}), and "built" counts the routes the operator's
 * {@code getPlan} hook built, a deterministic measure of the work of the full-recost path.
 *
 * <p>Part 1, inter-route: on the same Clarke-Wright start (with 2-opt) per instance, uniform and clustered customers,
 * capacity 10 and three spare vehicles, closed tours: 2-opt* over all cuts and over the five-nearest candidate list,
 * 2-opt* over all cuts with the seat-count veto ({@code supports(first, second, i, j)}, exact for this homogeneous
 * fleet), exchange and relocate ({@code SIMPLE}, chain 2, five neighbours, cost-first test), and their combination
 * (2-opt* with the veto, exchange, relocate, repeated until a round gains nothing). Every operator uses 2-opt as its
 * local search. Part 2, single routes in random order: Or-opt (segments up to 3, with reversal), 2-opt, and 2-opt
 * followed by Or-opt. Both parts run with and without the edge-additive capability declared.
 *
 * <p>Usage: {@code java … NewOperatorsReport [seeds] [inter-route sizes] [route lengths] [parts] [kinds]},
 * defaults {@code 3 100,200,500 25,50,100,200 inter,route uniform,clustered} ({@code open} is a third kind).
 */
public final class NewOperatorsReport {

    private static final java.lang.management.ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final java.io.PrintStream NOWHERE = new java.io.PrintStream(java.io.OutputStream.nullOutputStream());
    /**
     * Longest route that the full-recost path is run on ({@code -Dlilium.maxRecostLength}, default 100): its O(n)
     * per candidate makes longer routes take minutes.
     */
    private static final int MAX_RECOST_LENGTH = Integer.getInteger("lilium.maxRecostLength", 100);

    private NewOperatorsReport() {
    }

    /**
     * Runs the report.
     *
     * @param args optional seed count, comma-separated customer counts, comma-separated route lengths, parts
     */
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        String[] sizes = (args.length > 1 ? args[1] : "100,200,500").split(",");
        String[] lengths = (args.length > 2 ? args[2] : "25,50,100,200").split(",");
        String parts = args.length > 3 ? args[3] : "inter,route";
        List<String> kinds = List.of((args.length > 4 ? args[4] : "uniform,clustered").split(","));
        if (parts.contains("inter")) {
            // one unmeasured round first, so the first measured rows do not pay for class loading and compilation
            interRoute(1, new String[] {"100"}, kinds, false);
            interRoute(seeds, sizes, kinds, true);
        }
        if (parts.contains("route")) {
            singleRoutes(1, new String[] {"25"}, false);
            singleRoutes(seeds, lengths, true);
        }
    }

    private static java.io.PrintStream out(boolean print) {
        return print ? System.out : NOWHERE;
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) THREADS).getCurrentThreadAllocatedBytes();
    }

    // ---------------------------------------------------------------- part 1

    private static void interRoute(int seeds, String[] sizes, List<String> kinds, boolean print) {
        out(print).println("## Inter-route, mean of " + seeds + " seeds (cost: independent Manhattan total)");
        out(print).println();
        out(print).println("| instances | n | additive | operator | cost | vs start | routes | ms | MB alloc"
                + " | built |");
        out(print).println("|---|---|---|---|---|---|---|---|---|---|");
        for (String size : sizes) {
            int n = Integer.parseInt(size.trim());
            for (String kind : kinds) {
                for (boolean additive : new boolean[] {false, true}) {
                    Map<String, double[]> sums = new LinkedHashMap<>();
                    double startCost = 0;
                    double startRoutes = 0;
                    for (long seed = 1; seed <= seeds; seed++) {
                        Problems.Problem problem = problem(kind, seed, n);
                        MatrixCostCalculation calculation = problem.calculation();
                        if (additive) {
                            calculation.declareEdgeAdditive();
                        }
                        List<TestPlan> start = Algorithms.clarkeWright(problem, calculation,
                                Algorithms.twoOpt(calculation));
                        startCost += PlanInvariants.referenceTotalCost(start);
                        startRoutes += start.size();
                        for (var entry : interRouteOperators(problem, calculation).entrySet()) {
                            final long bytes = allocated();
                            long time = System.nanoTime();
                            Result result = entry.getValue().apply(new ArrayList<>(start));
                            double[] sum = sums.computeIfAbsent(entry.getKey(), key -> new double[5]);
                            sum[0] += PlanInvariants.referenceTotalCost(result.plans());
                            sum[1] += result.plans().size();
                            sum[2] += (System.nanoTime() - time) / 1e6;
                            sum[3] += (allocated() - bytes) / 1e6;
                            sum[4] += result.built();
                            PlanInvariants.assertValidSolution(result.plans(), problem.origin(), problem.destination(),
                                    customersOf(start));
                        }
                    }
                    double meanStart = startCost / seeds;
                    out(print).printf(Locale.ROOT, "| %s | %d | %s | Clarke-Wright start | %.0f | | %.1f | | | |%n",
                            kind, n, additive, meanStart, startRoutes / seeds);
                    for (var entry : sums.entrySet()) {
                        double[] s = entry.getValue();
                        out(print).printf(Locale.ROOT, "| %s | %d | %s | %s | %.0f | %+.2f %% | %.1f | %.0f | %.0f |"
                                        + " %.0f |%n", kind, n, additive, entry.getKey(), s[0] / seeds,
                                100 * (s[0] / seeds - meanStart) / meanStart, s[1] / seeds, s[2] / seeds,
                                s[3] / seeds, s[4] / seeds);
                    }
                }
            }
        }
        out(print).println();
    }

    /**
     * {@code uniform} and {@code clustered}: closed tours from {@link BenchmarkProblems}, capacity 10, three spare
     * vehicles; {@code open}: the same uniform customers on open routes (no return depot).
     */
    private static Problems.Problem problem(String kind, long seed, int n) {
        return switch (kind) {
            case "uniform" -> BenchmarkProblems.uniform(seed, n, 10, 3);
            case "clustered" -> BenchmarkProblems.clustered(seed, n, 5, 10, 3);
            default -> {
                Problems.Problem closed = BenchmarkProblems.uniform(seed, n, 10, 3);
                yield new Problems.Problem("open", closed.origin(), null, closed.customers(), closed.trackables());
            }
        };
    }

    private static List<TestNode> customersOf(List<TestPlan> plans) {
        return PlanInvariants.customersOf(plans);
    }

    private static Map<String, Function<List<TestPlan>, Result>> interRouteOperators(Problems.Problem problem,
            MatrixCostCalculation calculation) {
        Map<String, Function<List<TestPlan>, Result>> operators = new LinkedHashMap<>();
        operators.put("2-opt* (all cuts)", plans -> twoOptStar(problem, calculation, plans, 0));
        operators.put("2-opt* (5 nearest)", plans -> twoOptStar(problem, calculation, plans, Algorithms.NEIGHBORS));
        operators.put("2-opt* (all cuts, seat veto)", plans -> twoOptStar(problem, calculation, plans, -1));
        operators.put("exchange", plans -> new Result(exchange(problem, calculation, plans), 0));
        operators.put("relocate", plans -> new Result(relocate(problem, calculation, plans), 0));
        operators.put("2-opt* + exchange + relocate", plans -> {
            long built = 0;
            long cost = PlanInvariants.referenceTotalCost(plans);
            for (int round = 0; round < 10; round++) {
                Result star = twoOptStar(problem, calculation, plans, -1);
                built += star.built();
                plans = relocate(problem, calculation, exchange(problem, calculation, star.plans()));
                long after = PlanInvariants.referenceTotalCost(plans);
                if (after >= cost) {
                    break;
                }
                cost = after;
            }
            return new Result(plans, built);
        });
        return operators;
    }

    private static Result twoOptStar(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans, int neighbors) {
        TestTwoOptStar algorithm = new TestTwoOptStar(calculation, problem.assignment(),
                Algorithms.twoOpt(calculation), new AlwaysFeasibleChecker(), Math.max(0, neighbors));
        if (neighbors < 0) {
            // every vehicle has the same seats, so the customer-count veto is exactly the assignment's rule
            algorithm.capacityPreCheck(problem.trackables().getFirst().getCapacity());
        }
        List<TestPlan> result = new ArrayList<>(algorithm.apply(new ArrayList<>(plans)));
        return new Result(result, algorithm.builtRoutes());
    }

    private static List<TestPlan> exchange(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        return new ArrayList<>(new TestExchange(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN, true).costFirst().apply(new ArrayList<>(plans)));
    }

    private static List<TestPlan> relocate(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        return new ArrayList<>(new TestRelocate(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN).costFirst().apply(new ArrayList<>(plans)));
    }

    // ---------------------------------------------------------------- part 2

    private static void singleRoutes(int seeds, String[] lengths, boolean print) {
        out(print).println("## Single routes from a random order, mean of " + seeds + " seeds");
        out(print).println();
        out(print).println("| stops | additive | search | cost | vs start | ms | MB alloc | built |");
        out(print).println("|---|---|---|---|---|---|---|---|");
        for (String length : lengths) {
            int n = Integer.parseInt(length.trim());
            for (boolean additive : new boolean[] {false, true}) {
                if (!additive && n > MAX_RECOST_LENGTH) {
                    out(print).printf(Locale.ROOT, "| %d | false | (not run: longer than %d stops) | | | | | |%n", n,
                            MAX_RECOST_LENGTH);
                    continue;
                }
                Map<String, double[]> sums = new LinkedHashMap<>();
                double startCost = 0;
                for (long seed = 1; seed <= seeds; seed++) {
                    Problems.Problem problem = BenchmarkProblems.uniform(seed, n, n, 0);
                    MatrixCostCalculation calculation = problem.calculation();
                    if (additive) {
                        calculation.declareEdgeAdditive();
                    }
                    List<TestNode> order = new ArrayList<>(problem.customers());
                    Collections.shuffle(order, new Random(seed));
                    TestPlan route = problem.plan("route", order);
                    startCost += PlanInvariants.referenceCost(route);
                    for (String search : List.of("Or-opt", "2-opt", "2-opt then Or-opt")) {
                        TestOrOpt orOpt = new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true);
                        LocalSearchAlgorithm<TestPlan> twoOpt = new TestTwoOpt(calculation,
                                new AlwaysFeasibleChecker());
                        long bytes = allocated();
                        long time = System.nanoTime();
                        TestPlan result = switch (search) {
                            case "Or-opt" -> orOpt.apply(route);
                            case "2-opt" -> twoOpt.apply(route);
                            default -> orOpt.apply(twoOpt.apply(route));
                        };
                        double[] sum = sums.computeIfAbsent(search, key -> new double[4]);
                        sum[0] += PlanInvariants.referenceCost(result);
                        sum[1] += (System.nanoTime() - time) / 1e6;
                        sum[2] += (allocated() - bytes) / 1e6;
                        sum[3] += orOpt.builtRoutes();
                    }
                }
                double meanStart = startCost / seeds;
                for (var entry : sums.entrySet()) {
                    double[] s = entry.getValue();
                    out(print).printf(Locale.ROOT, "| %d | %s | %s | %.0f | %+.2f %% | %.1f | %.1f | %.0f |%n", n,
                            additive, entry.getKey(), s[0] / seeds, 100 * (s[0] / seeds - meanStart) / meanStart,
                            s[1] / seeds, s[2] / seeds, s[3] / seeds);
                }
            }
        }
        out(print).println();
    }

    private record Result(List<TestPlan> plans, long built) {
    }

}
