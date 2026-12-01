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

package com.github.liliumsoftware.optimization.support;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;

import java.util.List;
import java.util.Map;

/**
 * Concrete {@link PathCostCalculation} backed by the Manhattan distance between {@link TestNode} positions —
 * a deterministic integer metric. The cost-cell type is {@code Object} so tests can also exercise
 * {@link #exposeGetValue} with nested arrays.
 *
 * <p>The plan-level {@code calculateCost(plan)} is deliberately <em>not</em> overridden, so the interface
 * default (sum of consecutive edge costs) is what the tests exercise — and {@link TestPlan#getCost()} derives
 * the same value from its current nodes, keeping the two definitions in agreement by construction.
 *
 * <p>An optional {@link EdgeCostModel} ({@link #MatrixCostCalculation(EdgeCostModel)}) replaces the Manhattan distance
 * as the source of the matrix cells, for instances with road-like or asymmetric costs; the {@link TestPlan}s of such an
 * instance must carry the same model ({@link TestPlan#setEdgeCosts}) so that both definitions still agree. Without a
 * model (every existing constructor) nothing changes.
 */
public class MatrixCostCalculation extends PathCostCalculation<TestPlan, TestNode, Object> {

    private final EdgeCostModel edgeCosts;
    private boolean edgeAdditive;

    public MatrixCostCalculation() {
        this(OptimizationType.NO_RESTRICTION, Map.of());
    }

    public MatrixCostCalculation(OptimizationType optimizationType, Map<String, List<String>> neighborsMatrix) {
        this(optimizationType, neighborsMatrix, null);
    }

    /**
     * An unrestricted calculation whose cells come from {@code edgeCosts} instead of the Manhattan distance.
     */
    public MatrixCostCalculation(EdgeCostModel edgeCosts) {
        this(OptimizationType.NO_RESTRICTION, Map.of(), edgeCosts);
    }

    /**
     * A calculation under the given zone policy whose cells come from {@code edgeCosts}, or from the Manhattan distance
     * when it is {@code null}.
     */
    public MatrixCostCalculation(OptimizationType optimizationType, Map<String, List<String>> neighborsMatrix,
            EdgeCostModel edgeCosts) {
        super(optimizationType, neighborsMatrix);
        this.edgeCosts = edgeCosts;
    }

    /**
     * A model cell boxed as an {@code Integer} when it fits (a third less memory than a {@code Long} on large
     * matrices), otherwise as a {@code Long}.
     */
    private static Object cell(long value) {
        return value == (int) value ? (Object) (int) value : (Object) value;
    }

    /**
     * The model the cells come from; {@code null} for the Manhattan distance.
     */
    public EdgeCostModel edgeCosts() {
        return edgeCosts;
    }

    @Override
    protected Object[][] getCostMatrix(List<TestNode> coordinates) {
        int n = coordinates.size();
        Object[][] matrix = new Object[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                matrix[i][j] = edgeCosts == null ? (Object) coordinates.get(i).manhattanTo(coordinates.get(j))
                        : cell(edgeCosts.cost(coordinates.get(i), coordinates.get(j)));
            }
        }
        return matrix;
    }

    /**
     * Declares the {@link #isEdgeAdditive()} capability, which holds for {@link TestPlan}s whose cost multiplier is
     * {@code 1} (the default): their cost is the plain Manhattan sum of their edges (or the sum of the
     * {@link EdgeCostModel} cells, when both the plans and this calculation use the same model). Tests that use
     * {@code SpeedAwareAssignment} or another cost multiplier must not declare it.
     */
    public MatrixCostCalculation declareEdgeAdditive() {
        this.edgeAdditive = true;
        return this;
    }

    @Override
    public boolean isEdgeAdditive() {
        return edgeAdditive;
    }

    /**
     * Test hook exposing the protected array-unwrapping {@code getValue}.
     */
    public long exposeGetValue(Object cell) {
        return getValue(cell);
    }

}
