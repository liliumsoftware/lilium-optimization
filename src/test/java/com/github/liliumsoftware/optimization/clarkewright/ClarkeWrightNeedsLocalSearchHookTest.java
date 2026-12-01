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

package com.github.liliumsoftware.optimization.clarkewright;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the {@code needsLocalSearch} hook of {@link AbstractClarkeWrightAlgorithm}: after an accepted merge the local
 * search runs on the merged plan and on the plans whose resource changed, not on every resource-holding plan again.
 * With an idempotent local search (2-opt) that is a pure saving, so the plans must be exactly those of a construction
 * that searches every plan after every merge. That is what an override returning {@code true} restores, and what the
 * construction did before the hook existed: on these instances it then ran the local search exactly as often as the
 * override does (1 106, 840, 1 157, 794, 1 081 and 943 times).
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightNeedsLocalSearchHookTest {

    private static final List<Double> LAMBDAS = List.of(0.8, 1.0, 1.3);

    /**
     * Open instances (no destination) and closed ones (a return depot away from the origin), half of them with a
     * fleet of equal units and half with mixed capacities, where a merge more often moves a plan to another unit.
     */
    private static List<Problems.Problem> problems() {
        List<Problems.Problem> problems = new ArrayList<>();
        for (long seed = 1; seed <= 3; seed++) {
            Problems.Problem open = Problems.random(seed, 60, 8, 10, 5000);
            List<TestTrackable> mixedFleet = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                mixedFleet.add(new TestTrackable("M" + i, 4 + 2 * (i % 4)));
            }
            boolean mixedWhenOpen = seed % 2 == 0;
            problems.add(new Problems.Problem(open.name() + " open", open.origin(), null, open.customers(),
                    mixedWhenOpen ? mixedFleet : open.trackables()));
            problems.add(new Problems.Problem(open.name() + " closed", open.origin(),
                    TestNode.destination("D", 700, -400), open.customers(),
                    mixedWhenOpen ? open.trackables() : mixedFleet));
        }
        return problems;
    }

    private static Outcome construct(Problems.Problem problem, boolean searchEveryPlanAfterEveryMerge) {
        MatrixCostCalculation calculation = problem.calculation();
        CountingTwoOpt localSearch = new CountingTwoOpt(calculation);
        Construction construction = new Construction(calculation, problem.assignment(), localSearch,
                problem.destination(), searchEveryPlanAfterEveryMerge);
        List<TestPlan> plans = construction.plan(problem.origin(), problem.customers());
        return new Outcome(plans, localSearch.calls.get(), construction.asked.get(), construction.rerun.get());
    }

    @Test
    void skippingTheLocalSearchOfUntouchedPlansLeavesThePlansUnchanged() {
        for (Problems.Problem problem : problems()) {
            Outcome reusing = construct(problem, false);
            Outcome searchingAll = construct(problem, true);

            assertThat(reusing.plans()).as(problem.name()).isEqualTo(searchingAll.plans());
            assertThat(reusing.plans()).as(problem.name()).hasSizeGreaterThan(3);
            assertThat(reusing.rerun()).as("%s: plans searched again because their unit changed", problem.name())
                    .isPositive();
            // every plan the hook lets through is one local search less, and they are most of them
            assertThat(searchingAll.localSearches()).as(problem.name())
                    .isEqualTo(reusing.localSearches() + reusing.asked() - reusing.rerun())
                    .isGreaterThan(3 * reusing.localSearches());
        }
    }

    /**
     * The plans of one construction, how often it ran the local search, how often it asked the hook and how often
     * the hook answered {@code true}.
     */
    private record Outcome(List<TestPlan> plans, int localSearches, int asked, int rerun) {
    }

    /**
     * 2-opt that counts its runs; called from the parallel sweep, hence the atomic counter.
     */
    private static final class CountingTwoOpt extends LocalSearchAlgorithm<TestPlan> {

        private final TestTwoOpt twoOpt;
        private final AtomicInteger calls = new AtomicInteger();

        private CountingTwoOpt(MatrixCostCalculation calculation) {
            this.twoOpt = new TestTwoOpt(calculation, new AlwaysFeasibleChecker());
        }

        @Override
        public TestPlan apply(TestPlan plan) {
            calls.incrementAndGet();
            return twoOpt.apply(plan);
        }

    }

    /**
     * Clarke-Wright over {@link TestPlan}s, like {@code TestClarkeWright}, with the hook under test switchable.
     */
    private static final class Construction extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

        private final TestNode destination;
        private final boolean searchEveryPlanAfterEveryMerge;
        private final AtomicInteger asked = new AtomicInteger();
        private final AtomicInteger rerun = new AtomicInteger();

        private Construction(MatrixCostCalculation calculation, TestAssignment assignment,
                LocalSearchAlgorithm<TestPlan> localSearch, TestNode destination,
                boolean searchEveryPlanAfterEveryMerge) {
            super(calculation, assignment, localSearch, OptimizationType.NO_RESTRICTION, LAMBDAS);
            this.destination = destination;
            this.searchEveryPlanAfterEveryMerge = searchEveryPlanAfterEveryMerge;
        }

        @Override
        protected boolean needsLocalSearch(TestPlan before, TestPlan after) {
            asked.incrementAndGet();
            if (super.needsLocalSearch(before, after)) {
                rerun.incrementAndGet();
                return true;
            }
            return searchEveryPlanAfterEveryMerge;
        }

        @Override
        protected Comparator<TestPlan> planComparator() {
            return Comparator.comparingLong(TestPlan::getCost).thenComparing(TestPlan::getCode);
        }

        @Override
        protected List<TestPlan> getInitialPlans(TestNode origin, List<TestNode> customers) {
            List<TestPlan> plans = new ArrayList<>();
            for (TestNode customer : customers) {
                List<TestNode> nodes = new ArrayList<>(List.of(origin, customer));
                if (destination != null) {
                    nodes.add(destination);
                }
                plans.add(new TestPlan("cw-" + customer.getCode(), nodes, customer.getZone()));
            }
            return plans;
        }

        @Override
        protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
            return new TestPlan(plan.getCode(), nodes, plan.getZone());
        }

    }

}
