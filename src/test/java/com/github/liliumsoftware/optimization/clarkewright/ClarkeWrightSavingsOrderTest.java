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
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the order of the savings list: best value first, then (for β &gt; 0, where both orientations of a pair share a
 * value) the better plain saving, then the origin code, and savings equal in all three in the order they were
 * generated (origins in customer order, each with its destinations in customer order). The savings are sorted as an
 * array by a parallel merge sort with one flat comparison; this compares the result with a plain stable sort by a
 * comparator chain, on instances with many ties and enough savings (22 350 for 150 customers) for the sort to split
 * its work. Routes that end at the origin make both orientations of a pair equal in every key; open routes and
 * routes to a separate depot do not, and there the plain saving decides between the two orientations.
 */
class ClarkeWrightSavingsOrderTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode depot = TestNode.destination("D", 20, -10);

    /**
     * Customers on a coarse grid around the depot, several of them at the same point: Manhattan distances between
     * them take few distinct values, so savings tie in value, in plain saving and in origin code.
     */
    private List<TestNode> customersOnACoarseGrid(long seed, int count) {
        Random random = new Random(seed);
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            customers.add(TestNode.customer("C" + i, 10 * (random.nextInt(7) - 3), 10 * (random.nextInt(7) - 3), 1));
        }
        return customers;
    }

    private SavingsProbe clarkeWright(List<TestNode> customers) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        List<TestNode> nodes = new ArrayList<>(List.of(origin, depot));
        nodes.addAll(customers);
        calculation.initializeCostMatrix(nodes);
        return new SavingsProbe(calculation);
    }

    /**
     * The expected list: every ordered pair in generation order, then a stable sort by the three documented keys.
     */
    private List<Ranked> expectedOrder(SavingsProbe clarkeWright, List<TestNode> customers, TestNode routeEnd,
            double lambda, double beta) {
        List<Ranked> ranked = new ArrayList<>();
        for (TestNode from : customers) {
            for (TestNode to : customers) {
                if (from != to) {
                    double plain = clarkeWright.plain(origin, routeEnd, from, to, lambda);
                    ranked.add(new Ranked(from.getCode(), to.getCode(),
                            beta <= 0 ? plain : clarkeWright.blended(origin, routeEnd, from, to, lambda, beta), plain));
                }
            }
        }
        ranked.sort(Comparator.comparingDouble(Ranked::value).reversed()
                .thenComparing(Comparator.comparingDouble(Ranked::plain).reversed())
                .thenComparing(Ranked::from));
        return ranked;
    }

    @Test
    void savingsComeBestFirstWithTiesInTheDocumentedOrder() {
        double[][] lambdaBetas = {{1.0, 0}, {1.3, 0.5}, {0.7, 1.0}};
        // where every route ends: at the origin, nowhere (open routes), at a depot of its own
        List<TestNode> routeEnds = new ArrayList<>(List.of(origin, depot));
        routeEnds.add(1, null);
        long fullTies = 0;
        long decidedByPlainSaving = 0;
        for (int count : new int[] {2, 40, 150}) {
            List<TestNode> customers = customersOnACoarseGrid(count, count);
            SavingsProbe clarkeWright = clarkeWright(customers);
            for (TestNode routeEnd : routeEnds) {
                for (double[] lambdaBeta : lambdaBetas) {
                    List<Ranked> expected = expectedOrder(clarkeWright, customers, routeEnd, lambdaBeta[0],
                            lambdaBeta[1]);

                    List<Saving> savings = clarkeWright.savings(origin, routeEnd, customers, lambdaBeta[0],
                            lambdaBeta[1]);

                    assertThat(savings).as("%s customers", count).hasSize(count * (count - 1));
                    for (int i = 0; i < savings.size(); i++) {
                        Saving saving = savings.get(i);
                        Ranked ranked = expected.get(i);
                        if (!saving.origin().getCode().equals(ranked.from())
                                || !saving.destination().getCode().equals(ranked.to())
                                || saving.value() != ranked.value()) {
                            assertThat(saving).as("saving %s of %s customers, routes ending at %s, lambda %s, beta %s;"
                                    + " expected %s", i, count, routeEnd, lambdaBeta[0], lambdaBeta[1], ranked)
                                    .isNull();
                        }
                        if (i > 0 && ranked.tiesWith(expected.get(i - 1))) {
                            fullTies++;
                        } else if (i > 0 && ranked.value() == expected.get(i - 1).value()
                                && ranked.plain() != expected.get(i - 1).plain()) {
                            decidedByPlainSaving++;
                        }
                    }
                }
            }
        }
        // the instances must keep exercising every key, or the comparison above proves little
        assertThat(fullTies).as("neighbouring savings equal in all three keys").isGreaterThan(100_000);
        assertThat(decidedByPlainSaving).as("neighbouring savings ordered by the plain saving").isGreaterThan(100);
    }

    /**
     * A saving with the plain saving it is ranked by.
     */
    private record Ranked(String from, String to, double value, double plain) {

        private boolean tiesWith(Ranked other) {
            return value == other.value && plain == other.plain && from.equals(other.from);
        }

    }

    /**
     * Clarke-Wright that only exposes its savings; every route starts at the origin and ends at the given node.
     */
    private static final class SavingsProbe extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

        private SavingsProbe(MatrixCostCalculation calculation) {
            super(calculation, new TestAssignment(List.of(new TestTrackable("T", 1))), new NoOpLocalSearch(),
                    OptimizationType.NO_RESTRICTION);
        }

        private List<Saving> savings(TestNode origin, TestNode routeEnd, List<TestNode> customers, double lambda,
                double beta) {
            Function<TestNode, TestNode> starts = node -> origin;
            return getSavings(origin, customers, starts, node -> routeEnd, lambda, beta);
        }

        private double plain(TestNode origin, TestNode routeEnd, TestNode from, TestNode to, double lambda) {
            return getSavingValue(origin, routeEnd, from, to, lambda);
        }

        private double blended(TestNode origin, TestNode routeEnd, TestNode from, TestNode to, double lambda,
                double beta) {
            return getSavingValue(origin, origin, routeEnd, routeEnd, from, to, lambda, beta);
        }

        @Override
        protected Comparator<TestPlan> planComparator() {
            return Comparator.comparing(TestPlan::getCode);
        }

        @Override
        protected List<TestPlan> getInitialPlans(TestNode node, List<TestNode> customers) {
            return new ArrayList<>();
        }

        @Override
        protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
            return new TestPlan(plan.getCode(), nodes);
        }

    }

}
