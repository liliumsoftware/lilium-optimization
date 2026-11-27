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
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestGranularClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Granular savings ({@link AbstractClarkeWrightAlgorithm#savingsNeighbors()}): with {@code k >= n - 1} they are
 * exactly the full savings (same list, same plans, through the λ/β grid and the per-zone path); with a small {@code k}
 * the savings are exactly the pairs an independent oracle finds among each customer's {@code k} nearest customers of
 * its pool (by cost from the customer, ties in matrix order, symmetric and asymmetric costs, zones never crossed), in
 * the relative order of the full list, at most {@code 2·n·k} of them; and the plans built from them are valid.
 */
class ClarkeWrightGranularSavingsTest {

    private static final String[] ZONES = {null, "A", "B"};

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private static List<TestNode> customers(Random random, int count, boolean zoned) {
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            customers.add(TestNode.customer("C" + i, zoned ? ZONES[random.nextInt(ZONES.length)] : null,
                    10 * (random.nextInt(9) - 4), 10 * (random.nextInt(9) - 4), 1));
        }
        return customers;
    }

    private static List<String> digest(List<TestPlan> plans) {
        List<String> digest = new ArrayList<>();
        for (TestPlan plan : plans) {
            digest.add(plan.getCode() + "|" + plan.getTrackable() + "|"
                    + plan.getNodes().stream().map(TestNode::getCode).toList());
        }
        return digest;
    }

    private static List<String> pairs(List<Saving> savings) {
        return savings.stream().map(s -> s.origin().getCode() + ">" + s.destination().getCode()).toList();
    }

    @Test
    void neighboursCoveringThePoolGiveExactlyTheFullSavingsAndPlans() {
        for (int seed = 1; seed <= 8; seed++) {
            Random random = new Random(seed);
            boolean zoned = seed % 2 == 0;
            OptimizationType type = zoned ? OptimizationType.LOCATION_ZONE : OptimizationType.NO_RESTRICTION;
            int count = 5 + random.nextInt(22);
            List<TestNode> customers = customers(random, count, zoned);
            Problems.Problem problem = new Problems.Problem("granular", origin, TestNode.destination("D", 0, 0),
                    customers, List.of(new TestTrackable("T", 4, count, true)));
            MatrixCostCalculation calculation = problem.calculation();
            List<Double> lambdas = List.of(0.8, 1.0, 1.3);
            List<Double> betas = seed % 3 == 0 ? List.of() : List.of(0.5, 1.0);
            List<Saving> full = new TestGranularClarkeWright(calculation, problem.assignment(), new NoOpLocalSearch(),
                    problem.destination(), type, lambdas, betas, 0).savings(origin, customers, 1.2, 0.5);
            List<String> fullPlans = digest(new TestGranularClarkeWright(calculation, problem.assignment(),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination(), type, lambdas,
                    betas, 0).plan(origin, customers));

            for (int k : new int[] {count - 1, count, 10_000}) {
                TestGranularClarkeWright granular = new TestGranularClarkeWright(calculation, problem.assignment(),
                        new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination(), type,
                        lambdas, betas, k);

                assertThat(granular.savings(origin, customers, 1.2, 0.5)).as("seed %s, k %s", seed, k)
                        .isEqualTo(full);
                assertThat(digest(granular.plan(origin, customers))).as("seed %s, k %s", seed, k)
                        .isEqualTo(fullPlans);
            }
        }
    }

    @Test
    void withoutRestrictionTheFixtureBuildsWhatTestClarkeWrightBuilds() {
        Problems.Problem problem = Problems.randomClosed(3, 40, 6, 8, 1_000);
        MatrixCostCalculation calculation = problem.calculation();

        for (int k : new int[] {0, -3}) {
            List<TestPlan> granular = new TestGranularClarkeWright(calculation, problem.assignment(),
                    new NoOpLocalSearch(), problem.destination(), k).plan(problem.origin(), problem.customers());
            List<TestPlan> classic = new TestClarkeWright(calculation, problem.assignment(), new NoOpLocalSearch(),
                    problem.destination()).plan(problem.origin(), problem.customers());

            assertThat(digest(granular)).isEqualTo(digest(classic));
        }
    }

    @Test
    void smallNeighbourhoodsKeepExactlyThePairsOfNeighboursInTheFullOrder() {
        for (int seed = 1; seed <= 24; seed++) {
            Random random = new Random(seed);
            boolean zoned = seed % 2 == 0;
            boolean asymmetric = seed % 3 == 0;
            final OptimizationType type = zoned ? OptimizationType.LOCATION_ZONE : OptimizationType.NO_RESTRICTION;
            int count = 2 + random.nextInt(40);
            List<TestNode> customers = customers(random, count, zoned);
            List<TestNode> matrixNodes = new ArrayList<>();
            matrixNodes.add(origin);
            matrixNodes.addAll(customers);
            // a second depot in the matrix that is no customer: never a neighbour
            matrixNodes.add(count / 2 + 1, TestNode.destination("D", 0, 0));
            long[][] costs = costs(random, matrixNodes, asymmetric);
            ArrayMatrix calculation = new ArrayMatrix(costs);
            calculation.initializeCostMatrix(matrixNodes);
            List<Saving> full = probe(calculation, type, 0).savings(origin, customers, 1.0, 0);

            for (int k : new int[] {1, 2, 3, 5}) {
                List<Saving> granular = probe(calculation, type, k).savings(origin, customers, 1.0, 0);

                Set<String> expected = expectedPairs(customers, matrixNodes, costs, zoned, k);
                String instance = "seed " + seed + ", " + count + " customers, zoned " + zoned + ", asymmetric "
                        + asymmetric + ", k " + k;
                assertThat(pairs(granular)).as(instance).doesNotHaveDuplicates()
                        .containsExactlyInAnyOrderElementsOf(expected);
                assertThat(granular).as(instance).hasSizeLessThanOrEqualTo(2 * count * k)
                        .isEqualTo(full.stream().filter(s -> expected.contains(s.origin().getCode() + ">"
                                + s.destination().getCode())).toList());
            }
        }
    }

    @Test
    void granularPlansAreValidWithAnAmpleFleetAndWithATightOne() {
        for (int seed = 1; seed <= 4; seed++) {
            Problems.Problem problem = seed % 2 == 0 ? Problems.randomClosed(seed, 40, 40, 8, 1_000)
                    : Problems.random(seed, 40, 40, 8, 1_000);
            Problems.Problem tight = new Problems.Problem("tight", problem.origin(), problem.destination(),
                    problem.customers(), problem.trackables().subList(0, 10));
            MatrixCostCalculation calculation = problem.calculation();
            for (int k : new int[] {1, 3, 8}) {
                for (Problems.Problem instance : List.of(problem, tight)) {
                    List<TestPlan> plans = new TestGranularClarkeWright(calculation, instance.assignment(),
                            new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), instance.destination(),
                            OptimizationType.NO_RESTRICTION, List.of(1.0, 1.4), List.of(0.5), k)
                            .plan(instance.origin(), instance.customers());

                    List<TestNode> served = PlanInvariants.customersOf(plans);
                    PlanInvariants.assertValidSolution(plans, instance.origin(), instance.destination(),
                            instance == problem ? instance.customers() : served);
                    PlanInvariants.assertEveryPlanHasTrackable(plans);
                    PlanInvariants.assertLibraryCostMatchesIndependentCost(plans, calculation::calculateCost);
                    assertThat(served).isNotEmpty();
                }
            }
        }
    }

    /**
     * Costs from the coordinates (Manhattan, so with many ties), or random asymmetric ones.
     */
    private static long[][] costs(Random random, List<TestNode> nodes, boolean asymmetric) {
        long[][] costs = new long[nodes.size()][nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            for (int j = 0; j < nodes.size(); j++) {
                costs[i][j] = i == j ? 0 : asymmetric ? random.nextInt(6) : nodes.get(i).manhattanTo(nodes.get(j));
            }
        }
        return costs;
    }

    /**
     * The oracle: for each customer its {@code k} nearest other customers of its pool, by cost from it and then by
     * matrix position; a pair qualifies when either end is among the other's nearest.
     */
    private static Set<String> expectedPairs(List<TestNode> customers, List<TestNode> matrixNodes, long[][] costs,
            boolean zoned, int k) {
        Map<String, Integer> row = new HashMap<>();
        for (int i = 0; i < matrixNodes.size(); i++) {
            row.put(matrixNodes.get(i).getCode(), i);
        }
        Set<String> pairs = new HashSet<>();
        for (TestNode from : customers) {
            int r = row.get(from.getCode());
            List<TestNode> nearest = customers.stream()
                    .filter(c -> c != from && (!zoned || Objects.equals(c.getZone(), from.getZone())))
                    .sorted(Comparator.<TestNode>comparingLong(c -> costs[r][row.get(c.getCode())])
                            .thenComparingInt(c -> row.get(c.getCode())))
                    .limit(k).toList();
            for (TestNode to : nearest) {
                pairs.add(from.getCode() + ">" + to.getCode());
                pairs.add(to.getCode() + ">" + from.getCode());
            }
        }
        return pairs;
    }

    private static TestGranularClarkeWright probe(ArrayMatrix calculation, OptimizationType type, int k) {
        return new TestGranularClarkeWright(calculation, new TestAssignment(List.of(new TestTrackable("T", 10))),
                new NoOpLocalSearch(), null, type, List.of(1.0), List.of(), k);
    }

    /**
     * A cost model over an explicit, possibly asymmetric matrix in the order of the nodes it is initialized with.
     */
    private static final class ArrayMatrix extends PathCostCalculation<TestPlan, TestNode, Object> {

        private final long[][] costs;

        private ArrayMatrix(long[][] costs) {
            super(OptimizationType.NO_RESTRICTION, Map.of());
            this.costs = costs;
        }

        @Override
        protected Object[][] getCostMatrix(List<TestNode> nodes) {
            Object[][] matrix = new Object[costs.length][costs.length];
            for (int i = 0; i < costs.length; i++) {
                for (int j = 0; j < costs.length; j++) {
                    matrix[i][j] = costs[i][j];
                }
            }
            return matrix;
        }
    }

}
