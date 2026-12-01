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
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AbstractAlnsAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsDestroyOperator;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Concrete adaptive large neighbourhood search over {@link TestPlan}s, and the reference implementation of every hook
 * of {@link AbstractAlnsAlgorithm}, as follows.
 * <ul>
 *   <li>{@code newPlan}: opens routes {@code [origin, destination]} named {@code alns-1}, {@code alns-2}, … (the
 *       smallest free number) once {@link #opensRoutes} has been called; by default no route is opened;</li>
 *   <li>{@code isRouteFeasible}: a configurable predicate ({@link #gate}), recording every route it is asked
 *       about;</li>
 *   <li>{@code isCostIndependentOfResources}: {@link #costFirst()}, valid for {@code TestPlan} unless a cost multiplier
 *       is in play;</li>
 *   <li>{@code supports(plan, position)}: customers whose code is {@linkplain #pin pinned} stay in their route;</li>
 *   <li>{@code destroy}: the built-in operators, exposed through {@link #destroyWith}.</li>
 * </ul>
 */
public final class TestAlns extends AbstractAlnsAlgorithm<TestPlan, TestNode> {

    private final List<TestPlan> gated = new ArrayList<>();
    private TestNode origin;
    private TestNode destination;
    private boolean opensRoutes;
    private boolean costFirst;
    private Predicate<TestPlan> gate = plan -> true;
    private Set<String> pinned = Set.of();

    public TestAlns(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment, LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            List<? extends AbstractInsertionAlgorithm<TestPlan, TestNode, ?>> repairAlgorithms,
            AlnsParameters parameters) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, repairAlgorithms, parameters);
    }

    private static boolean hasCode(List<TestPlan> plans, String code) {
        return plans.stream().anyMatch(plan -> plan.getCode().equals(code));
    }

    /**
     * Lets the repair open new routes {@code [origin, destination]} ({@code destination} may be {@code null} for open
     * routes).
     */
    public TestAlns opensRoutes(TestNode routeOrigin, TestNode routeDestination) {
        this.origin = routeOrigin;
        this.destination = routeDestination;
        this.opensRoutes = true;
        return this;
    }

    /**
     * Declares the plan cost independent of the assigned resource, so candidates are judged by cost before the fleet is
     * re-assigned.
     */
    public TestAlns costFirst() {
        this.costFirst = true;
        return this;
    }

    /**
     * Sets the route feasibility gate.
     */
    public TestAlns gate(Predicate<TestPlan> routeFeasible) {
        this.gate = routeFeasible;
        return this;
    }

    /**
     * Keeps the customers with these codes in their routes.
     */
    public TestAlns pin(Set<String> codes) {
        this.pinned = Set.copyOf(codes);
        return this;
    }

    /**
     * Every route the gate was asked about, in order (not thread-safe: for single-group runs only).
     */
    public List<TestPlan> gated() {
        return gated;
    }

    /**
     * Runs one built-in destroy operator with a generator of the given seed.
     */
    public List<TestNode> destroyWith(AlnsDestroyOperator operator, List<TestPlan> plans, int count, long seed) {
        return destroy(operator, plans, count, new Random(seed));
    }

    @Override
    protected TestPlan newPlan(List<TestPlan> plans) {
        if (!opensRoutes) {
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
        gated.add(plan);
        return gate.test(plan);
    }

    @Override
    protected boolean isCostIndependentOfResources() {
        return costFirst;
    }

    @Override
    protected boolean supports(TestPlan plan, int position) {
        return super.supports(plan, position) && !pinned.contains(plan.getNodes().get(position).getCode());
    }

}
