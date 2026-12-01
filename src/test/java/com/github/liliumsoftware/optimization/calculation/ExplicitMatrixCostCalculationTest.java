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

package com.github.liliumsoftware.optimization.calculation;

import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.TestNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cost model on a matrix that is <em>not</em> a symmetric metric. Every other calculation test derives its costs
 * from Manhattan distances, where {@code cost(i, j) == cost(j, i)} and the diagonal is zero, so reading an edge
 * backwards, transposing a row with a column or adding a diagonal cell gives the same number. Here every cell is
 * written out by hand and each direction has its own value.
 *
 * <pre>
 *        to:  O   A   B   C
 * from O      7  10  20  30
 * from A     11   7   5  31
 * from B     21  25   7   6
 * from C     33   9  40   7
 * </pre>
 */
class ExplicitMatrixCostCalculationTest {

    private static final long[][] COSTS = {
            {7, 10, 20, 30},
            {11, 7, 5, 31},
            {21, 25, 7, 6},
            {33, 9, 40, 7}};

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode a = TestNode.customer("A", 0, 0);
    private final TestNode b = TestNode.customer("B", 0, 0);
    private final TestNode c = TestNode.customer("C", 0, 0);
    private final MatrixOracle oracle = new MatrixOracle(List.of(origin, a, b, c), COSTS);
    private final ExplicitMatrixCostCalculation calculation = oracle.calculation();

