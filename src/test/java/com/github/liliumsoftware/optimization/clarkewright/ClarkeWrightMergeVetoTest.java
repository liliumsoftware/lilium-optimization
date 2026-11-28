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
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the pre-assignment veto {@link AbstractClarkeWrightAlgorithm#isMergeable}. A veto implied by the assignment
 * (the combined load exceeds every vehicle) leaves the result identical, route for route and unit for unit, while the
 * refused attempts no longer run the assignment; and a walk in which every merge is vetoed still ends.
 */
class ClarkeWrightMergeVetoTest {

    private static List<TestPlan> construct(Problems.Problem problem, AtomicLong assignCalls, boolean veto,
            boolean twoOpt) {
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        LocalSearchAlgorithm<TestPlan> localSearch = twoOpt
                ? new TestTwoOpt(calculation, new AlwaysFeasibleChecker())
                : new LocalSearchAlgorithm<>() {
                    @Override
                    public TestPlan apply(TestPlan plan) {
                        return plan;
                    }
                };
        TestClarkeWright clarkeWright = new TestClarkeWright(calculation, assignment, localSearch,
                problem.destination(), OptimizationType.NO_RESTRICTION);
        if (veto) {
            clarkeWright.withLoadVeto();
        }
        List<TestPlan> plans = clarkeWright.plan(problem.origin(), problem.customers());
        assignCalls.set(assignment.hookCalls());
        return plans;
    }

    private static String layout(List<TestPlan> plans) {
        StringBuilder text = new StringBuilder();
        for (TestPlan plan : plans) {
            text.append(plan.getCode()).append('@').append(plan.getTrackable()).append(':');
            plan.getNodes().forEach(node -> text.append(node.getCode()).append(','));
            text.append(';');
        }
        return text.toString();
    }

    @Test
    void aVetoImpliedByTheAssignmentLeavesTheResultIdenticalAndSkipsTheAssignment() {
        long withoutVeto = 0;
        long withVeto = 0;
        Random random = new Random(20261120L);
        for (int seed = 0; seed < 24; seed++) {
            int customers = 20 + random.nextInt(60);
            int capacity = 3 + random.nextInt(8);
            int vehicles = (customers + capacity - 1) / capacity + random.nextInt(3);
            Problems.Problem problem = Problems.random(seed, customers, vehicles, capacity, 2_000);
            AtomicLong plainCalls = new AtomicLong();
            AtomicLong vetoCalls = new AtomicLong();
            boolean twoOpt = seed % 2 == 0;

            List<TestPlan> plain = construct(problem, plainCalls, false, twoOpt);
            List<TestPlan> vetoed = construct(problem, vetoCalls, true, twoOpt);

            assertThat(layout(vetoed)).as("seed %d", seed).isEqualTo(layout(plain));
            PlanInvariants.assertCustomerCountWithinCapacity(vetoed);
            PlanInvariants.assertTrackablesAreDistinct(vetoed);
            withoutVeto += plainCalls.get();
            withVeto += vetoCalls.get();
        }
        // the veto only removes assignment runs of attempts that were refused anyway
        assertThat(withVeto).isLessThan(withoutVeto / 2);
    }

    @Test
    void aWalkInWhichTheVetoRefusesEveryMergeStillEnds() {
        // A single vehicle of capacity 3 and three customers: every merge fits, the veto never fires.
        Problems.Problem problem = Problems.random(7, 3, 1, 3, 100);
        AtomicLong calls = new AtomicLong();
        assertThat(construct(problem, calls, true, false)).hasSize(1);

        // Capacity 1: every merge exceeds the largest vehicle; the veto refuses all of them, nothing is merged and the
        // walk still ends (retry passes only follow accepted merges).
        Problems.Problem single = Problems.random(7, 4, 4, 1, 100);
        List<TestPlan> plans = construct(single, new AtomicLong(), true, false);
        assertThat(plans).hasSize(4).allSatisfy(plan -> assertThat(plan.getCustomerCount()).isOne());
    }

}
