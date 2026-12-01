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

package com.github.liliumsoftware.optimization.balance;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestNodeBalance;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins which state {@link AbstractNodeBalanceAlgorithm} returns when its last step did not narrow the spread: the best
 * state seen (smallest spread, then cheapest), which is the input when the step only made the plans more expensive and
 * the step's result when it made them cheaper.
 *
 * <p>Both tests use customer counts 1, 1, 3, 3 with a threshold of 2 and a fleet of a one-seat, a two-seat and two
 * three-seat vehicles. The first step moves a customer into {@code p1} (the first of the two smallest plans), giving
 * 2, 1, 2, 3: the spread is still 2. The step that would follow, a customer of {@code p4} into {@code p2}, needs four
 * vehicles with two seats or more and is refused, and no other plan may receive (the largest plan exceeds {@code p1}
 * by one only), so the run ends on a state whose spread equals the input's.
 */
class NodeBalanceBestStateTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode a = TestNode.customer("A", 10, 0, 1);
    private final TestNode b = TestNode.customer("B", -10, 0, 1);
    private final TestNode c1 = TestNode.customer("C1", 0, 100, 1);
    private final TestNode c2 = TestNode.customer("C2", 0, 110, 1);
    private final TestNode d1 = TestNode.customer("D1", 0, -100, 1);
    private final TestNode d2 = TestNode.customer("D2", 0, -110, 1);
    private final TestNode d3 = TestNode.customer("D3", 0, -120, 1);

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getNodes().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    private TestPlan plan(String code, TestNode... customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(List.of(customers));
        return new TestPlan(code, nodes);
    }

    /**
     * Balances {@code [A]}, {@code [B]}, {@code [C1, C2, third]} and {@code [D1, D2, D3]} with a threshold of 2.
     */
    private List<TestPlan> balance(TestNode third, List<TestPlan> plans) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, a, b, c1, c2, third, d1, d2, d3));
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("S1", 1), new TestTrackable("S2", 2),
                new TestTrackable("S3", 3), new TestTrackable("S4", 3)));
        assertThat(assignment.assign(plans)).isTrue();
        return new TestNodeBalance(calculation, assignment,
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), 2).doOperation(List.of(), plans);
    }

    @Test
    void aStepThatKeepsTheSpreadAndCostsMoreIsNotReturned() {
        // Every customer of p3 and p4 is at least 100 from the depot on the y axis, A and B are 10 away on the x axis:
        // the input costs 10 + 10 + 120 + 120 = 260. The cheapest transfer into p1 is C1 (O-A-C1 = 10 + 110 = 120 while
        // p3 stays at 120): 370 in total. Same spread, more expensive, and nothing follows: the input is the best state
        // seen and comes back as the very list that was passed in.
        TestNode c3 = TestNode.customer("C3", 0, 120, 1);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", a), plan("p2", b), plan("p3", c1, c2, c3),
                plan("p4", d1, d2, d3)));
        List<TestPlan> originals = List.copyOf(plans);

        List<TestPlan> result = balance(c3, plans);

        assertThat(result).isSameAs(plans);
        assertThat(plans).hasSize(4);
        for (int i = 0; i < originals.size(); i++) {
            assertThat(plans.get(i)).as("plan %d", i).isSameAs(originals.get(i));
        }
        assertThat(routes(result)).containsExactly(List.of("p1", "O", "A"), List.of("p2", "O", "B"),
                List.of("p3", "O", "C1", "C2", "C3"), List.of("p4", "O", "D1", "D2", "D3"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(260);
    }

    @Test
    void aStepThatKeepsTheSpreadButLowersTheCostIsReturned() {
        // p3 ends with a stray customer M(12,0) right behind A: O-C1-C2-M costs 100 + 10 + 122 = 232, the input 372.
        // Moving M into p1 gives O-A-M = 12 and O-C1-C2 = 110, 252 in total, by far the cheapest transfer. The spread
        // is still 2 and nothing follows, but the state is cheaper than the input, so it is the best state seen.
        TestNode stray = TestNode.customer("M", 12, 0, 1);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", a), plan("p2", b), plan("p3", c1, c2, stray),
                plan("p4", d1, d2, d3)));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(372);

        List<TestPlan> result = balance(stray, plans);

        assertThat(routes(result)).containsExactly(List.of("p1", "O", "A", "M"), List.of("p2", "O", "B"),
                List.of("p3", "O", "C1", "C2"), List.of("p4", "O", "D1", "D2", "D3"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(252);
        assertThat(result).extracting(TestPlan::getCustomerCount).containsExactly(2, 1, 2, 3);
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertCustomerCountWithinCapacity(result);
        assertThat(routes(plans)).as("the caller's plans are untouched").containsExactly(List.of("p1", "O", "A"),
                List.of("p2", "O", "B"), List.of("p3", "O", "C1", "C2", "M"), List.of("p4", "O", "D1", "D2", "D3"));
    }

}
