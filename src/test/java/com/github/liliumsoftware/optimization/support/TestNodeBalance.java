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
import com.github.liliumsoftware.optimization.balance.AbstractNodeBalanceAlgorithm;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;

/**
 * Concrete customer-count balancing.
 */
public final class TestNodeBalance extends AbstractNodeBalanceAlgorithm<TestPlan, TestNode, TestInsertionCandidate> {

    private FeasibilityChecker<TestPlan> routeFeasibility;

    public TestNodeBalance(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment,
            AbstractInsertionAlgorithm<TestPlan, TestNode, TestInsertionCandidate> insertionAlgorithm,
            int threshold) {
        super(costCalculation, trackableAssignment, insertionAlgorithm, threshold);
    }

    // ------------------------------------------------------------------ route feasibility gate

    /**
     * Wires {@code checker} into the route feasibility gate ({@code isRouteFeasible}), the way a consumer enforces
     * a route rule the resource assignment does not capture; without it the gate keeps the template's default, which
     * accepts every route.
     */
    public TestNodeBalance withRouteFeasibility(FeasibilityChecker<TestPlan> checker) {
        this.routeFeasibility = checker;
        return this;
    }

    @Override
    protected boolean isRouteFeasible(TestPlan plan) {
        return routeFeasibility == null ? super.isRouteFeasible(plan) : routeFeasibility.getResult(plan).isFeasible();
    }

}
