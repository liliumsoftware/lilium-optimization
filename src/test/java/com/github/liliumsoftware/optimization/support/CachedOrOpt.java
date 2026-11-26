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
import com.github.liliumsoftware.optimization.localsearch.AbstractOrOptAlgorithm;

import java.util.List;

/**
 * Concrete Or-opt over {@link CachedCostPlan}s; like {@link CachedTwoOpt} its hook leaves the cached cost stale and
 * relies on the search to cost the routes it keeps.
 */
public final class CachedOrOpt extends AbstractOrOptAlgorithm<CachedCostPlan, TestNode> {

    public CachedOrOpt(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<CachedCostPlan> feasibilityChecker, int maxSegmentLength, boolean reverse) {
        super(costCalculation, feasibilityChecker, maxSegmentLength, reverse);
    }

    @Override
    protected CachedCostPlan getPlan(CachedCostPlan plan, List<TestNode> nodes) {
        return plan.withNodes(nodes);
    }

}
