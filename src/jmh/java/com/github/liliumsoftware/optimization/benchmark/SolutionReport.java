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
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Solution-quality and differential report: runs every algorithm configuration on a grid of seeded instances and
 * prints, per run, the customers served, the routes used, the total cost (recomputed independently of the library by
 * {@link PlanInvariants}) and a digest of the complete solution, followed by per-configuration averages.
 *
 * <p>The per-run lines contain no timings, so the output of two builds of the library can be compared with
 * {@code diff}: identical lines mean identical solutions, route for route and unit for unit. Usage:
 * {@code java … SolutionReport [seeds] [sizes, comma separated] [configuration names, comma separated]}
 * (defaults: 20 seeds; 20, 50, 100 customers; every configuration). With {@code -Dlilium.singleWalk=true} the
 * Clarke-Wright construction walks its savings once, as releases before 3.2.0 did, which is what makes its solutions
 * comparable with theirs.
 */
public final class SolutionReport {

    private static final Map<String, BiFunction<Problems.Problem, MatrixCostCalculation, List<TestPlan>>> ALGORITHMS =
            algorithms();

    private SolutionReport() {
    }

    /**
     * Runs the report.
     *
     * @param args optional seed count, comma-separated customer counts and comma-separated configuration names
     */
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 20;
        String[] sizes = (args.length > 1 ? args[1] : "20,50,100").split(",");
        List<String> names = args.length > 2 ? List.of(args[2].split(",")) : List.copyOf(ALGORITHMS.keySet());
        Map<String, double[]> totals = new LinkedHashMap<>();
        for (String size : sizes) {
            int n = Integer.parseInt(size.trim());
            for (String kind : List.of("uniform-tight", "uniform-spare", "clustered", "open")) {
                for (long seed = 1; seed <= seeds; seed++) {
                    Problems.Problem problem = problem(kind, seed, n);
                    MatrixCostCalculation calculation = problem.calculation();
                    for (var algorithm : ALGORITHMS.entrySet()) {
                        if (!names.contains(algorithm.getKey())) {
                            continue;
                        }
                        long start = System.nanoTime();
                        List<TestPlan> plans = algorithm.getValue().apply(problem, calculation);
                        final long nanos = System.nanoTime() - start;
                        int served = PlanInvariants.customersOf(plans).size();
                        long cost = PlanInvariants.referenceTotalCost(plans);
                        System.out.printf(Locale.ROOT, "RUN %-14s n=%-4d seed=%-3d %-18s served=%-4d routes=%-3d"
                                        + " cost=%-9d %s%n", kind, n, seed, algorithm.getKey(), served, plans.size(),
                                cost,
                                digest(plans));
                        double[] total = totals.computeIfAbsent(kind + " n=" + n + " " + algorithm.getKey(),
                                key -> new double[5]);
                        total[0]++;
                        total[1] += served;
                        total[2] += plans.size();
                        total[3] += cost;
                        total[4] += nanos / 1e6;
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "%n%-48s %8s %8s %12s %10s%n", "configuration (mean over seeds)", "served",
                "routes", "cost", "ms");
        for (var total : totals.entrySet()) {
            double[] t = total.getValue();
            System.out.printf(Locale.ROOT, "AVG %-44s %8.2f %8.2f %12.1f %10.2f%n", total.getKey(), t[1] / t[0],
                    t[2] / t[0], t[3] / t[0], t[4] / t[0]);
        }
    }

    private static Problems.Problem problem(String kind, long seed, int n) {
        return switch (kind) {
            case "uniform-tight" -> BenchmarkProblems.uniform(seed, n, 10, 0);
            case "uniform-spare" -> BenchmarkProblems.uniform(seed, n, 10, 3);
            case "clustered" -> BenchmarkProblems.clustered(seed, n, 5, 10, 1);
            default -> Problems.random(seed, n, n / 10 + 1, 10, BenchmarkProblems.SPAN);
        };
    }

    private static Map<String, BiFunction<Problems.Problem, MatrixCostCalculation, List<TestPlan>>> algorithms() {
        Map<String, BiFunction<Problems.Problem, MatrixCostCalculation, List<TestPlan>>> map = new LinkedHashMap<>();
        map.put("cw", (p, c) -> Algorithms.clarkeWright(p, c, new NoOpLocalSearch()));
        map.put("cw+2opt", (p, c) -> Algorithms.clarkeWright(p, c, Algorithms.twoOpt(c)));
        map.put("cw-grid+2opt", (p, c) -> new ArrayList<>(Algorithms.configured(new TestClarkeWright(c,
                p.assignment(), Algorithms.twoOpt(c), p.destination(), OptimizationType.NO_RESTRICTION,
                List.of(0.6, 0.8, 1.0, 1.2, 1.4), List.of(0.5, 1.0))).plan(p.origin(), p.customers())));
        map.put("cw+2opt>exchange", (p, c) -> Algorithms.exchange(p, c,
                Algorithms.clarkeWright(p, c, Algorithms.twoOpt(c))));
        map.put("cw+2opt>relocate", (p, c) -> Algorithms.relocate(p, c,
                Algorithms.clarkeWright(p, c, Algorithms.twoOpt(c))));
        map.put("cw+2opt>destroy", (p, c) -> Algorithms.destroyRepair(p, c,
                Algorithms.clarkeWright(p, c, Algorithms.twoOpt(c))));
        map.put("cw+2opt>merge", (p, c) -> Algorithms.merge(p, c,
                Algorithms.clarkeWright(p, c, Algorithms.twoOpt(c))));
        map.put("pipeline", Algorithms::pipeline);
        map.put("cw>insert", (p, c) -> insertHeldOut(p, c, false));
        map.put("cw>regret", (p, c) -> insertHeldOut(p, c, true));
        return map;
    }

    /**
     * Routes four fifths of the customers with Clarke-Wright and inserts the rest.
     */
    private static List<TestPlan> insertHeldOut(Problems.Problem problem, MatrixCostCalculation calculation,
            boolean regret) {
        int routed = problem.customers().size() * 4 / 5;
        Problems.Problem first = new Problems.Problem(problem.name(), problem.origin(), problem.destination(),
                problem.customers().subList(0, routed), problem.trackables());
        List<TestPlan> plans = Algorithms.clarkeWright(first, calculation, new NoOpLocalSearch());
        List<TestNode> rest = problem.customers().subList(routed, problem.customers().size());
        // standalone insertion checks no resource, so the vehicle capacity is its feasibility rule
        new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(problem.trackables().getFirst()
                .getCapacity()), regret).insert(plans, rest);
        return plans;
    }

    static String digest(List<TestPlan> plans) {
        StringBuilder text = new StringBuilder();
        for (TestPlan plan : plans) {
            text.append(plan.getCode()).append('|').append(plan.getTrackable()).append('|');
            for (TestNode node : plan.getNodes()) {
                text.append(node.getCode()).append(',');
            }
            text.append(';');
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

}
