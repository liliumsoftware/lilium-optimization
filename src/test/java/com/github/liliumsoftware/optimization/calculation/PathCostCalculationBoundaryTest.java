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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins the boundaries of {@link PathCostCalculation} that sit exactly one step beyond the cases the other calculation
 * tests use: a provider matrix that is too <em>large</em> (those tests only hand in matrices that are too small), cell
 * values at the very edge of the {@code long} range for each number type, a medoid that an overridden
 * {@code getMedoid} hands back as a copy, and a {@code null} optimization type, which is documented to restrict zones
 * as {@link OptimizationType#LOCATION_ZONE} does.
 */
class PathCostCalculationBoundaryTest {

    private static final BigInteger TWO_POW_63 = BigInteger.ONE.shiftLeft(63);

    private final List<TestNode> nodes = List.of(TestNode.origin("O", 0, 0), TestNode.customer("A", 0, 1),
            TestNode.customer("B", 0, 2));
    private final MatrixCostCalculation values = new MatrixCostCalculation();

    private static PathCostCalculation<TestPlan, TestNode, Integer> provider(Integer[][] matrix) {
        return new PathCostCalculation<>(OptimizationType.NO_RESTRICTION, Map.of()) {
            @Override
            protected Integer[][] getCostMatrix(List<TestNode> coordinates) {
                return matrix;
            }
        };
    }

    // ---------------------------------------------------------------- matrix shape

    @Test
    void aMatrixWithMoreRowsThanNodesIsRejected() {
        // Four rows for three nodes: the extra row belongs to no node, so the provider answered another question.
        PathCostCalculation<TestPlan, TestNode, Integer> extraRow = provider(
                new Integer[][] {{0, 1, 2}, {1, 0, 1}, {2, 1, 0}, {3, 3, 3}});

        assertThatThrownBy(() -> extraRow.initializeCostMatrix(nodes))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("one row per node (3), got 4");
    }

    @Test
    void aRowWithMoreColumnsThanNodesIsRejected() {
        PathCostCalculation<TestPlan, TestNode, Integer> longRow = provider(
                new Integer[][] {{0, 1, 2}, {1, 0, 1, 9}, {2, 1, 0}});

        assertThatThrownBy(() -> longRow.initializeCostMatrix(nodes))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("row 1")
                .hasMessageContaining("(3), got 4");
    }

    @Test
    void aRejectedShapeLeavesTheCalculationUninitialized() {
        PathCostCalculation<TestPlan, TestNode, Integer> extraRow = provider(
                new Integer[][] {{0, 1, 2}, {1, 0, 1}, {2, 1, 0}, {3, 3, 3}});

        assertThatThrownBy(() -> extraRow.initializeCostMatrix(nodes)).isInstanceOf(IllegalStateException.class);

        assertThatThrownBy(() -> extraRow.calculateCost(nodes.get(0), nodes.get(1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("not initialized");
    }

    // ---------------------------------------------------------------- cell values at the edge of the long range

    @Test
    void aBigIntegerIsAcceptedUpToTheLongRangeAndRejectedOneBeyondIt() {
        // 2^63 has 64 magnitude bits and wraps to Long.MIN_VALUE when narrowed; -2^63 - 1 wraps to Long.MAX_VALUE.
        assertThat(values.exposeGetValue(TWO_POW_63.subtract(BigInteger.ONE))).isEqualTo(Long.MAX_VALUE);
        assertThat(values.exposeGetValue(TWO_POW_63.negate())).isEqualTo(Long.MIN_VALUE);
        assertThatThrownBy(() -> values.exposeGetValue(TWO_POW_63))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long")
                .hasMessageContaining("9223372036854775808");
        assertThatThrownBy(() -> values.exposeGetValue(TWO_POW_63.negate().subtract(BigInteger.ONE)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long");
    }

    @Test
    void aFloatingPointCellIsRejectedFromExactlyTwoToThe63() {
        // 2^63 is the first double above Long.MAX_VALUE (which no double represents); the double just below it,
        // 2^63 - 1024, still fits.
        assertThat(values.exposeGetValue(Math.nextDown(0x1p63))).isEqualTo(Long.MAX_VALUE - 1023);
        assertThatThrownBy(() -> values.exposeGetValue(0x1p63))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long");
        assertThatThrownBy(() -> values.exposeGetValue(0x1p63f))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long");
        assertThatThrownBy(() -> values.exposeGetValue(Math.nextDown(-0x1p63)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long");
    }

    @Test
    void aBigDecimalIsAcceptedUpToLongMaxAndRejectedOneBeyondIt() {
        BigDecimal max = BigDecimal.valueOf(Long.MAX_VALUE);

        assertThat(values.exposeGetValue(max)).isEqualTo(Long.MAX_VALUE);
        assertThatThrownBy(() -> values.exposeGetValue(max.add(BigDecimal.ONE)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("long");
    }

    @Test
    void aFractionBelowOneIsAFreeEdgeWhateverItsSign() {
        // Truncation toward zero, as documented: 0.9 does not round up to 1 and -0.9 does not round down to -1.
        assertThat(values.exposeGetValue(0.9)).isZero();
        assertThat(values.exposeGetValue(-0.9)).isZero();
        assertThat(values.exposeGetValue(0.9f)).isZero();
        assertThat(values.exposeGetValue(new BigDecimal("0.9"))).isZero();
        assertThat(values.exposeGetValue(new BigDecimal("-0.9"))).isZero();
        assertThat(values.exposeGetValue(1.9)).isEqualTo(1);
        assertThat(values.exposeGetValue(-1.9)).isEqualTo(-1);
    }

    // ---------------------------------------------------------------- medoid handed back as a copy

    @Test
    void aMedoidReturnedAsACopyIsStillLeftOutOfItsOwnSum() {
        // An overridden getMedoid may return a copy (for example a detached entity). The sum to the other customers
        // then finds the medoid's own entry by equals instead of identity. The diagonal is not zero here, so counting
        // that entry would show: A is the medoid (5 + 6 = 11 against 30 + 30 for B and 40 + 40 for C), and its sum is
        // 11, not 11 + cost(A, A) = 111.
        Integer[][] costs = {
                {0, 1, 1, 1},
                {1, 100, 5, 6},
                {1, 30, 100, 30},
                {1, 40, 40, 100}};
        List<TestNode> four = List.of(nodes.get(0), nodes.get(1), nodes.get(2), TestNode.customer("C", 0, 3));
        PathCostCalculation<TestPlan, TestNode, Integer> copying = new PathCostCalculation<>(
                OptimizationType.NO_RESTRICTION, Map.of()) {
            @Override
            protected Integer[][] getCostMatrix(List<TestNode> coordinates) {
                return costs;
            }

            @Override
            public TestNode getMedoid(TestPlan plan) {
                return super.getMedoid(plan).copy();
            }
        };
        copying.initializeCostMatrix(four);
        TestPlan plan = new TestPlan("p", List.of(four.get(0), four.get(2), four.get(1), four.get(3)));

        assertThat(copying.getMedoid(plan)).isEqualTo(four.get(1)).isNotSameAs(four.get(1));
        assertThat(copying.calculateMedoidToOthersCost(plan)).isEqualTo(11);
    }

    // ---------------------------------------------------------------- null optimization type

    @Test
    void aNullOptimizationTypeRestrictsZonesLikeLocationZone() {
        Map<String, List<String>> neighbors = Map.of("Z1", List.of("Z2"));
        MatrixCostCalculation untyped = new MatrixCostCalculation(null, neighbors);
        MatrixCostCalculation zoned = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE, neighbors);

        for (MatrixCostCalculation calculation : List.of(untyped, zoned)) {
            assertThat(calculation.isNeighbor("Z1", "Z2")).as("listed").isTrue();
            assertThat(calculation.isNeighbor("Z2", "Z1")).as("the relation is directed").isFalse();
            assertThat(calculation.isNeighbor("Z1", "Z1")).as("not its own neighbour unless listed").isFalse();
            assertThat(calculation.isNeighbor("Z3", "Z1")).as("a zone without an entry").isFalse();
            assertThat(calculation.isSameZone("Z1", "Z1")).isTrue();
            assertThat(calculation.isSameZone("Z1", "Z2")).isFalse();
            assertThat(calculation.isNeighbor(null, "Z1")).as("a null zone opts out").isTrue();
            assertThat(calculation.isSameZone("Z1", null)).isTrue();
        }
    }

}
