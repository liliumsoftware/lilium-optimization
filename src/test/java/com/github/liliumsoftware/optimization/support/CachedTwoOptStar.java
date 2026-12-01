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

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractTwoOptStarAlgorithm;

import java.util.List;

/**
 * Concrete 2-opt* over {@link CachedCostPlan}s. Like {@link CachedTwoOpt} the hook only changes the stops and leaves
 * the cached cost stale: the search must cost every route it builds through the cost calculation.
 */
public final class CachedTwoOptStar extends AbstractTwoOptStarAlgorithm<CachedCostPlan, TestNode> {

    public CachedTwoOptStar(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            TrackableAssignment<CachedCostPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<CachedCostPlan> localSearchAlgorithm,
            FeasibilityChecker<CachedCostPlan> feasibilityChecker, int neighbors) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, feasibilityChecker, neighbors);
    }

    @Override
    protected CachedCostPlan getPlan(CachedCostPlan plan, List<TestNode> nodes) {
        return plan.withNodes(nodes);
    }

}
