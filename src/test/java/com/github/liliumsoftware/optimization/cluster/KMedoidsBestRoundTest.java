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

package com.github.liliumsoftware.optimization.cluster;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins which plans {@link AbstractKMedoidsAlgorithm} returns: customers a round could not place are offered again in
 * later rounds, and the result is the best round (most customers served, then lowest total cost), not the last one,
 * also when a later round serves fewer customers or an interrupt ends the run early.
 */
class KMedoidsBestRoundTest {

    /**
     * A k-medoids run on {@code units} capacity-{@code capacity} units that records its seeds and lets customers coded
     * {@code X…} join only the cluster of medoid {@code M}.
     */
    private static AbstractKMedoidsAlgorithm<TestPlan, TestNode> kMedoids(MatrixCostCalculation calculation,
            int units, int capacity, TestInsertion insertion, List<String> seeds) {
        return new AbstractKMedoidsAlgorithm<>(calculation,
                new TestAssignment(List.of(new TestTrackable("T", capacity, units, false))), insertion) {
            @Override
            protected TestPlan getNewPlan(TestNode depot, TestNode customer) {
                seeds.add(customer.getCode());
                return new TestPlan("km-" + customer.getCode(), List.of(depot, customer));
            }

            @Override
            protected List<TestNode> getMedoids(TestNode node, List<TestNode> medoids) {
                if (node.getCode().startsWith("X")) {
                    return medoids.stream().filter(m -> m.getCode().equals("M")).toList();
                }
                return medoids;
            }
        };
    }

