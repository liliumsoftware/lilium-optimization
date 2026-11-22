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

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Clarke-Wright with the plain saving on an <em>asymmetric</em> matrix with three customers, a separate return depot
 * and plans that cache their cost. The answer is derived by hand below; it differs from the answer for the transposed
 * matrix and from the one a symmetric reading gives, so the direction of every term of the saving and of the route
 * cost is pinned.
 *
 * <pre>
 *        to:  O   A   B   C   Z        routes are O, customers…, Z
 * from O     50  10  20  30  99
 * from A     99  50   5  30  12
 * from B     99  25  50   6  22
 * from C     99   9  40  50  32
 * from Z     77  77  77  77  50        (never driven; neither is the diagonal)
 * </pre>
 *
 * <p>Saving of chaining {@code i} before {@code j}: {@code s(i, j) = cost(i, Z) + cost(O, j) − cost(i, j)}.
 * <pre>
 * s(B, C) = 22 + 30 −  6 = 46        s(C, A) = 32 + 10 −  9 = 33        s(A, B) = 12 + 20 −  5 = 27
 * s(A, C) = 12 + 30 − 30 = 12        s(C, B) = 32 + 20 − 40 = 12        s(B, A) = 22 + 10 − 25 =  7
 * </pre>
 * Best first: (B,C), (C,A), (A,B), then (A,C) before (C,B) by origin code, (B,A).
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightAsymmetricTest {

    private static final long[][] COSTS = {
            {50, 10, 20, 30, 99},
            {99, 50, 5, 30, 12},
            {99, 25, 50, 6, 22},
            {99, 9, 40, 50, 32},
            {77, 77, 77, 77, 50}};

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode a = TestNode.customer("A", 0, 0);
    private final TestNode b = TestNode.customer("B", 0, 0);
    private final TestNode c = TestNode.customer("C", 0, 0);
    private final TestNode depot = TestNode.destination("Z", 0, 0);
    private final List<TestNode> customers = List.of(a, b, c);
    private final MatrixOracle oracle = new MatrixOracle(List.of(origin, a, b, c, depot), COSTS);
    private final ExplicitMatrixCostCalculation calculation = oracle.calculation();

    private List<LocalSearchAlgorithm<CachedCostPlan>> localSearches() {
        return List.of(calculation.recostingLocalSearch(), new CachedTwoOpt(calculation, CachedFeasibility.always()));
    }

    private List<CachedCostPlan> plan(LocalSearchAlgorithm<CachedCostPlan> localSearch, List<TestTrackable> fleet) {
        return new CachedClarkeWright(calculation, new CachedAssignment(fleet), localSearch, depot)
                .plan(origin, customers);
    }

    @Test
    void oneVehicleChainsTheCustomersAlongTheBestDirectedSavings() {
        // (B,C) merges into O-B-C-Z. (C,A) appends A behind C: O-B-C-A-Z. Every later saving finds its two customers
        // on that one route. Cost 20 + 6 + 9 + 12 = 47, which is also the cheapest of the six orders:
        // ABC 10+5+6+32 = 53, ACB 10+30+40+22 = 102, BAC 20+25+30+32 = 107, CAB 30+9+5+22 = 66, CBA 30+40+25+12 = 107.
        // 2-opt changes nothing: no reversal of O-B-C-Z (O-C-B-Z = 92) or of O-B-C-A-Z (107, 102, 107) is cheaper.
        for (LocalSearchAlgorithm<CachedCostPlan> localSearch : localSearches()) {
            List<CachedCostPlan> plans = plan(localSearch, List.of(new TestTrackable("T1", 3)));

            assertThat(plans).extracting(CachedCostPlan::route).containsExactly(List.of("O", "B", "C", "A", "Z"));
            assertThat(oracle.cost(plans.getFirst())).isEqualTo(47)
                    .isEqualTo(oracle.cheapestPartition(origin, customers, depot, 1, 3));
            oracle.assertCachedCostsAreTruthful(plans);
            PlanInvariants.assertValidSolution(plans, origin, depot, customers);
        }
    }

    @Test
    void twoSmallVehiclesKeepTheBestPairAndLeaveTheThirdCustomerAlone() {
        // Capacity two: (B,C) merges; (C,A) and (A,B) would put three customers on one route and are refused; the
        // remaining savings do not join the end of one route to the start of another. A keeps its own route and gets
        // the second vehicle in the final pass. O-B-C-Z = 20 + 6 + 32 = 58 and O-A-Z = 10 + 12 = 22, together 80: the
        // optimum, since the other two splits cost 37 + 62 = 99 ({A,B}, {C}) and 51 + 42 = 93 ({C,A}, {B}).
        for (LocalSearchAlgorithm<CachedCostPlan> localSearch : localSearches()) {
            List<CachedCostPlan> plans = plan(localSearch,
                    List.of(new TestTrackable("T1", 2), new TestTrackable("T2", 2)));

            assertThat(plans).extracting(CachedCostPlan::route)
                    .containsExactlyInAnyOrder(List.of("O", "B", "C", "Z"), List.of("O", "A", "Z"));
            assertThat(oracle.totalCost(plans)).isEqualTo(80)
                    .isEqualTo(oracle.cheapestPartition(origin, customers, depot, 2, 2));
            oracle.assertCachedCostsAreTruthful(plans);
            PlanInvariants.assertValidSolution(plans, origin, depot, customers);
            PlanInvariants.assertEveryPlanHasTrackable(plans);
        }
    }

    @Test
    void theSameRoutesComeOutWhenTheCellsNeedLongStorage() {
        // Every cell times 10^9: the matrix leaves the int range and is held as long cells, nothing else changes.
        long scale = 1_000_000_000L;
        long[][] scaled = new long[COSTS.length][COSTS.length];
        for (int i = 0; i < COSTS.length; i++) {
            for (int j = 0; j < COSTS.length; j++) {
                scaled[i][j] = COSTS[i][j] * scale;
            }
        }
        MatrixOracle wideOracle = new MatrixOracle(oracle.nodes(), scaled);
        ExplicitMatrixCostCalculation wide = wideOracle.calculation();

        List<CachedCostPlan> plans = new CachedClarkeWright(wide,
                new CachedAssignment(List.of(new TestTrackable("T1", 3))),
                new CachedTwoOpt(wide, CachedFeasibility.always()), depot).plan(origin, customers);

        assertThat(wide.isCompactStorage()).isFalse();
        assertThat(plans).extracting(CachedCostPlan::route).containsExactly(List.of("O", "B", "C", "A", "Z"));
        assertThat(plans.getFirst().getCost()).isEqualTo(47 * scale).isEqualTo(wideOracle.cost(plans.getFirst()));
    }

    @Test
    void theSweepKeepsTheOutcomeThatIsCheapestByTheMatrix() {
        // The sweep compares its outcomes by getCost(), here a cached value. On random asymmetric matrices the plan
        // set it returns must be the one a separate run with a single lambda gives, for the first lambda whose outcome
        // serves the most customers at the least cost as the oracle sums it: a stale or mirrored cost would pick
        // another outcome.
        List<Double> lambdas = List.of(0.4, 1.0, 1.6);
        List<TestNode> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            many.add(TestNode.customer("C" + i, i, 0));
        }
        List<TestNode> nodes = new ArrayList<>(List.of(origin, depot));
        nodes.addAll(many);
        int lambdaMattered = 0;
        for (long seed = 1; seed <= 30; seed++) {
            MatrixOracle random = MatrixOracle.random(new Random(seed), nodes, 60, false);
            List<CachedCostPlan> best = null;
            Set<Long> costs = new HashSet<>();
            for (double lambda : lambdas) {
                List<CachedCostPlan> single = sweep(random, many, List.of(lambda));
                costs.add(random.totalCost(single));
                if (best == null || PlanInvariants.customersOf(single).size() > PlanInvariants.customersOf(best).size()
                        || PlanInvariants.customersOf(single).size() == PlanInvariants.customersOf(best).size()
                        && random.totalCost(single) < random.totalCost(best)) {
                    best = single;
                }
            }

            List<CachedCostPlan> swept = sweep(random, many, lambdas);

            assertThat(swept).as("seed %d", seed).isEqualTo(best);
            random.assertCachedCostsAreTruthful(swept);
            lambdaMattered += costs.size() > 1 ? 1 : 0;
        }
        assertThat(lambdaMattered).as("instances where the lambdas give different costs").isGreaterThan(15);
    }

    private List<CachedCostPlan> sweep(MatrixOracle random, List<TestNode> many, List<Double> lambdas) {
        ExplicitMatrixCostCalculation matrix = random.calculation();
        return new CachedClarkeWright(matrix, new CachedAssignment(List.of(new TestTrackable("T", 3, 3, false))),
                new CachedTwoOpt(matrix, CachedFeasibility.always()), depot, lambdas, List.of()).plan(origin, many);
    }

    @Test
    void theTransposedMatrixGivesAnotherRoute() {
        // The instance tells the directions apart: with every edge read backwards the savings are
        // s(i, j) = cost(Z, i) + cost(j, O) − cost(j, i) = 176 − cost(j, i), best for the pair with the cheapest
        // reverse edge: (B,A) 176 − 5, then (C,B) 176 − 6, giving O-C-B-A-Z instead of O-B-C-A-Z.
        long[][] transposed = new long[COSTS.length][COSTS.length];
        for (int i = 0; i < COSTS.length; i++) {
            for (int j = 0; j < COSTS.length; j++) {
                transposed[i][j] = COSTS[j][i];
            }
        }
        ExplicitMatrixCostCalculation backwards = new MatrixOracle(oracle.nodes(), transposed).calculation();

        List<CachedCostPlan> plans = new CachedClarkeWright(backwards,
                new CachedAssignment(List.of(new TestTrackable("T1", 3))), backwards.recostingLocalSearch(), depot)
                .plan(origin, customers);

        assertThat(plans).extracting(CachedCostPlan::route).containsExactly(List.of("O", "C", "B", "A", "Z"));
    }

}
