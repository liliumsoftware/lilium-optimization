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

package com.github.liliumsoftware.optimization.assignment;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.split.ZoneGroups;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins <strong>documented limitations</strong> of the default, not wanted behaviour: by default
 * {@link TrackableAssignment#wantedIdleUnits} is a per-plan heuristic, so {@link ZoneGroups} can leave a group at its
 * phase-1 result although idle units would help it (the Javadoc of both says so). Every case here shows the better
 * outcome a run over all plans as one group reaches. The opt-in exact detection
 * ({@link TrackableAssignment#isExactIdleUnitDetection()}) closes each case; {@link ExactIdleUnitDetectionTest} shows
 * it. A change that closes one of these gaps by default is an improvement and must update the matching test and that
 * Javadoc.
 */
class IdleUnitsKnownLimitationTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private static List<String> units(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getCode() + "=" + p.getTrackable()).toList();
    }

    private static MatrixCostCalculation isolatedZones(List<TestPlan> plans, TestNode origin) {
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        plans.forEach(p -> nodes.addAll(p.getCustomers()));
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    private TestPlan plan(String code, String zone, int customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        for (int i = 0; i < customers; i++) {
            nodes.add(TestNode.customer(code + "-c" + i, zone, 10 * (i + 1), 0, 1));
        }
        return new TestPlan(code, nodes, zone);
    }

    @Test
    void knownLimitationAGroupThatNeedsTheIdleUnitThroughAHandOverIsNotFlagged() {
        // X (capacity 3) is held by pA (1 customer); pB (3 customers) has no unit; Y (capacity 1) is idle. With Y in
        // reach pA moves to Y and hands X to pB. Without it pB cannot be served, yet neither plan alone is seen to
        // want Y: pB does not fit it, and pA is not made cheaper by it.
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3), new TestTrackable("Y", 1)));
        TestPlan holder = plan("pA", "Z1", 1);
        holder.setTrackable(assignment.getTrackables().get(0));
        List<TestPlan> group = new ArrayList<>(List.of(holder, plan("pB", "Z1", 3)));
        List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

        boolean withoutIdleUnits = assignment.assign(heldUnitsOnly, group);

        assertThat(withoutIdleUnits).isFalse();
        assertThat(assignment.wantedIdleUnits(heldUnitsOnly))
                .as("LIMITATION: the hand-over is not seen; a fix makes this true").isFalse();

        TestPlan sameHolder = plan("pA", "Z1", 1);
        sameHolder.setTrackable(assignment.getTrackables().get(0));
        List<TestPlan> sameGroup = new ArrayList<>(List.of(sameHolder, plan("pB", "Z1", 3)));
        assertThat(assignment.assign(new ArrayList<>(), sameGroup)).as("with the idle unit in reach").isTrue();
        assertThat(units(sameGroup)).containsExactly("pA=Y#0", "pB=X#0");
    }

    @Test
    void knownLimitationZoneGroupsLeaveAPlanUnassignedThatASingleGroupAssigns() {
        // The hand-over case above as group Z1 of two; group Z2 is settled. Group Z1 is not flagged, so phase 2 does
        // not run it again with Y in reach.
        List<TestPlan> plans = new ArrayList<>(List.of(plan("pA", "Z1", 1), plan("pB", "Z1", 3), plan("q", "Z2", 1)));
        MatrixCostCalculation calculation = isolatedZones(plans, origin);
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3), new TestTrackable("Y", 1),
                new TestTrackable("W", 5)));
        plans.get(0).setTrackable(assignment.getTrackables().get(0));
        plans.get(2).setTrackable(assignment.getTrackables().get(2));
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        BiFunction<List<TestPlan>, List<TestPlan>, List<TestPlan>> optimizer = (others, group) -> {
            List<TestPlan> candidate = new ArrayList<>(group.stream().map(TestPlan::copy).toList());
            calls.add(group.getFirst().getZone() + "=" + assignment.assign(others, candidate));
            return candidate;
        };

        List<TestPlan> grouped = ZoneGroups.apply(calculation, assignment, 2, plans, optimizer);

        assertThat(calls).as("one run per group, no second pass").containsExactlyInAnyOrder("Z1=false", "Z2=true");
        assertThat(units(grouped)).as("LIMITATION: a fix gives pA=Y#0, pB=X#0")
                .containsExactly("pA=X#0", "pB=null", "q=W#0");
        assertThat(assignment.hasIdleUnits(grouped)).as("Y is still idle").isTrue();

        List<TestPlan> single = ZoneGroups.apply(calculation, assignment, 1, plans, optimizer);
        assertThat(units(single)).containsExactly("pA=Y#0", "pB=X#0", "q=W#0");
    }

    @Test
    void knownLimitationAUnitFreedByAnotherGroupInTheParallelPhaseIsNotOffered() {
        // No unit is idle at the start: group Z1 holds X and Y, group Z2 holds W and has a plan without a unit. Group
        // Z1 gives a plan (and with it Y) up during phase 1; the idle-unit lists were made before that, so group Z2 is
        // not flagged for a unit it could not have seen, and the ordered phase finds nobody to run.
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", "Z1", 1), plan("p1b", "Z1", 1),
                plan("p2", "Z2", 1), plan("p2b", "Z2", 1)));
        MatrixCostCalculation calculation = isolatedZones(plans, origin);
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5), new TestTrackable("Y", 5),
                new TestTrackable("W", 5)));
        for (int i = 0; i < 3; i++) {
            plans.get(i).setTrackable(assignment.getTrackables().get(i));
        }
        List<String> calls = Collections.synchronizedList(new ArrayList<>());

        List<TestPlan> result = ZoneGroups.apply(calculation, assignment, 2, plans, (others, group) -> {
            List<TestPlan> candidate = new ArrayList<>(group.stream().map(TestPlan::copy).toList());
            if (candidate.getFirst().getCode().equals("p1")) {
                candidate.remove(1);
            }
            calls.add(group.getFirst().getZone() + "=" + assignment.assign(others, candidate));
            return candidate;
        });

        assertThat(calls).as("one run per group, no second pass").containsExactlyInAnyOrder("Z1=true", "Z2=false");
        assertThat(units(result)).as("LIMITATION: a fix gives p2b=Y#0")
                .containsExactly("p1=X#0", "p2=W#0", "p2b=null");
        assertThat(assignment.hasIdleUnits(result)).as("Y was freed and is idle").isTrue();
    }

}
