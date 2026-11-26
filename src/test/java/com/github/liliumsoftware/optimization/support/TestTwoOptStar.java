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
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractTwoOptStarAlgorithm;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Concrete 2-opt* (tail exchange): the route hook rebuilds the plan around the new stop order, keeping its code, zone
 * and resource ({@link TestPlan#withNodes}). It counts the routes it builds, so tests can tell the O(1) edge-additive
 * evaluation (which builds routes only for candidates it tries) from the full-recost path (which builds two per cut).
 * {@link #capacityPreCheck} demonstrates the cheap veto hook.
 */
public final class TestTwoOptStar extends AbstractTwoOptStarAlgorithm<TestPlan, TestNode> {

    private final AtomicLong builtRoutes = new AtomicLong();
    private int seats = Integer.MAX_VALUE;

    public TestTwoOptStar(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment, LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            FeasibilityChecker<TestPlan> feasibilityChecker, int neighbors) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, feasibilityChecker, neighbors);
    }

    /**
     * Vetoes, before any copy or assignment, the cuts that would put more than {@code seats} customers on a route:
     * the cheap necessary condition of {@code CapacityRules} for a fleet whose largest vehicle has {@code seats}
     * seats, as {@code supports(first, second, i, j)} is meant to be used.
     */
    public TestTwoOptStar capacityPreCheck(int seats) {
        this.seats = seats;
        return this;
    }

    @Override
    protected boolean supports(TestPlan first, TestPlan second, int i, int j) {
        int p = first.getCustomerCount();
        int q = second.getCustomerCount();
        return i + q - j <= seats && j + p - i <= seats;
    }

    public long builtRoutes() {
        return builtRoutes.get();
    }

    @Override
    protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
        builtRoutes.incrementAndGet();
        return plan.withNodes(nodes);
    }

}
