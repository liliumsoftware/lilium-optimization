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
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A {@link PathCostCalculation} over an <em>explicit</em> matrix given cell by cell, so a test can make the costs
 * asymmetric ({@code cost[i][j] != cost[j][i]}), non-metric, non-zero on the diagonal or larger than an {@code int}:
 * everything the coordinate-derived {@link MatrixCostCalculation} cannot express. Cell {@code [i][j]} is the cost of
 * the directed edge from the {@code i}-th to the {@code j}-th node of the list given to the constructor.
 *
 * <p>It works on {@link CachedCostPlan}s and overrides {@link #calculateCost(CachedCostPlan)} the way a consumer
 * with a cached cost does: the default edge sum is stored on the plan and returned. Expected values come from
 * {@link MatrixOracle}, which sums the same cells without going through this class.
 *
 * <p>The matrix is built by the constructor, so an instance is ready to use.
 */
public final class ExplicitMatrixCostCalculation extends PathCostCalculation<CachedCostPlan, TestNode, Long> {

    private final Map<String, Integer> rows = new HashMap<>();
    private final long[][] costs;
    private boolean edgeAdditive;

    /**
     * An unrestricted calculation over {@code costs}, initialized with {@code nodes}.
     */
    public ExplicitMatrixCostCalculation(List<TestNode> nodes, long[][] costs) {
        this(OptimizationType.NO_RESTRICTION, Map.of(), nodes, costs);
    }

    public ExplicitMatrixCostCalculation(OptimizationType optimizationType, Map<String, List<String>> neighbors,
            List<TestNode> nodes, long[][] costs) {
        super(optimizationType, neighbors);
        this.costs = costs;
        for (int i = 0; i < nodes.size(); i++) {
            rows.put(nodes.get(i).getCode(), i);
        }
        initializeCostMatrix(nodes);
    }

    /**
     * Declares the {@link #isEdgeAdditive()} capability, which holds for every {@link CachedCostPlan} whose cached cost
     * is refreshed through this calculation: its cost is the plain sum of its directed edge cells, whatever the
     * matrix's asymmetry.
     */
    public ExplicitMatrixCostCalculation declareEdgeAdditive() {
        this.edgeAdditive = true;
        return this;
    }

    @Override
    public boolean isEdgeAdditive() {
        return edgeAdditive;
    }

    /**
     * An identity local search that only re-costs the plan, so that a construction or an inter-route algorithm can be
     * tested without a 2-opt reordering its routes while the cached costs are still refreshed.
     */
    public LocalSearchAlgorithm<CachedCostPlan> recostingLocalSearch() {
        return new LocalSearchAlgorithm<>() {
            @Override
            public CachedCostPlan apply(CachedCostPlan plan) {
                calculateCost(plan);
                return plan;
            }
        };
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
                matrix[i][j] = costs[rows.get(coordinates.get(i).getCode())][rows.get(coordinates.get(j).getCode())];
            }
        }
        return matrix;
    }

}
