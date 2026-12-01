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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.SpeedAwareAssignment;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The inter-route searches on a mixed fleet (units of three, five and eight seats), with a plan cost that ignores the
 * vehicle and with one that depends on it ({@link SpeedAwareAssignment}: route length times the capacity of the
 * unit). With units of different sizes the repair passes of the assignment (relocate, exchange, reassign) take part
 * in almost every accepted move, and with a unit-dependent cost a move may be accepted only because of them, so the
 * guarantees are checked on the result as the plans report it: every customer served once, no unit booked twice, no
 * plan beyond the capacity of its unit, the summed plan cost never above the start, the cost of every plan the one
 * its own unit implies, and the caller's plan objects untouched. A real 2-opt is the local search throughout.
 */
class InterRouteMixedFleetTest {

    private static final int SEEDS = 3;
    private static final int[] SEATS = {3, 5, 8};

    /**
     * The customers in a seeded random order, cut into plans of one to three, so that every unit of the fleet can
     * carry every plan.
     */
    private static List<TestPlan> smallPlans(Problems.Problem problem, long seed) {
        List<TestNode> shuffled = new ArrayList<>(problem.customers());
        Collections.shuffle(shuffled, new Random(seed));
        Random random = new Random(seed * 31);
        List<TestPlan> plans = new ArrayList<>();
        for (int at = 0; at < shuffled.size(); ) {
            int size = Math.min(shuffled.size() - at, 1 + random.nextInt(3));
            plans.add(problem.plan("P" + plans.size(), shuffled.subList(at, at + size)));
            at += size;
        }
        return plans;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void everySearchKeepsTheSolutionValidAndNeverMoreExpensive(boolean costDependsOnTheUnit) {
        int improved = 0;
        int runs = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            int customerCount = 8 + (int) (seed % 4);
            // one unit per customer: enough for any way of cutting the customers into plans
            List<TestTrackable> fleet = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                fleet.add(new TestTrackable("T" + i, SEATS[i % SEATS.length]));
            }
            Problems.Problem open = Problems.random(seed, customerCount, 1, 1, 300);
            Problems.Problem shaped = seed % 2 == 0 ? InterRoutePlans.closed(open) : open;
            Problems.Problem problem = new Problems.Problem(shaped.name(), shaped.origin(), shaped.destination(),
                    shaped.customers(), fleet);
            TrackableAssignment<TestPlan, TestTrackable> assignment = costDependsOnTheUnit
                    ? new SpeedAwareAssignment(fleet) : new TestAssignment(fleet);
            List<TestPlan> start = smallPlans(problem, seed);
            assertThat(assignment.assign(start)).as("seed %d: the start is assignable", seed).isTrue();
            MatrixCostCalculation calculation = problem.calculation();
            LocalSearchAlgorithm<TestPlan> twoOpt = new TestTwoOpt(calculation, new AlwaysFeasibleChecker());
            TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), seed % 2 == 0);

            List<List<TestPlan>> results = new ArrayList<>();
            final List<TestPlan> snapshot = PlanInvariants.deepCopy(start);
            for (ExchangeRelocateType type : ExchangeRelocateType.values()) {
                results.add(new TestRelocate(calculation, assignment, twoOpt, insertion, type, 6, 2)
                        .apply(new ArrayList<>(start)));
                results.add(new TestExchange(calculation, assignment, twoOpt, insertion, type, 6, 2, true)
                        .apply(new ArrayList<>(start)));
            }
            results.add(new TestDestroyRepair(calculation, assignment, twoOpt, insertion, 2, 0)
                    .apply(new ArrayList<>(start)));
            results.add(new TestMerge(calculation, assignment, twoOpt).apply(new ArrayList<>(start)));

            long before = CostCalculation.totalCost(start);
            for (int i = 0; i < results.size(); i++) {
                List<TestPlan> result = results.get(i);
                final String run = "seed " + seed + ", run " + i + ", unit-dependent cost " + costDependsOnTheUnit;
                PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(),
                        problem.customers());
                PlanInvariants.assertEveryPlanHasTrackable(result);
                PlanInvariants.assertNoEmptyPlans(result);
                assertThat(CostCalculation.totalCost(result)).as(run).isLessThanOrEqualTo(before);
                for (TestPlan plan : result) {
                    long factor = costDependsOnTheUnit ? plan.getTrackable().getCapacity() : 1;
                    assertThat(plan.getCost()).as("%s: plan %s costs what its unit implies", run, plan.getCode())
                            .isEqualTo(PlanInvariants.referenceCost(plan) * factor);
                }
                improved += CostCalculation.totalCost(result) < before ? 1 : 0;
                runs++;
            }
            assertThat(start).as("seed %d: the caller's plan objects", seed).isEqualTo(snapshot);
        }
        // Random small plans leave a lot to gain; a sweep in which hardly anything moved would prove nothing.
        assertThat(improved).as("runs that lowered the cost, of %d", runs).isGreaterThan(runs * 3 / 4);
    }

}
