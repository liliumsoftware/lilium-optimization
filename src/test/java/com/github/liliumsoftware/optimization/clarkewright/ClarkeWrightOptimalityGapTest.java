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

import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedClarkeWright;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedTwoOpt;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Clarke-Wright with 2-opt against the brute-force optimum of tiny capacitated instances (five to seven customers,
 * every partition into routes and every order of each route, see {@link MatrixOracle#cheapestPartition}).
 *
 * <p>Asserted is only what the construction guarantees: a structurally valid solution with truthful cached costs
 * that, when it serves every customer, is a feasible solution of the same problem and therefore costs <em>at least</em>
 * the optimum. A heuristic is not required to be optimal, so the gap is measured, not asserted. Measured with the
 * seeds below (120 instances per kind, every customer served in all of them; total cost over total optimum):
 * <ul>
 *   <li>Manhattan distances: optimal in 92 of 120, 1.4 % above the optimum overall (46 196 against 45 566), worst
 *       instance 18.7 %;</li>
 *   <li>random symmetric matrix (not metric): optimal in 70 of 120, 5.3 % overall (31 548 against 29 973), worst
 *       67.3 %;</li>
 *   <li>random asymmetric matrix (not metric): optimal in 56 of 120, 6.9 % overall (30 414 against 28 460), worst
 *       72.8 %.</li>
 * </ul>
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightOptimalityGapTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);

    @ParameterizedTest
    @EnumSource(Costs.class)
    void theConstructionIsValidAndNeverCheaperThanTheBruteForceOptimum(Costs kind) {
        int complete = 0;
        int optimal = 0;
        long totalCost = 0;
        long totalOptimum = 0;
        double worst = 0;
        for (long seed = 1; seed <= 120; seed++) {
            Random random = new Random(seed);
            int customerCount = 5 + random.nextInt(3);
            int capacity = 2 + random.nextInt(3);
            int vehicles = (customerCount + capacity - 1) / capacity + random.nextInt(2);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                customers.add(TestNode.customer("C" + i, random.nextInt(101) - 50, random.nextInt(101) - 50, 1));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            MatrixOracle oracle = kind.oracle(random, nodes);
            ExplicitMatrixCostCalculation calculation = oracle.calculation();

            List<CachedCostPlan> plans = new CachedClarkeWright(calculation,
                    new CachedAssignment(List.of(new TestTrackable("T", capacity, vehicles, false))),
                    new CachedTwoOpt(calculation, CachedFeasibility.always()), DEPOT).plan(ORIGIN, customers);

            List<TestNode> served = PlanInvariants.customersOf(plans);
            PlanInvariants.assertValidSolution(plans, ORIGIN, DEPOT, served);
            PlanInvariants.assertEveryPlanHasTrackable(plans);
            PlanInvariants.assertNoEmptyPlans(plans);
            oracle.assertCachedCostsAreTruthful(plans);
            assertThat(served).as("%s seed %d: customers served", kind, seed).isSubsetOf(customers);
            assertThat(plans).as("%s seed %d: routes", kind, seed).hasSizeLessThanOrEqualTo(vehicles);
            if (served.size() == customerCount) {
                long optimum = oracle.cheapestPartition(ORIGIN, customers, DEPOT, vehicles, capacity);
                long cost = oracle.totalCost(plans);
                assertThat(cost).as("%s seed %d: a feasible solution cannot beat the optimum", kind, seed)
                        .isGreaterThanOrEqualTo(optimum);
                complete++;
                optimal += cost == optimum ? 1 : 0;
                totalCost += cost;
                totalOptimum += optimum;
                worst = Math.max(worst, (double) cost / optimum);
            }
        }
        // The comparison must keep happening; the gap itself (see the class description) is reported, not required.
        assertThat(complete).as("%s: instances with every customer served, %d optimal, total cost %d against %d,"
                + " worst ratio %.3f", kind, optimal, totalCost, totalOptimum, worst).isGreaterThan(100);
    }

    /**
     * The kinds of cost matrix the comparison runs on.
     */
    enum Costs {
        MANHATTAN, SYMMETRIC, ASYMMETRIC;

        MatrixOracle oracle(Random random, List<TestNode> nodes) {
            if (this != MANHATTAN) {
                return MatrixOracle.random(random, nodes, 100, this == SYMMETRIC);
            }
            long[][] costs = new long[nodes.size()][nodes.size()];
            for (int i = 0; i < nodes.size(); i++) {
                for (int j = 0; j < nodes.size(); j++) {
                    costs[i][j] = nodes.get(i).manhattanTo(nodes.get(j));
                }
            }
            return new MatrixOracle(nodes, costs);
        }
    }

}
