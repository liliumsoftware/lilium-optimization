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

package com.github.liliumsoftware.optimization.metaheuristic;

import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.PARAMETERS;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The built-in destroy operators ({@link AlnsDestroyOperator}) on a hand-made instance: copy on write, conservation of
 * the customers, the requested count, pinned stops, determinism for a seed, and the greedy limit of worst and related
 * removal against independent oracles.
 */
class AlnsDestroyOperatorTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("D", 0, 0);
    private static final List<List<TestNode>> ROUTES = List.of(
            List.of(TestNode.customer("A", 0, 10, 1), TestNode.customer("B", 0, 20, 1),
                    TestNode.customer("C", 50, 25, 1)),
            List.of(TestNode.customer("E", 10, 0, 1), TestNode.customer("F", 20, 3, 1)),
            List.of(TestNode.customer("G", -10, -10, 1), TestNode.customer("H", -20, -12, 1),
                    TestNode.customer("I", -31, -5, 1), TestNode.customer("J", -45, 40, 1)));

    private static List<TestPlan> plans() {
        List<TestPlan> plans = new ArrayList<>();
        for (int i = 0; i < ROUTES.size(); i++) {
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
            nodes.addAll(ROUTES.get(i));
            nodes.add(DEPOT);
            plans.add(new TestPlan("r" + i, nodes));
        }
        return plans;
    }

    private static MatrixCostCalculation calculation() {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
        ROUTES.forEach(nodes::addAll);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    private static TestAlns alns(MatrixCostCalculation calculation, AlnsParameters parameters) {
        return AlnsFixtures.alns(calculation, new TestAssignment(List.of(new TestTrackable("T", 9, 3, false))), 9,
                new NoOpLocalSearch(), parameters);
    }

    private static List<String> codes(List<TestNode> nodes) {
        return nodes.stream().map(TestNode::getCode).toList();
    }

    @ParameterizedTest
    @EnumSource(AlnsDestroyOperator.class)
    void removalCopiesOnWriteAndConservesTheCustomers(AlnsDestroyOperator operator) {
        MatrixCostCalculation calculation = calculation();
        TestAlns alns = alns(calculation, PARAMETERS);
        for (long seed = 1; seed <= 20; seed++) {
            List<TestPlan> originals = plans();
            final List<TestPlan> snapshots = PlanInvariants.deepCopy(originals);
            List<TestPlan> plans = new ArrayList<>(originals);

            List<TestNode> removed = alns.destroyWith(operator, plans, 3, seed);

            List<String> removedCodes = codes(removed);
            assertThat(removedCodes).as("%s seed %d", operator, seed).doesNotHaveDuplicates();
            assertThat(removed).allMatch(node -> node.getType() == TestNode.Type.CUSTOMER);
            if (operator == AlnsDestroyOperator.ROUTE) {
                assertThat(removed).hasSizeGreaterThanOrEqualTo(3);
            } else {
                assertThat(removed).hasSize(3);
            }
            assertThat(plans).as("positions are kept").hasSize(originals.size());
            for (int i = 0; i < plans.size(); i++) {
                assertThat(originals.get(i).getNodes()).as("original %d untouched", i)
                        .containsExactlyElementsOf(snapshots.get(i).getNodes());
                List<String> expected = codes(originals.get(i).getNodes()).stream()
                        .filter(code -> !removedCodes.contains(code)).toList();
                assertThat(codes(plans.get(i).getNodes())).as("%s seed %d plan %d", operator, seed, i)
                        .containsExactlyElementsOf(expected);
                if (expected.size() == originals.get(i).getNodes().size()) {
                    assertThat(plans.get(i)).as("an untouched plan stays the same object").isSameAs(originals.get(i));
                } else {
                    assertThat(plans.get(i)).as("a touched plan is a copy").isNotSameAs(originals.get(i));
                    if (operator == AlnsDestroyOperator.ROUTE) {
                        assertThat(plans.get(i).getCustomerCount()).as("whole routes").isZero();
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(AlnsDestroyOperator.class)
    void pinnedCustomersAreNeverRemovedAndAnythingElseCanBe(AlnsDestroyOperator operator) {
        TestAlns alns = alns(calculation(), PARAMETERS).pin(Set.of("A", "F", "J"));
        List<TestPlan> plans = new ArrayList<>(plans());

        List<TestNode> removed = alns.destroyWith(operator, plans, 100, 5);

        assertThat(codes(removed)).containsExactlyInAnyOrder("B", "C", "E", "G", "H", "I");
        assertThat(PlanInvariants.customersOf(plans)).extracting(TestNode::getCode)
                .containsExactlyInAnyOrder("A", "F", "J");
    }

    @ParameterizedTest
    @EnumSource(AlnsDestroyOperator.class)
    void theSameSeedRemovesTheSameCustomers(AlnsDestroyOperator operator) {
        TestAlns alns = alns(calculation(), PARAMETERS);
        Set<List<String>> distinct = new HashSet<>();
        for (long seed = 1; seed <= 10; seed++) {
            List<String> first = codes(alns.destroyWith(operator, new ArrayList<>(plans()), 2, seed));
            List<String> second = codes(alns.destroyWith(operator, new ArrayList<>(plans()), 2, seed));
            assertThat(second).isEqualTo(first);
            distinct.add(first);
        }
        assertThat(distinct).as("%s varies with the seed", operator).hasSizeGreaterThan(1);
    }

    @Test
    void greedyWorstRemovalTakesTheLargestSavingEachTime() {
        // With a huge randomness exponent y^p is 0, so worst removal always takes the head of its ranking; the
        // oracle recomputes every saving from the independent Manhattan sum, ties to the earlier plan and position.
        for (MatrixCostCalculation calculation : List.of(calculation(), calculation().declareEdgeAdditive())) {
            TestAlns alns = alns(calculation, PARAMETERS.withRandomness(1e9, 6));
            List<TestPlan> plans = new ArrayList<>(plans());

            List<String> removed = codes(alns.destroyWith(AlnsDestroyOperator.WORST, plans, 5, 1));

            List<List<TestNode>> routes = new ArrayList<>();
            plans().forEach(plan -> routes.add(new ArrayList<>(plan.getNodes())));
            List<String> expected = new ArrayList<>();
            for (int k = 0; k < 5; k++) {
                long best = Long.MIN_VALUE;
                int bestRoute = -1;
                int bestPosition = -1;
                for (int r = 0; r < routes.size(); r++) {
                    List<TestNode> route = routes.get(r);
                    for (int j = 1; j < route.size() - 1; j++) {
                        List<TestNode> without = new ArrayList<>(route);
                        without.remove(j);
                        long saving = PlanInvariants.referenceCost(route) - PlanInvariants.referenceCost(without);
                        if (saving > best) {
                            best = saving;
                            bestRoute = r;
                            bestPosition = j;
                        }
                    }
                }
                expected.add(routes.get(bestRoute).remove(bestPosition).getCode());
            }
            assertThat(removed).as("edge-additive %s", calculation.isEdgeAdditive()).isEqualTo(expected);
        }
    }

    @Test
    void greedyRelatedRemovalTakesTheNearestCustomerToTheFirst() {
        MatrixCostCalculation calculation = calculation();
        TestAlns alns = alns(calculation, PARAMETERS.withRandomness(3, 1e9));
        List<TestNode> customers = new ArrayList<>();
        ROUTES.forEach(customers::addAll);
        Set<String> firsts = new HashSet<>();
        for (long seed = 1; seed <= 30; seed++) {
            List<TestNode> removed = alns.destroyWith(AlnsDestroyOperator.RELATED, new ArrayList<>(plans()), 2, seed);

            TestNode first = removed.getFirst();
            firsts.add(first.getCode());
            TestNode nearest = null;
            for (TestNode customer : customers) {
                // strictly nearer wins, so ties go to the earlier node of the matrix, as in getClosestNodes
                if (!customer.getCode().equals(first.getCode())
                        && (nearest == null || first.manhattanTo(customer) < first.manhattanTo(nearest))) {
                    nearest = customer;
                }
            }
            assertThat(nearest).isNotNull();
            assertThat(removed.get(1).getCode()).as("seed %d, first %s", seed, first.getCode())
                    .isEqualTo(nearest.getCode());
        }
        assertThat(firsts).as("the first customer is drawn at random").hasSizeGreaterThan(3);
    }

    @Test
    void routeRemovalTakesWholeRoutesAndStopsAsSoonAsTheCountIsReached() {
        TestAlns alns = alns(calculation(), PARAMETERS);
        Set<Integer> sizes = new HashSet<>();
        for (int count = 1; count <= 5; count++) {
            for (long seed = 1; seed <= 40; seed++) {
                List<String> removed = codes(alns.destroyWith(AlnsDestroyOperator.ROUTE, new ArrayList<>(plans()),
                        count, seed));

                int taken = 0;
                while (taken < removed.size()) {
                    assertThat(taken).as("count %d, seed %d: another route only while the count is not reached",
                            count, seed).isLessThan(count);
                    String next = removed.get(taken);
                    List<String> route = ROUTES.stream().map(AlnsDestroyOperatorTest::codes)
                            .filter(codes -> codes.contains(next)).findFirst().orElseThrow();
                    assertThat(removed.subList(taken, Math.min(removed.size(), taken + route.size())))
                            .as("count %d, seed %d: a whole route", count, seed)
                            .containsExactlyInAnyOrderElementsOf(route);
                    taken += route.size();
                }
                assertThat(taken).as("count %d, seed %d", count, seed).isGreaterThanOrEqualTo(count);
                sizes.add(removed.size());
            }
        }
        // routes of 3, 2 and 4 customers: one route, or two when the first was smaller than the count
        assertThat(sizes).contains(2, 3, 4, 5, 6, 7);
    }

    @Test
    void randomRemovalIsUniform() {
        TestAlns alns = alns(calculation(), PARAMETERS);
        int[] counts = new int[10];
        for (long seed = 1; seed <= 3000; seed++) {
            String code = alns.destroyWith(AlnsDestroyOperator.RANDOM, new ArrayList<>(plans()), 1, seed).getFirst()
                    .getCode();
            counts[code.charAt(0) - 'A']++;
        }
        // nine customers (no D): about 333 each
        for (char c : "ABCEFGHIJ".toCharArray()) {
            assertThat(counts[c - 'A']).as("customer %s", c).isBetween(250, 420);
        }
        assertThat(counts['D' - 'A']).isZero();
    }

}