    private static List<TestNode> customers(int n) {
        List<TestNode> nodes = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            nodes.add(TestNode.customer("N" + i, i, 0));
        }
        return nodes;
    }

    private static int indexOfInstance(List<TestNode> nodes, TestNode node) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i) == node) {
                return i;
            }
        }
        throw new AssertionError(node + " is not ranked");
    }

    // ---------------------------------------------------------------- direction

    @Test
    void anEdgeIsReadFromItsRowToItsColumn() {
        assertThat(calculation.calculateCost(a, b)).isEqualTo(5);
        assertThat(calculation.calculateCost(b, a)).isEqualTo(25);
        assertThat(calculation.calculateCost(c, origin)).isEqualTo(33);
        assertThat(calculation.calculateCost(b, b)).as("the diagonal is returned as given").isEqualTo(7);
    }

    @Test
    void thePlanCostSumsTheEdgesInTheDirectionOfTravel() {
        // O->A->B->C = 10 + 5 + 6 = 21. Read backwards (A->O, B->A, C->B) the same stops cost 11 + 25 + 40 = 76, and
        // no diagonal cell (7) belongs to the route.
        CachedCostPlan forward = CachedCostPlan.of("forward", origin, a, b, c);
        // O->C->B->A = 30 + 40 + 25 = 95; backwards 33 + 6 + 5 = 44.
        CachedCostPlan backward = CachedCostPlan.of("backward", origin, c, b, a);

        assertThat(calculation.calculateCost(forward)).isEqualTo(21).isEqualTo(oracle.cost(forward));
        assertThat(calculation.calculateCost(backward)).isEqualTo(95).isEqualTo(oracle.cost(backward));
        assertThat(forward.getCost()).as("the consumer's override stores the cost on the plan").isEqualTo(21);
        assertThat(backward.getCost()).isEqualTo(95);
    }

    @Test
    void aCachedCostIsOnlyAsFreshAsTheLastRecost() {
        // The fixture really caches: reordering the stops leaves the stored cost alone until the plan is costed again.
        CachedCostPlan plan = CachedCostPlan.of("p", origin, a, b, c);
        calculation.calculateCost(plan);

        CachedCostPlan reordered = plan.withNodes(List.of(origin, c, b, a));

        assertThat(reordered.getCost()).as("stale").isEqualTo(21);
        assertThat(plan.copy().getCost()).as("a copy carries the cached cost").isEqualTo(21);
        calculation.calculateCost(reordered);
        assertThat(reordered.getCost()).isEqualTo(95);
    }

    @Test
    void theCostRankIsTheCostOfTheEdgeLeavingTheStop() {
        // B's neighbours A (before) and C (after): cost(B, A) = 25 and cost(B, C) = 6. The transposed cells are
        // cost(A, B) = 5 and cost(C, B) = 40, so every expectation below differs from its mirror image.
        assertThat(calculation.getClosestNodeCostRank("B", a, c)).as("the larger of 25 and 6").isEqualTo(25);
        assertThat(calculation.getClosestNodeCostRank("B", a, null)).as("cost(B, A)").isEqualTo(25);
        assertThat(calculation.getClosestNodeCostRank("B", origin, c)).as("cost(B, C); the origin does not count")
                .isEqualTo(6);
        assertThat(calculation.getClosestNodeCostRank("A", c, b)).as("the larger of cost(A, C) = 31 and cost(A, B) = 5")
                .isEqualTo(31);
    }

    @Test
    void theRankingOfAStopOrdersTheOthersByTheCostFromIt() {
        // Row B: C (6), O (21), A (25). Column B would give A (5), O (20), C (40): the opposite order.
        assertThat(calculation.getClosestNodes("B")).containsExactly(b, c, origin, a);
        assertThat(calculation.getClosestNodeRank("B", a, c)).as("the worse of rank 3 (A) and rank 1 (C)").isEqualTo(3);
        assertThat(calculation.getClosestNodeRank("B", c, null)).isEqualTo(1);
        assertThat(calculation.getClosestNodeRank("B", origin, a)).as("the origin does not count").isEqualTo(3);
    }

    // ---------------------------------------------------------------- storage

    @Test
    void wideningToLongCellsKeepsEveryCellReadBeforeItWhereverItHappens() {
        // The matrix starts as int cells and is copied into long cells at the first value outside the int range. That
        // cell is moved through every position, the last one included, and the first cell is never zero, so a copy
        // that loses a cell or starts one cell late shows.
        List<TestNode> nodes = customers(3);
        long big = 3_000_000_000L;
        for (int wide = 0; wide < 9; wide++) {
            long[][] costs = new long[3][3];
            for (int k = 0; k < 9; k++) {
                costs[k / 3][k % 3] = k == wide ? big : 5 + k;
            }
            ExplicitMatrixCostCalculation widened = new ExplicitMatrixCostCalculation(nodes, costs);

            assertThat(widened.isCompactStorage()).as("cell %d is beyond the int range", wide).isFalse();
            for (int k = 0; k < 9; k++) {
                assertThat(widened.calculateCost(nodes.get(k / 3), nodes.get(k % 3)))
                        .as("cell %d after widening at cell %d", k, wide).isEqualTo(costs[k / 3][k % 3]);
            }
        }
    }

    @Test
    void aPlanOverLongCellsIsSummedInTheDirectionOfTravelToo() {
        long big = 3_000_000_000L;
        List<TestNode> nodes = List.of(origin, a, b);
        MatrixOracle wide = new MatrixOracle(nodes, new long[][] {{1, big, 2}, {3, 4, 2 * big}, {5, 6, 7}});
        CachedCostPlan plan = CachedCostPlan.of("p", origin, a, b);

        assertThat(wide.calculation().calculateCost(plan)).as("O->A + A->B").isEqualTo(3 * big);
        assertThat(wide.cost(plan)).isEqualTo(3 * big);
    }

    // ---------------------------------------------------------------- rank against the ranked list

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void theClosestNodeRankIsThePositionInTheClosestNodeListForEveryPair(boolean compact) {
        // getClosestNodeRank counts the rank from the primitive row; getClosestNodes holds the sorted list. Both must
        // describe the same order, ties (frequent here: six distinct values) and negative costs included.
        Random random = new Random(compact ? 4711L : 1147L);
        long scale = compact ? 1 : 1_000_000_000L;   // -2e9 .. 3e9 leaves the int range
        int pairs = 0;
        for (int trial = 0; trial < 60; trial++) {
            int n = 2 + random.nextInt(11);
            long[][] costs = new long[n][n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    costs[i][j] = (random.nextInt(6) - 2) * scale;
                }
            }
            if (!compact) {
                costs[random.nextInt(n)][random.nextInt(n)] = 3 * scale;   // somewhere, not always the first cell
            }
            List<TestNode> nodes = customers(n);
            ExplicitMatrixCostCalculation ranked = new ExplicitMatrixCostCalculation(nodes, costs);

            assertThat(ranked.isCompactStorage()).isEqualTo(compact);
            for (TestNode row : nodes) {
                List<TestNode> closest = ranked.getClosestNodes(row.getCode());
                for (TestNode before : nodes) {
                    int rankBefore = indexOfInstance(closest, before);
                    assertThat(ranked.getClosestNodeRank(row.getCode(), before, null))
                            .as("trial %d: rank of %s from %s", trial, before, row).isEqualTo(rankBefore);
                    assertThat(ranked.getClosestNodeRank(row.getCode(), null, before)).isEqualTo(rankBefore);
                    TestNode after = nodes.get(random.nextInt(n));
                    assertThat(ranked.getClosestNodeRank(row.getCode(), before, after))
                            .as("trial %d: worse rank of %s and %s from %s", trial, before, after, row)
                            .isEqualTo(Math.max(rankBefore, indexOfInstance(closest, after)));
                    pairs++;
                }
            }
        }
        assertThat(pairs).as("pairs compared").isGreaterThan(1_000);
    }

}
