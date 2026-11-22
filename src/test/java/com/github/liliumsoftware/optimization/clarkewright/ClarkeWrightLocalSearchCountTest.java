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
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins how often a Clarke-Wright construction runs its local search: about once per accepted merge (the merged plan,
 * plus the plans a merge moves to another unit), not once per resource-holding plan for every merge. A count, not a
 * time: the same instances took 794 to 1 106 local searches when every plan was searched again after every merge, and
 * take 170 to 185 now.
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightLocalSearchCountTest {

    private static final int CUSTOMERS = 60;
    private static final List<Double> LAMBDAS = List.of(0.8, 1.0, 1.3);

    @Test
    void theLocalSearchRunsAboutOncePerMergeNotOncePerPlanAndMerge() {
        for (long seed = 1; seed <= 3; seed++) {
            Problems.Problem open = Problems.random(seed, CUSTOMERS, 8, 10, 5000);
            Problems.Problem closed = new Problems.Problem(open.name() + " closed", open.origin(),
                    TestNode.destination("D", 700, -400), open.customers(), open.trackables());
            for (Problems.Problem problem : List.of(open, closed)) {
                MatrixCostCalculation calculation = problem.calculation();
                CountingTwoOpt localSearch = new CountingTwoOpt(calculation);

                List<TestPlan> plans = new TestClarkeWright(calculation, problem.assignment(), localSearch,
                        problem.destination(), OptimizationType.NO_RESTRICTION, LAMBDAS)
                        .plan(problem.origin(), problem.customers());

                PlanInvariants.assertValidSolution(plans, problem.origin(), problem.destination(),
                        problem.customers());
                // Each sweep makes fewer than CUSTOMERS merges; twice that leaves room for the plans a merge moves to
                // another unit and for the final pass, and is still less than half of what searching every plan
                // after every merge costs here.
                assertThat(localSearch.calls).as("local searches for %s", problem.name())
                        .hasValueLessThan(2 * CUSTOMERS * LAMBDAS.size());
            }
        }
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

}
