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

package com.github.liliumsoftware.optimization.constraint;

import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Stats;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Wiring;
import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Defects found by the constraint tests, each as the test that fails today, disabled until the library is fixed.
 *
 * <p><strong>2-opt* gates only its two new routes.</strong> {@code AbstractTwoOptStarAlgorithm.Search#commit}
 * re-assigns the resources of the whole candidate ({@code trackableAssignment.assign(otherPlans, candidate)}) and then
 * asks {@code isRouteFeasible} only for the (at most two) routes whose stops changed. A third route that the
 * re-assignment moved to another unit is never put to the gate, although the shared contract (see {@code
 * FeasibilityChecker}: "it is asked for every route a move creates or changes (new stops, or a different resource
 * ...)", and "every route an algorithm returns either was accepted by the gate ... or is a route of the algorithm's
 * input unchanged (same stops in the same order, same resource)") requires it, and every other route-changing template
 * does it through {@code BaseAlgorithm#areChangedRoutesFeasible}. A rule that depends on the resource and is not also
 * enforced by the {@code assign} hooks (a vehicle-specific capacity, a depot or driver binding, a shift length per
 * vehicle) is then broken by an accepted move. Suggested fix: replace the two-route check with {@code
 * areChangedRoutesFeasible(plans, candidate, removedIndex, this::isRouteFeasible)}, where {@code removedIndex} is the
 * position of the route the move emptied ({@code a} or {@code b}) or {@code -1}.
 */
class ConstraintDefectTest {

    /**
     * Minimal reproduction. Open routes from O(0,0); R3 = [O, H(-50,-100)] carries 20 on the large unit L1 (25);
     * R1 = [O, A(0,10), B(100,20)] and R2 = [O, C(100,10), E(0,20)] carry 2 each. The only improving tail exchange
     * swaps the tails of R1 and R2 (total 340 -> 140): R1' = [O, A, E], R2' = [O, C, B]. The assignment, which knows
     * no loads, re-assigns the whole candidate smallest unit first in list order: R3 gets S (10), R1' and R2' get L1
     * and L2. The gate (capacity with the unit held) is asked only about R1' and R2', so R3 comes back on S carrying
     * 20 &gt; 10.
     */
    @Test
    @Disabled("defect: 2-opt* puts only its two new routes to isRouteFeasible; a route the re-assignment moved to "
            + "another unit is returned unchecked (see the class description)")
    void twoOptStarNeverReturnsARouteTheReassignmentMovedOntoAUnitTheGateRefuses() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode h = TestNode.customer("H", -50, -100, 20);
        TestNode a = TestNode.customer("A", 0, 10, 1);
        TestNode b = TestNode.customer("B", 100, 20, 1);
        TestNode c = TestNode.customer("C", 100, 10, 1);
        TestNode e = TestNode.customer("E", 0, 20, 1);
        TestTrackable small = new TestTrackable("S", 10);
        TestTrackable large1 = new TestTrackable("L1", 25);
        TestTrackable large2 = new TestTrackable("L2", 25);
        List<TestTrackable> fleet = List.of(small, large1, large2);
        ConstraintModel capacity = new ConstraintModel().withDemandCapacity(fleet);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, h, a, b, c, e));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R3", large1, origin, h), plan("R1", large2, origin, a, b), plan("R2", small, origin, c, e)));
        capacity.assertSatisfied(plans);

        List<TestPlan> result = new TestTwoOptStar(calculation,
                ConstraintAssignment.forPlans(fleet, capacity, ConstraintAssignment.Scope.NONE),
                new NoOpLocalSearch(), ConstraintChecker.forPlans(capacity), 0).apply(plans);

        capacity.assertSatisfied(result);
    }

    /**
     * The same defect on the seeded capacity and multi-depot instances: with the resource-dependent rules in the
     * checker and the gate only, 2-opt* returns routes that break them; every other algorithm keeps them (see
     * {@link ConstraintSweepTest#wiredThroughTheGateAloneEveryRouteObeysTheRule}).
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = ConstraintInstances.Kind.class, names = {"CAPACITY", "MULTI_DEPOT"})
    @Disabled("defect: 2-opt* puts only its two new routes to isRouteFeasible (see the class description)")
    void twoOptStarWithResourceRulesInTheGateAloneKeepsEveryRouteFeasible(ConstraintInstances.Kind kind) {
        Stats stats = ConstraintAlgorithms.sweep(Algorithm.TWO_OPT_STAR, kind, true, 2, 12, Wiring.GATE_ONLY, false);
        assertThat(stats.violations()).isZero();
    }

    private static TestPlan plan(String code, TestTrackable unit, TestNode... nodes) {
        TestPlan plan = new TestPlan(code, List.of(nodes));
        plan.setTrackable(unit);
        return plan;
    }

}
