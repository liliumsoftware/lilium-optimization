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

package com.github.liliumsoftware.optimization.localsearch;

import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2-opt is validated by invariants rather than fixed expected tours: it must never worsen a tour, must return
 * a valid permutation and must stop at a local optimum of its own neighbourhood (checked by enumerating that
 * neighbourhood independently, not only by running the search twice). Where the optimum is provably reached, on a line
 * from its end, the result is compared with it.
 *
 * <p>Every test is bounded by a timeout: a search that accepts a move that is not strictly cheaper cycles between
 * equal-cost tours forever, and without the bound that shows as a build that never finishes instead of a failure.
 */
@Timeout(10)
class TwoOptTest {

    /**
     * Independent local-optimum oracle: no reversal of a segment {@code [i, j)} that starts at a customer (the moves
     * the closed 2-opt tries on an open plan, {@code j} up to the end) is cheaper under the Manhattan reference cost.
     * The idempotence check alone would also pass for a 2-opt that never moves anything.
     */
    private static void assertNoSingleReversalIsCheaper(List<TestNode> nodes, long seed) {
        long cost = PlanInvariants.referenceCost(nodes);
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).getType() != Nodeable.Type.CUSTOMER) {
                continue;
            }
            for (int j = i + 2; j <= nodes.size(); j++) {
                List<TestNode> reversed = new ArrayList<>(nodes.subList(0, i));
                List<TestNode> segment = new ArrayList<>(nodes.subList(i, j));
                Collections.reverse(segment);
                reversed.addAll(segment);
                reversed.addAll(nodes.subList(j, nodes.size()));
                assertThat(PlanInvariants.referenceCost(reversed))
                        .as("reversing [%d, %d) of %s (seed %d)", i, j, nodes, seed).isGreaterThanOrEqualTo(cost);
            }
        }
    }

    private MatrixCostCalculation calc(List<TestNode> nodes) {
        MatrixCostCalculation calc = new MatrixCostCalculation();
        calc.initializeCostMatrix(nodes);
        return calc;
    }

    private long tourCost(MatrixCostCalculation calc, List<TestNode> nodes) {
        long cost = 0;
        for (int i = 0; i < nodes.size() - 1; i++) {
            cost += calc.calculateCost(nodes.get(i), nodes.get(i + 1));
        }
        return cost;
    }

    @Test
    void openPlanReversalMayMoveTheLastCustomer() {
        // Regression: the reversal bound excluded the last node unconditionally, so on an OPEN plan the final
        // customer could never move and O->C->A->B (60) got stuck at O->A->C->B (40) although O->A->B->C costs 30.
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 0, 30);
        MatrixCostCalculation calc = calc(List.of(origin, a, b, c));

        TestPlan plan = new TestPlan("p", List.of(origin, c, a, b));  // O->C->A->B = 30 + 20 + 10 = 60
        long before = calc.calculateCost(plan);
        TestPlan result = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan);

        assertThat(before).isEqualTo(60);
        assertThat(result.getNodes()).containsExactly(origin, a, b, c);
        assertThat(tourCost(calc, result.getNodes())).isEqualTo(30);
        assertThat(result.getNodes().getFirst()).isEqualTo(origin);
    }

    @Test
    void closedPlanReversalPinsTheDestinationLast() {
        // With a trailing DESTINATION the endpoints are fixed and only the interior is reordered.
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 0, 30);
        TestNode depot = TestNode.destination("D", 0, 40);   // beyond C, so O-A-B-C-D (40) is the unique optimum
        MatrixCostCalculation calc = calc(List.of(origin, a, b, c, depot));

        TestPlan plan = new TestPlan("p", List.of(origin, c, a, b, depot));  // 30 + 20 + 10 + 20 = 80
        TestPlan result = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan);

        assertThat(result.getNodes().getFirst()).isEqualTo(origin);
        assertThat(result.getNodes().getLast()).isEqualTo(depot);
        assertThat(result.getNodes()).containsExactly(origin, a, b, c, depot);
        assertThat(tourCost(calc, result.getNodes())).isEqualTo(40);
    }

    @Test
    void aDestinationIsNeverPartOfAReversalEvenWhenMovingItWouldBeCheaper() {
        // O(0,0) A(0,30) B(0,20) with the depot D(0,10) between the origin and the customers: O-A-B-D costs
        // 30 + 10 + 10 = 50. The only reversal that leaves D last, [A, B], gives O-B-A-D = 20 + 10 + 20 = 50, not
        // cheaper, so the plan is returned as it is. A reversal that reached the last stop would find
        // O-D-B-A = 10 + 10 + 10 = 30 and end the route at a customer.
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 0, 30);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode depot = TestNode.destination("D", 0, 10);
        MatrixCostCalculation calc = calc(List.of(origin, a, b, depot));
        TestPlan plan = new TestPlan("p", List.of(origin, a, b, depot));

        TestPlan result = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan);

        assertThat(result.getNodes()).containsExactly(origin, a, b, depot);
        assertThat(result).as("nothing strictly cheaper keeps the depot last").isSameAs(plan);
    }

    @ParameterizedTest
    @ValueSource(longs = {1L, 2L, 7L, 42L, 123L, 2024L, 99999L})
    void neverWorsensAndSettlesAtALocalOptimum(long seed) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 40; trial++) {
            int n = 3 + random.nextInt(5);   // 3..7 customers
            TestNode origin = TestNode.origin("O", 0, 0);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                customers.add(TestNode.customer("C" + i, random.nextInt(50), random.nextInt(50)));
            }
            List<TestNode> all = new ArrayList<>();
            all.add(origin);
            all.addAll(customers);

            List<TestNode> shuffled = new ArrayList<>(customers);
            Collections.shuffle(shuffled, random);
            List<TestNode> initial = new ArrayList<>();
            initial.add(origin);
            initial.addAll(shuffled);

            TestPlan plan = new TestPlan("p", initial);
            MatrixCostCalculation calc = calc(all);
            long before = calc.calculateCost(plan);
            TestTwoOpt twoOpt = new TestTwoOpt(calc, new AlwaysFeasibleChecker());
            TestPlan result = twoOpt.apply(plan.copy());
            long after = tourCost(calc, result.getNodes());

            assertThat(after).as("never worsens (seed %d)", seed).isLessThanOrEqualTo(before);
            assertThat(result.getNodes()).as("valid permutation (seed %d)", seed)
                    .containsExactlyInAnyOrderElementsOf(initial);
            assertThat(result.getNodes().getFirst()).isEqualTo(origin);   // endpoint preserved

            // Local optimum: a second pass cannot improve further, and no reversal the search may try is cheaper.
            // (Comparing with the brute-force optimum would prove nothing: every order costs at least the optimum.)
            TestPlan again = twoOpt.apply(result.copy());
            assertThat(tourCost(calc, again.getNodes())).isEqualTo(after);
            assertNoSingleReversalIsCheaper(result.getNodes(), seed);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {5L, 55L, 555L})
    void onALineFromItsEndTheSearchProvablyReachesTheOptimum(long seed) {
        // Customers at distinct points of a line that starts at the origin, open route. An order that is not sorted by
        // distance has an improving reversal: let s be the nearest customer that is not yet in its sorted place k and
        // reverse the segment from place k up to and including s. The edge into place k gets shorter by c(s, p_k), and
        // the edge behind s (if any) gets longer by less than that or shorter. So the search can only stop at the
        // sorted order, whose cost is the distance of the farthest customer: the optimum.
        Random random = new Random(seed);
        for (int trial = 0; trial < 30; trial++) {
            TestNode origin = TestNode.origin("O", 0, 0);
            List<TestNode> sorted = new ArrayList<>();
            int y = 0;
            int customerCount = 3 + random.nextInt(6);
            for (int i = 0; i < customerCount; i++) {
                y += 1 + random.nextInt(20);
                sorted.add(TestNode.customer("C" + i, 0, y));
            }
            List<TestNode> shuffled = new ArrayList<>(sorted);
            Collections.shuffle(shuffled, random);
            List<TestNode> initial = new ArrayList<>(List.of(origin));
            initial.addAll(shuffled);
            List<TestNode> expected = new ArrayList<>(List.of(origin));
            expected.addAll(sorted);

            TestPlan result = new TestTwoOpt(calc(initial), new AlwaysFeasibleChecker())
                    .apply(new TestPlan("p", initial));

            assertThat(result.getNodes()).as("seed %d, from %s", seed, initial).containsExactlyElementsOf(expected);
            assertThat(PlanInvariants.referenceCost(result)).isEqualTo(y);
        }
    }

    @Test
    void isDeterministicAcrossRuns() {
        TestNode origin = TestNode.origin("O", 0, 0);
        List<TestNode> nodes = List.of(origin,
                TestNode.customer("A", 5, 9), TestNode.customer("B", 30, 1),
                TestNode.customer("C", 12, 40), TestNode.customer("D", 3, 3));
        MatrixCostCalculation calc = calc(nodes);
        TestPlan plan = new TestPlan("p", nodes);

        TestPlan first = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan.copy());
        TestPlan second = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan.copy());
        assertThat(first.getNodes()).isEqualTo(second.getNodes());
    }

    @Test
    void singleCustomerTourIsUnchanged() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 4, 4);
        MatrixCostCalculation calc = calc(List.of(origin, a));
        TestPlan plan = new TestPlan("p", List.of(origin, a));
        TestPlan result = new TestTwoOpt(calc, new AlwaysFeasibleChecker()).apply(plan);
        assertThat(result.getNodes()).containsExactly(origin, a);
    }

}
