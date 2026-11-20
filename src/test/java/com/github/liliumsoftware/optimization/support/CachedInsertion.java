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
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.insertion.InsertionCandidate;

/**
 * Concrete cheapest/regret insertion over {@link CachedCostPlan}s with the library's own {@link InsertionCandidate}.
 * The candidate's delta is {@code candidate.getCost() - original.getCost()}, two cached values: it is only right when
 * the algorithm re-costed the probed copy and the caller's plans carry their true cost, as a consumer's plans must.
 */
public final class CachedInsertion extends AbstractInsertionAlgorithm<CachedCostPlan, TestNode,
        InsertionCandidate<CachedCostPlan, TestNode>> {

    public CachedInsertion(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<CachedCostPlan> feasibilityChecker, boolean regret) {
        super(costCalculation, feasibilityChecker, regret);
    }

    @Override
    protected InsertionCandidate<CachedCostPlan, TestNode> createEmptyInsertionCandidate(CachedCostPlan originalPlan,
            TestNode node) {
        return new InsertionCandidate<>(originalPlan, node);
    }

    @Override
    protected InsertionCandidate<CachedCostPlan, TestNode> createInsertionCandidate(CachedCostPlan originalPlan,
            CachedCostPlan candidatePlan, TestNode node) {
        return new InsertionCandidate<>(originalPlan, candidatePlan, node);
    }

}
