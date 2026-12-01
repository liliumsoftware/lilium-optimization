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
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * Clarke-Wright over {@link TestPlan}s costed by an {@link EdgeCostModel}: the same hooks as {@link TestClarkeWright}
 * (round-trip seed plans named {@code cw-<customer>}, merged plans keep the code of their first plan, plans ordered by
 * cost then code), except that every plan it creates carries the model ({@link TestPlan#setEdgeCosts}), so its live
 * cost agrees with a {@link MatrixCostCalculation} built from the same model. Copies and siblings made later by other
 * algorithms keep the model, so this construction is the only place an evaluation run needs to attach it.
 *
 * <p>With a {@code null} model it behaves exactly like {@link TestClarkeWright} with the same arguments (the
 * {@code ModelClarkeWrightTest} compares the two plan for plan).
 */
public final class ModelClarkeWright extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

    private final TestNode destination;
    private final EdgeCostModel edgeCosts;
    private ToIntFunction<TestNode> vetoLoad;
    private long vetoCapacity;
    private int savingsNeighbors;

    /**
     * A construction with the classic saving ({@code λ = 1}).
     *
     * @param costCalculation      the cost model, built from {@code edgeCosts}
     * @param trackableAssignment  the fleet
     * @param localSearchAlgorithm the local search of merged routes
     * @param destination          the return depot, {@code null} for open routes
     * @param optimizationType     the zone policy
     * @param edgeCosts            the model every created plan carries; {@code null} for the Manhattan distance
     */
    public ModelClarkeWright(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment, LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            TestNode destination, OptimizationType optimizationType, EdgeCostModel edgeCosts) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, optimizationType);
        this.destination = destination;
        this.edgeCosts = edgeCosts;
    }

    /**
     * Vetoes every merge whose combined load (in the instance's unit: customers or demand) exceeds {@code capacity},
     * the largest vehicle of the fleet: the capacity rule of the assignment would refuse such a merge anyway, so the
     * result is the same and the refused attempts skip the plan-list copy and the assignment run.
     */
    public ModelClarkeWright withLoadVeto(ToIntFunction<TestNode> load, long capacity) {
        this.vetoLoad = load;
        this.vetoCapacity = capacity;
        return this;
    }

    /**
     * Restricts the savings to pairs of near neighbours (granular savings, {@code savingsNeighbors()}); changes
     * results.
     */
    public ModelClarkeWright withSavingsNeighbors(int neighbors) {
        this.savingsNeighbors = neighbors;
        return this;
    }

    @Override
    protected int savingsNeighbors() {
        return savingsNeighbors;
    }

    @Override
    protected boolean isMergeable(TestPlan firstPlan, TestPlan secondPlan) {
        if (vetoLoad == null) {
            return true;
        }
        long load = 0;
        for (TestNode customer : firstPlan.getCustomers()) {
            load += vetoLoad.applyAsInt(customer);
        }
        for (TestNode customer : secondPlan.getCustomers()) {
            load += vetoLoad.applyAsInt(customer);
        }
        return load <= vetoCapacity;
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
            TestPlan plan = new TestPlan("cw-" + customer.getCode(), nodes, customer.getZone());
            plan.setEdgeCosts(edgeCosts);
            plans.add(plan);
        }
        return plans;
    }

    @Override
    protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
        TestPlan newPlan = new TestPlan(plan.getCode(), nodes, plan.getZone());
        newPlan.setEdgeCosts(edgeCosts);
        return newPlan;
    }

}
