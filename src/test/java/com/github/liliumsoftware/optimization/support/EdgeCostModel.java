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

import java.util.List;

/**
 * A pluggable definition of the cost of a directed edge between two {@link TestNode}s, for instances whose cost is not
 * the Manhattan distance of the node coordinates (road distances with a detour factor, asymmetric costs, …).
 *
 * <p>It is the single source of truth for such an instance: {@link MatrixCostCalculation#MatrixCostCalculation(
 * EdgeCostModel)} builds the library's cost matrix from it, a {@link TestPlan} given the model
 * ({@link TestPlan#setEdgeCosts}) derives its live cost from it, and the evaluation oracle sums it directly
 * ({@link #routeCost}), never through the library's matrix. Without a model both fixtures keep their Manhattan
 * definition ({@link PlanInvariants#edgeCost}).
 *
 * <p>Implementations must be deterministic, thread-safe (Clarke-Wright sweeps and zone groups cost plans on pool
 * threads) and integral; {@code cost(node, node)} should be {@code 0}. Nodes are identified by their coordinates and
 * code, never by object identity, because the algorithms work on copies.
 */
@FunctionalInterface
public interface EdgeCostModel {

    /**
     * The cost of driving from {@code from} to {@code to}; may differ from the reverse direction.
     *
     * @param from the tail of the edge
     * @param to   the head of the edge
     * @return the integral cost
     */
    long cost(TestNode from, TestNode to);

    /**
     * The cost of driving {@code nodes} in order: the sum of the costs of their consecutive edges.
     *
     * @param nodes the stops in route order
     * @return the summed edge cost, {@code 0} for fewer than two stops
     */
    default long routeCost(List<TestNode> nodes) {
        long total = 0;
        for (int i = 0; i + 1 < nodes.size(); i++) {
            total += cost(nodes.get(i), nodes.get(i + 1));
        }
        return total;
    }

}