    /**
     * The three-round instance of the interrupt tests: C0 alone on the first plan, the other four on the second.
     */
    private static List<TestPlan> threeRoundPlans(TestNode origin, List<TestNode> customers) {
        List<TestNode> second = new ArrayList<>(List.of(origin));
        second.addAll(customers.subList(1, customers.size()));
        return new ArrayList<>(List.of(new TestPlan("p0", List.of(origin, customers.getFirst())),
                new TestPlan("p1", second)));
    }

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getNodes().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    @Test
    void aCustomerARoundCouldNotPlaceIsOfferedAgainInLaterRounds() {
        // Customers on the x axis: Y(0), M(10), A(20), X1(100), X2(101); the depot is at (0,-50). The input plan's
        // medoid is A (191 against M's 201), so round one seeds A and X1, X2 find no admissible medoid: round one
        // serves Y, M, A for 70. Its medoid is M (20), so round two seeds M. Before, X1 and X2 belonged to neither the
        // current plans nor unplannedNodes and were never offered again; now round two places them, serving all five
        // customers for 151 — more customers beat the lower cost of round one. Its medoid A repeats round one's set.
        TestNode origin = TestNode.origin("O", 0, -50);
        TestNode y = TestNode.customer("Y", 0, 0, 1);
        TestNode m = TestNode.customer("M", 10, 0, 1);
        TestNode a = TestNode.customer("A", 20, 0, 1);
        TestNode x1 = TestNode.customer("X1", 100, 0, 1);
        TestNode x2 = TestNode.customer("X2", 101, 0, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, y, m, a, x1, x2));
        List<String> seeds = new ArrayList<>();
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("p", List.of(origin, y, m, a, x1, x2))));

        TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);

        List<TestPlan> result = kMedoids(calculation, 1, 9, insertion, seeds).apply(origin, List.of(), plans);

        assertThat(seeds).containsExactly("A", "M");
        assertThat(result).singleElement().extracting(TestPlan::getCode).isEqualTo("km-M");
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(y, m, a, x1, x2));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(151);
    }

    @Test
    void aLaterRoundThatServesFewerCustomersDoesNotReplaceTheBest() {
        // The same customers, but the input plan holds M alone and the others are unplanned. Round one seeds M, the
        // one cluster X1 and X2 may join: Y (10 from M, ahead of the equally close A in input order) goes in front of M
        // at no extra cost, A behind it, then X1 and X2 at the end: O-Y-M-A-X1-X2 = 50 + 10 + 10 + 80 + 1 = 151, all
        // five customers. The medoid of those five is A (191 against M's 201), so round two seeds A: X1 and X2 find no
        // admissible medoid and only M and Y join, O-Y-M-A = 70. Its medoid is M again (20), which repeats round one's
        // set and ends the run. Round two is cheaper but serves three customers instead of five, so round one stays.
        TestNode origin = TestNode.origin("O", 0, -50);
        TestNode y = TestNode.customer("Y", 0, 0, 1);
        TestNode m = TestNode.customer("M", 10, 0, 1);
        TestNode a = TestNode.customer("A", 20, 0, 1);
        TestNode x1 = TestNode.customer("X1", 100, 0, 1);
        TestNode x2 = TestNode.customer("X2", 101, 0, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, y, m, a, x1, x2));
        List<String> seeds = new ArrayList<>();
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("p", List.of(origin, m))));

        TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);

        List<TestPlan> result = kMedoids(calculation, 1, 9, insertion, seeds)
                .apply(origin, List.of(y, a, x1, x2), plans);

        assertThat(seeds).as("round two ran, around A").containsExactly("M", "A");
        assertThat(result).singleElement().extracting(TestPlan::getCode).isEqualTo("km-M");
        assertThat(result.getFirst().getCustomers()).containsExactly(y, m, a, x1, x2);
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(151);
    }

    @Test
    void anInterruptReturnsTheBestRoundSoFarNotTheRoundInProgress() {
        // Two units, plans [C0] and [C1, C2, C3, C4]; Manhattan distances C0-C1 16, C0-C2 12, C0-C3 26, C0-C4 35,
        // C1-C2 26, C1-C3 40, C1-C4 31, C2-C3 14, C2-C4 37, C3-C4 29; depot to C0..C4: 19, 33, 15, 7, 22.
        // Round one: medoids C0 and C2 (77 against C3's 83 and 97 for C1 and C4). C3 joins C2 (14), C1 joins C0 (16),
        // C4 joins C0 (35 against 37): O-C0-C1-C4 (19 + 16 + 31) + O-C3-C2 (7 + 14) = 87.
        // Round two: medoids C1 (47 against C0's 51) and C3 (tied with C2, first in the route):
        // O-C0-C1 (35) + O-C3-C2-C4 (7 + 14 + 37) = 93, worse than round one.
        // Round three: medoids C0 (tied with C1, first in the route) and C3 (43):
        // O-C2-C0-C1 (15 + 12 + 16) + O-C3-C4 (7 + 29) = 79, the best round; its medoids C0 and C3 repeat.
        // An interrupt raised during round two's first insertion lets round two finish and then stops the run: the
        // result is round one (87), neither the round in progress (93) nor the round three an uninterrupted run goes
        // on to (79).
        TestNode origin = TestNode.origin("O", 0, 0);
        List<TestNode> customers = List.of(TestNode.customer("C0", -16, 3, 1), TestNode.customer("C1", -15, 18, 1),
                TestNode.customer("C2", -11, -4, 1), TestNode.customer("C3", 0, -7, 1),
                TestNode.customer("C4", 10, 12, 1));
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(customers);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        List<String> seeds = new ArrayList<>();
        AtomicInteger insertions = new AtomicInteger();
        List<AbstractKMedoidsAlgorithm<TestPlan, TestNode>> holder = new ArrayList<>();
        TestInsertion interrupting = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false) {
            @Override
            public boolean insert(List<TestPlan> plans, TestNode customer, int... index) {
                if (insertions.incrementAndGet() == 4) {
                    holder.getFirst().interrupt();
                }
                return super.insert(plans, customer, index);
            }
        };
        holder.add(kMedoids(calculation, 2, 5, interrupting, seeds));

        List<TestPlan> result = holder.getFirst().apply(origin, List.of(), threeRoundPlans(origin, customers));
        List<String> uninterruptedSeeds = new ArrayList<>();
        List<TestPlan> uninterrupted = kMedoids(calculation, 2, 5,
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), uninterruptedSeeds)
                .apply(origin, List.of(), threeRoundPlans(origin, customers));

        assertThat(seeds).as("round two ran, round three did not").containsExactly("C0", "C2", "C1", "C3");
        assertThat(insertions).as("rounds one and two placed three customers each").hasValue(6);
        assertThat(routes(result)).containsExactly(List.of("km-C0", "O", "C0", "C1", "C4"),
                List.of("km-C2", "O", "C3", "C2"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(87);
        // The control: without the interrupt the run goes on to round three and returns it.
        assertThat(uninterruptedSeeds).containsExactly("C0", "C2", "C1", "C3", "C0", "C3");
        assertThat(routes(uninterrupted)).containsExactly(List.of("km-C0", "O", "C2", "C0", "C1"),
                List.of("km-C3", "O", "C3", "C4"));
        assertThat(PlanInvariants.referenceTotalCost(uninterrupted)).isEqualTo(79);
    }

}
