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

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractTwoOptStarAlgorithm;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.util.List;
import java.util.function.ToIntFunction;

/**
 * 2-opt* whose cheap veto ({@code supports(first, second, i, j)}) refuses every cut that would load either new route
 * beyond the largest vehicle of the fleet, in the instance's load unit (customers or demand). That is a necessary
 * condition of the assignment's capacity rule, so the veto only skips candidates the assignment would refuse anyway;
 * it generalises {@code TestTwoOptStar#capacityPreCheck} (seat counts) to demands. New routes are built with
 * {@link TestPlan#withNodes}, which keeps the plan's edge cost model.
 */
final class VetoTwoOptStar extends AbstractTwoOptStarAlgorithm<TestPlan, TestNode> {

    private final ToIntFunction<TestNode> load;
    private final long maxLoad;

    VetoTwoOptStar(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            TrackableAssignment<TestPlan, ?> trackableAssignment, LocalSearchAlgorithm<TestPlan> localSearchAlgorithm,
            FeasibilityChecker<TestPlan> feasibilityChecker, int neighbors, ToIntFunction<TestNode> load,
            long maxLoad) {
        super(costCalculation, trackableAssignment, localSearchAlgorithm, feasibilityChecker, neighbors);
        this.load = load;
        this.maxLoad = maxLoad;
    }

    @Override
    protected boolean supports(TestPlan first, TestPlan second, int i, int j) {
        List<TestNode> a = first.getCustomers();
        List<TestNode> b = second.getCustomers();
        long headA = sum(a, 0, i);
        long tailA = sum(a, i, a.size());
        long headB = sum(b, 0, j);
        long tailB = sum(b, j, b.size());
        return headA + tailB <= maxLoad && headB + tailA <= maxLoad;
    }

    private long sum(List<TestNode> customers, int from, int to) {
        long total = 0;
        for (int k = from; k < to; k++) {
            total += load.applyAsInt(customers.get(k));
        }
        return total;
    }

    @Override
    protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
        return plan.withNodes(nodes);
    }

}
