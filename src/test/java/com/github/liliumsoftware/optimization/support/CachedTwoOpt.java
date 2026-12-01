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
import com.github.liliumsoftware.optimization.localsearch.AbstractTwoOptAlgorithm;

/**
 * Concrete 2-opt over {@link CachedCostPlan}s. The hook only reorders the stops and leaves the cached cost as it was:
 * the search itself must re-cost every candidate through the cost calculation, which is what refreshes it.
 */
public final class CachedTwoOpt extends AbstractTwoOptAlgorithm<CachedCostPlan, TestNode> {

    public CachedTwoOpt(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<CachedCostPlan> feasibilityChecker) {
        super(costCalculation, feasibilityChecker);
    }

    @Override
    protected CachedCostPlan twoOptSwap(CachedCostPlan plan, int i, int j) {
        return plan.withNodes(calculateTwoOptSwap(plan, i, j));
    }

}
