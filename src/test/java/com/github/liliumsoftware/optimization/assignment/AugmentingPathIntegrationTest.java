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

package com.github.liliumsoftware.optimization.assignment;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End to end: with {@link TrackableAssignment#isAugmentingPathRepair()} on, Clarke-Wright serves a customer the default
 * leaves out and exchange accepts a move the default refuses, on hand-built instances with a heterogeneous fleet and
 * the largest-unit-first preference. Every outcome is checked with the independent oracle of {@link PlanInvariants}.
 */
class AugmentingPathIntegrationTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DESTINATION = TestNode.destination("D", 0, 0);

    private static List<String> routes(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getTrackable() + p.getCustomers().stream().map(TestNode::getCode).toList()
                .toString()).toList();
    }

    // ---------------------------------------------------------------- Clarke-Wright

    /**
     * Zone Z1 holds a and b, zone Z2 holds c, d and e, and the zones never merge. The fleet is Big (3) and Mid (2),
     * offered largest first. The route (a, b) is built first and takes Big; (d, e) then takes Mid; adding c to it
     * needs Big, which only a hand-over of (a, b) to Mid frees, and the greedy re-assignment of a merge has no repair.
     */
    private static List<TestPlan> zonedClarkeWright(boolean augmentingPaths, List<TestNode> customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        nodes.addAll(customers);
        nodes.add(DESTINATION);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        calculation.initializeCostMatrix(nodes);
        TestAssignment assignment = TestAssignment.preferringLargest(List.of(new TestTrackable("Big", 3),
                new TestTrackable("Mid", 2)));
        if (augmentingPaths) {
            assignment.withAugmentingPaths();
        }
        return new ArrayList<>(new TestClarkeWright(calculation, assignment, new RecostingLocalSearch(calculation),
                DESTINATION, OptimizationType.LOCATION_ZONE).plan(ORIGIN, customers));
    }

    @Test
    void clarkeWrightServesTheCustomerTheGreedyReassignmentLeavesOut() {
        List<TestNode> customers = List.of(TestNode.customer("a", "Z1", 0, 300, 1),
                TestNode.customer("b", "Z1", 10, 300, 1), TestNode.customer("c", "Z2", 200, 0, 1),
                TestNode.customer("d", "Z2", 200, 10, 1), TestNode.customer("e", "Z2", 200, 20, 1));

        List<TestPlan> byDefault = zonedClarkeWright(false, customers);
        List<TestPlan> matched = zonedClarkeWright(true, customers);

        assertThat(routes(byDefault)).containsExactly("Big#0[a, b]", "Mid#0[d, e]");
        assertThat(routes(matched)).containsExactly("Mid#0[a, b]", "Big#0[c, d, e]");
        PlanInvariants.assertValidSolution(byDefault, ORIGIN, DESTINATION, customers.stream()
                .filter(c -> !c.getCode().equals("c")).toList());
        PlanInvariants.assertValidSolution(matched, ORIGIN, DESTINATION, customers);
        PlanInvariants.assertEveryPlanHasTrackable(matched);
    }

    // ---------------------------------------------------------------- exchange

    private static final List<TestNode> CUSTOMERS = List.of(TestNode.customer("C0", 70, 100, 1),
            TestNode.customer("C1", -90, -40, 1), TestNode.customer("C2", 10, 50, 1),
            TestNode.customer("C3", -30, -50, 1), TestNode.customer("C4", 100, 30, 1),
            TestNode.customer("C5", -90, 20, 1), TestNode.customer("C6", 30, 90, 1),
            TestNode.customer("C7", 30, -80, 1), TestNode.customer("C8", 80, 90, 1));

    private static TestNode customer(String code) {
        return CUSTOMERS.stream().filter(c -> c.getCode().equals(code)).findFirst().orElseThrow();
    }

    private static TestPlan route(String code, String... customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        for (String customer : customers) {
            nodes.add(customer(customer));
        }
        nodes.add(DESTINATION);
        return new TestPlan(code, nodes);
    }

    /**
     * Units T0 (3), T1 (2), T2 (1), T3 (3), offered largest first (ties by code, descending).
     */
    private static TestAssignment fleet(boolean augmentingPaths) {
        TestAssignment assignment = TestAssignment.preferringLargest(List.of(new TestTrackable("T0", 3),
                new TestTrackable("T1", 2), new TestTrackable("T2", 1), new TestTrackable("T3", 3)));
        return augmentingPaths ? assignment.withAugmentingPaths() : assignment;
    }

    private static List<TestPlan> start(TestAssignment assignment) {
        List<TestPlan> plans = new ArrayList<>(List.of(route("r1", "C6", "C0", "C8"), route("r2", "C3", "C1", "C5"),
                route("r3", "C2", "C4"), route("r4", "C7")));
        assertThat(assignment.assign(plans)).isTrue();
        return plans;
    }

    @Test
    void theExchangedRoutesNeedTwoHandOversWhichOnlyTheMatchingFinds() {
        // The cheaper candidate exchange finds: r1 (C6, C2) and r3 (C0, C8, C4) after swapping C0, C8 for C2. In plan
        // order greedy gives r1 T3 and r2 T0, so r3 (3 customers) finds only T1 (2) and T2 (1). Relocate cannot help:
        // taking T3 from r1 leaves r1 (2) only T2, and taking T0 from r2 (3) leaves it nothing. Every plan fits when r3
        // takes T3, r1 takes T1 from r4 and r4 takes T2.
        for (boolean augmentingPaths : List.of(false, true)) {
            List<TestPlan> candidate = new ArrayList<>(List.of(route("r1", "C6", "C2"), route("r2", "C3", "C1", "C5"),
                    route("r3", "C0", "C8", "C4"), route("r4", "C7")));

            assertThat(fleet(augmentingPaths).assign(new ArrayList<>(), candidate)).isEqualTo(augmentingPaths);
            if (augmentingPaths) {
                assertThat(routes(candidate)).containsExactly("T1#0[C6, C2]", "T0#0[C3, C1, C5]",
                        "T3#0[C0, C8, C4]", "T2#0[C7]");
            }
        }
    }

    @Test
    void exchangeAcceptsTheCheaperMoveTheDefaultMustRefuse() {
        List<List<TestPlan>> results = new ArrayList<>();
        for (boolean augmentingPaths : List.of(false, true)) {
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
            nodes.addAll(CUSTOMERS);
            nodes.add(DESTINATION);
            MatrixCostCalculation calculation = new MatrixCostCalculation();
            calculation.initializeCostMatrix(nodes);
            TestAssignment assignment = fleet(augmentingPaths);
            List<TestPlan> plans = start(assignment);
            assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(1200);

            List<TestPlan> improved = new ArrayList<>(new TestExchange(calculation, assignment,
                    new RecostingLocalSearch(calculation), new TestInsertion(calculation, new AlwaysFeasibleChecker(),
                    false), ExchangeRelocateType.SIMPLE, 5, 2, true).apply(plans));

            PlanInvariants.assertValidSolution(improved, ORIGIN, DESTINATION, CUSTOMERS);
            PlanInvariants.assertEveryPlanHasTrackable(improved);
            results.add(improved);
        }
        assertThat(PlanInvariants.referenceTotalCost(results.get(0))).as("default: no move accepted").isEqualTo(1200);
        assertThat(PlanInvariants.referenceTotalCost(results.get(1))).as("with augmenting paths").isEqualTo(1180);
        assertThat(routes(results.get(1))).containsExactly("T1#0[C6, C2]", "T0#0[C3, C1, C5]", "T3#0[C0, C8, C4]",
                "T2#0[C7]");
    }

}
