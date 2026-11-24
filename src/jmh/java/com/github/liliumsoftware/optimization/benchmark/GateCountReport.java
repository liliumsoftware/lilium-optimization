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

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.merge.AbstractMergeAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractDestroyRepairAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractExchangeAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractRelocateAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic counters of the route feasibility gate: for the canonical pipeline stages (Clarke-Wright with 2-opt,
 * then SIMPLE exchange, SIMPLE relocate, destroy-repair and merge, each on the previous stage's result) it reports per
 * seeded run how many candidates each stage built, how many resource assignments it ran, how many moves it accepted
 * and how often a gate that accepts every route was asked. The gate's answers never change, so the plans are those of
 * the default configuration; the counts are what wiring a real checker into the gate adds in calls. Usage:
 * {@code java … GateCountReport [seeds] [sizes, comma separated]} (defaults: 5 seeds; 50, 100 customers).
 */
public final class GateCountReport {

    private GateCountReport() {
    }

    /**
     * Runs the report.
     *
     * @param args optional seed count and comma-separated customer counts
     */
    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 5;
        String[] sizes = (args.length > 1 ? args[1] : "50,100").split(",");
        System.out.printf(Locale.ROOT, "%-6s %-5s %-4s %-10s %10s %10s %9s %10s %12s%n", "kind", "n", "seed", "stage",
                "candidates", "assigns", "accepted", "gateCalls", "calls/accept");
        for (String size : sizes) {
            int n = Integer.parseInt(size.trim());
            for (long seed = 1; seed <= seeds; seed++) {
                for (String kind : List.of("tight", "spare")) {
                    Problems.Problem problem = BenchmarkProblems.uniform(seed, n, 10, "tight".equals(kind) ? 0 : 3);
                    run(kind, n, seed, problem);
                }
            }
        }
    }

    private static void run(String kind, int n, long seed, Problems.Problem problem) {
        MatrixCostCalculation calculation = problem.calculation();
        CountingGate gate = new CountingGate();
        CountingAssignment assignment = new CountingAssignment(problem.trackables());
        List<TestPlan> plans = new ArrayList<>(new TestClarkeWright(calculation, assignment,
                Algorithms.twoOpt(calculation), problem.destination()).withRouteFeasibility(gate)
                .plan(problem.origin(), problem.customers()));
        print(kind, n, seed, "cw", assignment.calls.get(), assignment.calls.get(), n - plans.size(), gate.calls.get());

        Counters exchange = new Counters();
        assignment.calls.set(0);
        plans = new GateExchange(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), exchange).apply(plans);
        print(kind, n, seed, "exchange", exchange.built, assignment.calls.get(), exchange.accepted, exchange.gate);

        Counters relocate = new Counters();
        assignment.calls.set(0);
        plans = new GateRelocate(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), relocate).apply(plans);
        print(kind, n, seed, "relocate", relocate.built, assignment.calls.get(), relocate.accepted, relocate.gate);

        Counters destroy = new Counters();
        assignment.calls.set(0);
        plans = new GateDestroyRepair(calculation, assignment, Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), destroy).apply(plans);
        print(kind, n, seed, "destroy", destroy.built, assignment.calls.get(), destroy.accepted, destroy.gate);

        Counters merge = new Counters();
        assignment.calls.set(0);
        int before = plans.size();
        plans = new GateMerge(calculation, assignment, Algorithms.twoOpt(calculation), merge).apply(plans);
        print(kind, n, seed, "merge", merge.built, assignment.calls.get(), before - plans.size(), merge.gate);
    }

    private static void print(String kind, int n, long seed, String stage, long candidates, long assigns,
            long accepted, long gateCalls) {
        System.out.printf(Locale.ROOT, "%-6s %-5d %-4d %-10s %10d %10d %9d %10d %12.2f%n", kind, n, seed, stage,
                candidates, assigns, accepted, gateCalls, accepted == 0 ? 0.0 : (double) gateCalls / accepted);
    }

    /**
     * Per-stage counters: candidates built, moves accepted, gate calls.
     */
    private static final class Counters {

        private long built;
        private long accepted;
        private long gate;
    }

    /**
     * A gate that accepts every route and counts how often it is asked; thread-safe.
     */
    private static final class CountingGate implements FeasibilityChecker<TestPlan> {

        private final AtomicLong calls = new AtomicLong();

        @Override
        public FeasibilityResult getResult(TestPlan plan) {
            calls.incrementAndGet();
            return FeasibilityResult.FEASIBLE;
        }

        @Override
        public String getMessage(String key, Object... params) {
            return key;
        }
    }

    /**
     * The fixtures' seat rule, counting the assignment entry points the templates call per candidate.
     */
    private static final class CountingAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private final AtomicLong calls = new AtomicLong();

        private CountingAssignment(List<TestTrackable> fleet) {
            super(fleet);
        }

        @Override
        public boolean assign(List<TestPlan> otherPlans, List<TestPlan> plans) {
            calls.incrementAndGet();
            return super.assign(otherPlans, plans);
        }

        @Override
        public boolean assignGreedy(List<TestPlan> otherPlans, List<TestPlan> plans) {
            calls.incrementAndGet();
            return super.assignGreedy(otherPlans, plans);
        }

        @Override
        public boolean assign(List<TestPlan> plans, TestPlan plan) {
            calls.incrementAndGet();
            return super.assign(plans, plan);
        }

        @Override
        public boolean assignAndExchange(List<TestPlan> plans) {
            calls.incrementAndGet();
            return super.assignAndExchange(plans);
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            return CapacityRules.assign(plan, trackable);
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
            return CapacityRules.assign(plan, trackables);
        }

        @Override
        protected Comparator<TestTrackable> comparator(TestPlan plan) {
            return CapacityRules.comparator();
        }

        @Override
        protected TrackableCategory getCategory(TestTrackable trackable) {
            return CapacityRules.category(trackable);
        }
    }

    /**
     * SIMPLE crossing exchange, configured as {@link Algorithms#exchange}, counting candidates, moves and gate calls.
     */
    private static final class GateExchange extends AbstractExchangeAlgorithm<TestPlan, TestNode> {

        private final Counters counters;

        private GateExchange(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, ?> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertion, Counters counters) {
            super(calculation, assignment, localSearch, insertion, ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                    Algorithms.CHAIN, true);
            this.counters = counters;
        }

        @Override
        protected boolean doOperation(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan,
                int firstPlanStart, int secondPlanStart, int firstPlanEnd, int secondPlanEnd) {
            counters.built++;
            return super.doOperation(plans, firstPlan, secondPlan, firstPlanStart, secondPlanStart, firstPlanEnd,
                    secondPlanEnd);
        }

        @Override
        protected boolean apply(List<TestPlan> otherPlans, List<TestPlan> plans, TestPlan firstPlan,
                TestPlan secondPlan) {
            boolean moved = super.apply(otherPlans, plans, firstPlan, secondPlan);
            counters.accepted += moved ? 1 : 0;
            return moved;
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            counters.gate++;
            return true;
        }
    }

    /**
     * SIMPLE relocate, configured as {@link Algorithms#relocate}, counting candidates, moves and gate calls.
     */
    private static final class GateRelocate extends AbstractRelocateAlgorithm<TestPlan, TestNode> {

        private final Counters counters;

        private GateRelocate(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, ?> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertion, Counters counters) {
            super(calculation, assignment, localSearch, insertion, ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                    Algorithms.CHAIN);
            this.counters = counters;
        }

        @Override
        protected boolean doOperation(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan,
                int firstPlanStart, int secondPlanStart, int firstPlanEnd, int secondPlanEnd) {
            counters.built++;
            return super.doOperation(plans, firstPlan, secondPlan, firstPlanStart, secondPlanStart, firstPlanEnd,
                    secondPlanEnd);
        }

        @Override
        protected boolean apply(List<TestPlan> otherPlans, List<TestPlan> plans, TestPlan firstPlan,
                TestPlan secondPlan) {
            boolean moved = super.apply(otherPlans, plans, firstPlan, secondPlan);
            counters.accepted += moved ? 1 : 0;
            return moved;
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            counters.gate++;
            return true;
        }
    }

    /**
     * Destroy-repair, configured as {@link Algorithms#destroyRepair}; a candidate is one destroyed and repaired chain,
     * an accepted move one that passed the cost comparison (and the gate).
     */
    private static final class GateDestroyRepair extends AbstractDestroyRepairAlgorithm<TestPlan, TestNode> {

        private final Counters counters;

        private GateDestroyRepair(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, ?> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertion, Counters counters) {
            super(calculation, assignment, localSearch, insertion, Algorithms.CHAIN, 0);
            this.counters = counters;
        }

        @Override
        protected boolean destroyAndRepair(List<TestPlan> otherPlans, List<TestPlan> plans, int index, int start,
                int end) {
            counters.built++;
            return super.destroyAndRepair(otherPlans, plans, index, start, end);
        }

        @Override
        protected boolean compare(List<TestPlan> newPlans, List<TestPlan> oldPlans) {
            boolean better = super.compare(newPlans, oldPlans);
            counters.accepted += better ? 1 : 0;
            return better;
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            counters.gate++;
            return true;
        }
    }

    /**
     * Route merge, configured as {@link Algorithms#merge}, counting candidates and gate calls.
     */
    private static final class GateMerge extends AbstractMergeAlgorithm<TestPlan, TestNode, TestTrackable> {

        private final Counters counters;

        private GateMerge(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, TestTrackable> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                Counters counters) {
            super(calculation, assignment, localSearch);
            this.counters = counters;
        }

        @Override
        protected boolean merge(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan) {
            counters.built++;
            return super.merge(plans, firstPlan, secondPlan);
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            counters.gate++;
            return true;
        }
    }

}
