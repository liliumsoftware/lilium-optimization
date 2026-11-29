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
import com.github.liliumsoftware.optimization.metaheuristic.AbstractAlnsAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;

import java.util.ArrayList;
import java.util.List;

/**
 * ALNS over {@link TestPlan}s with its route gate wired the documented way, {@code isRouteFeasible} delegating to a
 * {@link FeasibilityChecker}. Unlike {@code TestAlns}, which records every gated route in a plain list, it keeps no
 * state per call, so it may run the zone groups of {@code apply(plans, maxSplitCount)} in parallel. Opens routes
 * {@code [origin, destination]} named {@code alns-1}, {@code alns-2}, … when {@link #opensRoutes} was called.
 */
public final class ConstraintAlns extends AbstractAlnsAlgorithm<TestPlan, TestNode> {

    private FeasibilityChecker<TestPlan> routeFeasibility;
    private TestNode origin;
    private TestNode destination;
    private boolean costFirst;

    public ConstraintAlns(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment, LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            List<? extends AbstractInsertionAlgorithm<TestPlan, TestNode, ?>> repairAlgorithms,
            AlnsParameters parameters) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, repairAlgorithms, parameters);
    }

    private static boolean hasCode(List<TestPlan> plans, String code) {
        return plans.stream().anyMatch(plan -> plan.getCode().equals(code));
    }

    /**
     * Wires {@code checker} into the route gate; without it the gate keeps the template's default (every route).
     */
    public ConstraintAlns withRouteFeasibility(FeasibilityChecker<TestPlan> checker) {
        this.routeFeasibility = checker;
        return this;
    }

    /**
     * Lets the repair open routes {@code [routeOrigin, routeDestination]} ({@code routeDestination} may be
     * {@code null}).
     */
    public ConstraintAlns opensRoutes(TestNode routeOrigin, TestNode routeDestination) {
        this.origin = routeOrigin;
        this.destination = routeDestination;
        return this;
    }

    /**
     * Declares the plan cost independent of the assigned resource (true for {@code TestPlan}).
     */
    public ConstraintAlns costFirst() {
        this.costFirst = true;
        return this;
    }

    @Override
    protected TestPlan newPlan(List<TestPlan> plans) {
        if (origin == null) {
            return null;
        }
        int number = 1;
        while (hasCode(plans, "alns-" + number)) {
            number++;
        }
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        if (destination != null) {
            nodes.add(destination);
        }
        return new TestPlan("alns-" + number, nodes);
    }

    @Override
    protected boolean isRouteFeasible(TestPlan plan) {
        return routeFeasibility == null ? super.isRouteFeasible(plan) : routeFeasibility.getResult(plan).isFeasible();
    }

    @Override
    protected boolean isCostIndependentOfResources() {
        return costFirst;
    }

}
