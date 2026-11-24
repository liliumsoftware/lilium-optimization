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
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.clarkewright.AbstractClarkeWrightAlgorithm;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Concrete Clarke-Wright construction over {@link CachedCostPlan}s, one unrestricted pool of customers. Seed plans are
 * {@code ORIGIN, customer} plus the destination when there is one. Every plan this class creates is re-costed before it
 * is handed to the library, as a consumer with a cached cost must do, because the final assignment pass orders the
 * leftover plans by {@code getCost()}; a merged plan's cost is refreshed by the local search the library runs on it.
 */
public final class CachedClarkeWright extends AbstractClarkeWrightAlgorithm<CachedCostPlan, TestNode> {

    private final TestNode destination;
    private boolean singleWalk;
    private FeasibilityChecker<CachedCostPlan> routeFeasibility;

    public CachedClarkeWright(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            TrackableAssignment<CachedCostPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<CachedCostPlan> localSearchAlgorithm, TestNode destination) {
        this(costCalculation, trackableAssignment, localSearchAlgorithm, destination, List.of(1D), List.of());
    }

    public CachedClarkeWright(PathCostCalculation<CachedCostPlan, TestNode, ?> costCalculation,
            TrackableAssignment<CachedCostPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<CachedCostPlan> localSearchAlgorithm, TestNode destination, List<Double> lambdas,
            List<Double> betas) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, OptimizationType.NO_RESTRICTION, lambdas,
                betas);
        this.destination = destination;
    }

    /**
     * Walks the savings exactly once, as versions before 3.2.0 did.
     */
    public CachedClarkeWright singleWalk() {
        this.singleWalk = true;
        return this;
    }

    @Override
    protected boolean isRejectedSavingRetried() {
        return !singleWalk;
    }

    /**
     * Wires {@code checker} into the route feasibility gate ({@code isRouteFeasible}); without it the gate accepts
     * every route.
     */
    public CachedClarkeWright withRouteFeasibility(FeasibilityChecker<CachedCostPlan> checker) {
        this.routeFeasibility = checker;
        return this;
    }

    @Override
    protected boolean isRouteFeasible(CachedCostPlan plan) {
        return routeFeasibility == null ? super.isRouteFeasible(plan) : routeFeasibility.getResult(plan).isFeasible();
    }

    @Override
    protected Comparator<CachedCostPlan> planComparator() {
        return Comparator.comparingLong(CachedCostPlan::getCost).thenComparing(CachedCostPlan::getCode);
    }

    @Override
    protected List<CachedCostPlan> getInitialPlans(TestNode node, List<TestNode> customers) {
        List<CachedCostPlan> plans = new ArrayList<>();
        for (TestNode customer : customers) {
            List<TestNode> nodes = new ArrayList<>(List.of(node, customer));
            if (destination != null) {
                nodes.add(destination);
            }
            CachedCostPlan plan = new CachedCostPlan("cw-" + customer.getCode(), nodes, customer.getZone());
            costCalculation.calculateCost(plan);
            plans.add(plan);
        }
        return plans;
    }

    @Override
    protected CachedCostPlan getNewPlan(CachedCostPlan plan, List<TestNode> nodes) {
        CachedCostPlan merged = new CachedCostPlan(plan.getCode(), nodes, plan.getZone());
        costCalculation.calculateCost(merged);
        return merged;
    }

}
