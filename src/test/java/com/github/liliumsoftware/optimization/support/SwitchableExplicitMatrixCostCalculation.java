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
 * {@link ExplicitMatrixCostCalculation} with an {@link #isEdgeAdditive()} switch (that class is final and shared, so
 * the switch lives here): the same explicit, possibly asymmetric matrix over {@link CachedCostPlan}s, the same cached
 * cost refreshed by {@link #calculateCost(CachedCostPlan)}. A {@code CachedCostPlan}'s cost is the plain edge sum, so
 * declaring the capability is truthful; tests run each operator with and without it and compare.
 */
public final class SwitchableExplicitMatrixCostCalculation
        extends PathCostCalculation<CachedCostPlan, TestNode, Long> {

    private final MatrixOracle oracle;
    private final boolean edgeAdditive;

    private SwitchableExplicitMatrixCostCalculation(OptimizationType optimizationType,
            Map<String, List<String>> neighbors, MatrixOracle oracle, boolean edgeAdditive) {
        super(optimizationType, neighbors);
        this.oracle = oracle;
        this.edgeAdditive = edgeAdditive;
        initializeCostMatrix(oracle.nodes());
    }

    /**
     * An unrestricted calculation over the oracle's nodes and cells, initialized.
     */
    public static SwitchableExplicitMatrixCostCalculation of(MatrixOracle oracle, boolean edgeAdditive) {
        return new SwitchableExplicitMatrixCostCalculation(OptimizationType.NO_RESTRICTION, Map.of(), oracle,
                edgeAdditive);
    }

    public static SwitchableExplicitMatrixCostCalculation of(MatrixOracle oracle, boolean edgeAdditive,
            OptimizationType optimizationType, Map<String, List<String>> neighbors) {
        return new SwitchableExplicitMatrixCostCalculation(optimizationType, neighbors, oracle, edgeAdditive);
    }

    @Override
    public boolean isEdgeAdditive() {
        return edgeAdditive;
    }

    /**
     * The edge sum of the plan's current stops, stored on the plan as its cached cost.
     */
    @Override
    public long calculateCost(CachedCostPlan plan) {
        long cost = super.calculateCost(plan);
        plan.setCost(cost);
        return cost;
    }

    @Override
    protected Long[][] getCostMatrix(List<TestNode> coordinates) {
        int n = coordinates.size();
        Long[][] matrix = new Long[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                matrix[i][j] = oracle.edge(coordinates.get(i), coordinates.get(j));
            }
        }
        return matrix;
    }

}
