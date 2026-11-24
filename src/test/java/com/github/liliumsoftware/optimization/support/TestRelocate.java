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
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractRelocateAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;

import java.util.List;

/**
 * Concrete inter-plan relocate (one-way segment transfer).
 */
public final class TestRelocate extends AbstractRelocateAlgorithm<TestPlan, TestNode> {

    private FeasibilityChecker<TestPlan> routeFeasibility;

    private boolean costFirst;

    public TestRelocate(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertionAlgorithm,
            ExchangeRelocateType type, int neighbors, int chain) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, insertionAlgorithm, type, neighbors, chain);
    }

    /**
     * Declares the plan cost independent of the assigned resource, so candidates are judged by cost before the fleet
     * is re-assigned (true for {@code TestPlan} unless a cost multiplier is in play).
     */
    public TestRelocate costFirst() {
        this.costFirst = true;
        return this;
    }

    @Override
    protected boolean isCostIndependentOfResources() {
        return costFirst;
    }

    public boolean applyPair(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan) {
        return apply(List.of(), plans, firstPlan, secondPlan);
    }

    // ------------------------------------------------------------------ route feasibility gate

    /**
     * Wires {@code checker} into the route feasibility gate ({@code isRouteFeasible}), the way a consumer enforces
     * a route rule the resource assignment does not capture; without it the gate keeps the template's default, which
     * accepts every route.
     */
    public TestRelocate withRouteFeasibility(FeasibilityChecker<TestPlan> checker) {
        this.routeFeasibility = checker;
        return this;
    }

    @Override
    protected boolean isRouteFeasible(TestPlan plan) {
        return routeFeasibility == null ? super.isRouteFeasible(plan) : routeFeasibility.getResult(plan).isFeasible();
    }

}
