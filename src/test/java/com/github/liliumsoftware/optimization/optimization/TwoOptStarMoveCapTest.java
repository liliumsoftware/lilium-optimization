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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The safety cap of the 2-opt* search: a {@code compare} override that is not a strict improvement could accept moves
 * for ever, so one call stops after 100 000 accepted moves. Kept apart because it has to run all of them.
 */
@Timeout(60)
class TwoOptStarMoveCapTest {

    /**
     * A {@code compare} that accepts ties swaps the customers of two equally long routes back and forth for ever; the
     * cap of 100 000 accepted moves ends the call with a valid result.
     */
    @Test
    void aTieAcceptingCompareStopsAtTheMoveCap() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode destination = TestNode.destination("D", 0, 0);
        TestNode a = TestNode.customer("a", 10, 10, 1);
        TestNode b = TestNode.customer("b", 10, -10, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, destination, a, b));
        calculation.declareEdgeAdditive();
        // one seat per vehicle, so the merges are refused; the repair passes are skipped to keep 100 000 moves fast
        TrackableAssignment<TestPlan, TestTrackable> assignment = new TrackableAssignment<>(List.of(
                new TestTrackable("T1", 1), new TestTrackable("T2", 1))) {
            @Override
            public boolean assign(List<TestPlan> otherPlans, List<TestPlan> plans) {
                return assign(plans);
            }

            @Override
            protected boolean assign(TestPlan plan, TestTrackable trackable) {
                return CapacityRules.assign(plan, trackable);
            }

            @Override
            protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
                return CapacityRules.assign(plan, trackables);
            }

            @Override
            protected Comparator<TestTrackable> comparator(TestPlan plan) {
                return CapacityRules.comparator();
            }

            @Override
            protected TrackableCategory getCategory(TestTrackable trackable) {
                return CapacityRules.category(trackable);
            }
        };
        AtomicInteger accepted = new AtomicInteger();
        LocalSearchAlgorithm<TestPlan> countingLocalSearch = new LocalSearchAlgorithm<>() {
            @Override
            public TestPlan apply(TestPlan plan) {
                accepted.incrementAndGet();
                return plan;
            }
        };
        AbstractTwoOptStarAlgorithm<TestPlan, TestNode> algorithm = new AbstractTwoOptStarAlgorithm<>(calculation,
                assignment, countingLocalSearch, new AlwaysFeasibleChecker(), 0) {
            @Override
            protected boolean compare(long newCost, long oldCost) {
                return newCost <= oldCost;
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("A", List.of(origin, a, destination)),
                new TestPlan("B", List.of(origin, b, destination))));
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = algorithm.apply(plans);

        assertThat(accepted.get()).as("two local search runs per accepted move").isEqualTo(200_000);
        PlanInvariants.assertValidSolution(result, origin, destination, List.of(a, b));
    }

}
