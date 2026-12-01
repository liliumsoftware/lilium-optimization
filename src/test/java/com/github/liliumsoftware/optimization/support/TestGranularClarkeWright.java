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
import com.github.liliumsoftware.optimization.clarkewright.Saving;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Clarke-Wright over {@link TestPlan}s with <em>granular savings</em>: {@link #savingsNeighbors()} returns the
 * {@code k} given to the constructor, so only pairs of near neighbours get a saving (0 = every pair, the library's
 * default). The domain hooks are those of {@link TestClarkeWright} (seed plans {@code ORIGIN -> customer[ ->
 * DESTINATION]}), so for {@code k = 0} both build the same plans.
 */
public final class TestGranularClarkeWright extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

    private final TestNode destination;
    private final int neighbors;

    public TestGranularClarkeWright(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            TestNode destination, OptimizationType optimizationType, List<Double> lambdas, List<Double> betas,
            int neighbors) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, optimizationType, lambdas, betas);
        this.destination = destination;
        this.neighbors = neighbors;
    }

    public TestGranularClarkeWright(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment,
            LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            TestNode destination, int neighbors) {
        this(costCalculation, trackableAssignment, localSearchAlgorithm, destination, OptimizationType.NO_RESTRICTION,
                List.of(1D), List.of(), neighbors);
    }

    /**
     * The granular restriction: the {@code k} nearest customers of each customer.
     */
    @Override
    protected int savingsNeighbors() {
        return neighbors;
    }

    /**
     * The savings with every route starting and ending at {@code origin}, as in
     * {@link TestClarkeWright#savings(TestNode, List, double, double)}.
     */
    public List<Saving> savings(TestNode origin, List<TestNode> customers, double lambda, double beta) {
        return getSavings(origin, customers, node -> origin, node -> origin, lambda, beta);
    }

    @Override
    protected Comparator<TestPlan> planComparator() {
        return Comparator.comparingLong(TestPlan::getCost).thenComparing(TestPlan::getCode);
    }

    @Override
    protected List<TestPlan> getInitialPlans(TestNode node, List<TestNode> customers) {
        List<TestPlan> plans = new ArrayList<>();
        for (TestNode customer : customers) {
            List<TestNode> nodes = new ArrayList<>();
            nodes.add(node);
            nodes.add(customer);
            if (destination != null) {
                nodes.add(destination);
            }
            plans.add(new TestPlan("cw-" + customer.getCode(), nodes, customer.getZone()));
        }
        return plans;
    }

    @Override
    protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
        return new TestPlan(plan.getCode(), nodes, plan.getZone());
    }

}
