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
import com.github.liliumsoftware.optimization.localsearch.AbstractOrOptAlgorithm;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Concrete Or-opt: rebuilds the plan around the candidate stop order, keeping its code, zone and resource
 * ({@link TestPlan#withNodes}). Counts the routes it builds, which separates the O(1) edge-additive evaluation (a route
 * per accepted move) from the full-recost path (a route per candidate).
 */
public final class TestOrOpt extends AbstractOrOptAlgorithm<TestPlan, TestNode> {

    private final AtomicLong builtRoutes = new AtomicLong();

    public TestOrOpt(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<TestPlan> feasibilityChecker) {
        super(costCalculation, feasibilityChecker);
    }

    public TestOrOpt(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
            FeasibilityChecker<TestPlan> feasibilityChecker, int maxSegmentLength, boolean reverse) {
        super(costCalculation, feasibilityChecker, maxSegmentLength, reverse);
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
