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

import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.AbstractOpenTwoOptAlgorithm;

import java.util.List;

/**
 * Concrete open-path 2-opt over {@link CachedCostPlan}s; like {@link CachedTwoOpt} its hook leaves the cached cost
 * stale and relies on the search to re-cost each candidate.
 */
public final class CachedOpenTwoOpt extends AbstractOpenTwoOptAlgorithm<CachedCostPlan, TestNode> {

    public CachedOpenTwoOpt(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<CachedCostPlan> feasibilityChecker) {
        super(costCalculation, feasibilityChecker);
    }

    @Override
    protected CachedCostPlan getPlan(CachedCostPlan plan, List<TestNode> nodes) {
        return plan.withNodes(nodes);
    }

}
