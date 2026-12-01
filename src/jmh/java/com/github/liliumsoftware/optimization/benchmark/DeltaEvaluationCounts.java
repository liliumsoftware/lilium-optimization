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

import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.localsearch.AbstractOpenTwoOptAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.AbstractTwoOptAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestInsertionCandidate;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Deterministic work counters of the delta evaluation, the companion of {@link DeltaEvaluationBenchmark}: runs each
 * scenario of that benchmark once without and once with {@code CostCalculation#isEdgeAdditive()} declared and prints,
 * per run, the candidates built (each is one plan copy, two for the open 2-opt, plus one whole-plan recost), the
 * whole-plan recosts, the feasibility questions, the bytes allocated by the running thread and the single-shot wall
 * time (indicative only), and checks that both runs return the same plans.
 *
 * <p>Usage: {@code java … DeltaEvaluationCounts [sizes] [largest size of the full evaluation]} (defaults
 * {@code 10,50,100,200,500} and {@code 200}: the full evaluation from a random order grows like n&sup3;).
 */
public final class DeltaEvaluationCounts {

    private static final int BATCH = 20;

    private DeltaEvaluationCounts() {
    }

    /**
     * Runs the counters.
     *
     * @param args optional comma-separated sizes and the largest size run without the capability
     */
    public static void main(String[] args) {
        String[] sizes = (args.length > 0 ? args[0] : "10,50,100,200,500").split(",");
        int fullLimit = args.length > 1 ? Integer.parseInt(args[1]) : 200;
        System.out.printf(Locale.ROOT, "%-30s %5s %6s %12s %12s %10s %14s %10s %s%n", "scenario", "n", "delta",
                "built", "recosts", "gate", "alloc bytes", "ms", "result");
        for (String size : sizes) {
            int n = Integer.parseInt(size.trim());
            Problems.Problem problem = BenchmarkProblems.uniform(7L, n, n, 0);
            TestPlan closedRoute = problem.plan("closed", problem.customers());
            List<TestNode> open = new ArrayList<>();
            open.add(problem.origin());
            open.addAll(problem.customers());
            TestPlan openRoute = new TestPlan("open", open);
            TestPlan closedOptimum = closed(new Counting(problem, true)).apply(closedRoute);
            final TestPlan openOptimum = open(new Counting(problem, true)).apply(openRoute);

            compare("2-opt closed, random order", n, n <= fullLimit, problem, c -> closed(c).apply(closedRoute));
            compare("2-opt closed, local optimum", n, true, problem, c -> closed(c).apply(closedOptimum));
            compare("2-opt open, random order", n, n <= fullLimit, problem, c -> open(c).apply(openRoute));
            compare("2-opt open, local optimum", n, true, problem, c -> open(c).apply(openOptimum));

            Problems.Problem all = BenchmarkProblems.uniform(11L, n + BATCH, 25, 2);
            Problems.Problem routed = new Problems.Problem(all.name(), all.origin(), all.destination(),
                    all.customers().subList(0, n), all.trackables());
            List<TestPlan> plans = Algorithms.clarkeWright(routed, all.calculation(), new NoOpLocalSearch());
            List<TestNode> batch = all.customers().subList(n, n + BATCH);
            for (boolean regret : List.of(false, true)) {
                compare(regret ? "regret insertion of 20" : "cheapest insertion of 20", n, true, all, c -> {
                    List<TestPlan> target = new ArrayList<>(plans);
                    insertion(c, regret).insert(target, batch);
                    return target;
                });
            }
        }
    }

    private static void compare(String scenario, int n, boolean runFull, Problems.Problem problem,
            Function<Counting, Object> run) {
        Object fullResult = runFull ? measure(scenario, n, new Counting(problem, false), run) : null;
        Object deltaResult = measure(scenario, n, new Counting(problem, true), run);
        if (fullResult != null && !fullResult.equals(deltaResult)) {
            throw new IllegalStateException(scenario + " n=" + n + ": the two evaluations disagree");
        }
    }

    private static Object measure(String scenario, int n, Counting counting, Function<Counting, Object> run) {
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory
                .getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        long bytes = threads.getThreadAllocatedBytes(thread);
        long start = System.nanoTime();
        Object result = run.apply(counting);
        final long nanos = System.nanoTime() - start;
        bytes = threads.getThreadAllocatedBytes(thread) - bytes;
        System.out.printf(Locale.ROOT, "%-30s %5d %6s %12d %12d %10d %14d %10.1f %s%n", scenario, n,
                counting.calculation.isEdgeAdditive(), counting.built, counting.calculation.recosts, counting.gate,
                bytes, nanos / 1e6, Integer.toHexString(result.hashCode()));
        return result;
    }

    private static AbstractTwoOptAlgorithm<TestPlan, TestNode> closed(Counting counting) {
        return new AbstractTwoOptAlgorithm<>(counting.calculation, counting.checker()) {
            @Override
            protected TestPlan twoOptSwap(TestPlan plan, int i, int j) {
                counting.built++;
                return plan.withNodes(calculateTwoOptSwap(plan, i, j));
            }
        };
    }

    private static AbstractOpenTwoOptAlgorithm<TestPlan, TestNode> open(Counting counting) {
        return new AbstractOpenTwoOptAlgorithm<>(counting.calculation, counting.checker()) {
            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                counting.built++;
                return plan.withNodes(nodes);
            }
        };
    }

    private static TestInsertion insertion(Counting counting, boolean regret) {
        return new TestInsertion(counting.calculation, counting.checker(), regret) {
            @Override
            protected TestInsertionCandidate createInsertionCandidate(TestPlan originalPlan, TestPlan candidatePlan,
                    TestNode node) {
                counting.built++;
                return super.createInsertionCandidate(originalPlan, candidatePlan, node);
            }
        };
    }

    /**
     * The counters of one run: a Manhattan cost model counting whole-plan recosts, candidates built, gate calls.
     */
    private static final class Counting {

        private final CountingCalculation calculation;
        private long built;
        private long gate;

        Counting(Problems.Problem problem, boolean edgeAdditive) {
            calculation = new CountingCalculation();
            if (edgeAdditive) {
                calculation.declareEdgeAdditive();
            }
            calculation.initializeCostMatrix(problem.allNodes());
        }

        FeasibilityChecker<TestPlan> checker() {
            return new FeasibilityChecker<>() {
                @Override
                public FeasibilityResult getResult(TestPlan plan) {
                    gate++;
                    return FeasibilityResult.FEASIBLE;
                }

                @Override
                public String getMessage(String key, Object... params) {
                    return key;
                }
            };
        }
    }

    /**
     * Manhattan costs counting the whole-plan recosts.
     */
    private static final class CountingCalculation extends MatrixCostCalculation {

        private long recosts;

        @Override
        public long calculateCost(TestPlan plan) {
            recosts++;
            return super.calculateCost(plan);
        }
    }

}
