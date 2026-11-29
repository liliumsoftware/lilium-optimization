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
import com.github.liliumsoftware.optimization.support.SpeedAwareAssignment;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link TrackableAssignment#isExactIdleUnitDetection()}: each case {@link IdleUnitsKnownLimitationTest} pins for the
 * default heuristic is closed with the exact mode on, the exact mode does not flag a refusal that the idle units could
 * not cure (the heuristic does), its probe uses the augmenting-path matching when that is on, and
 * {@link TrackableAssignment#wantedFreedUnits} answers only for refused groups whose freed unit came from another
 * group.
 */
class ExactIdleUnitDetectionTest {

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

    // ---------------------------------------------------------------- the pinned limitations, closed

    @Test
    void aGroupThatNeedsTheIdleUnitThroughAHandOverIsFlagged() {
        // IdleUnitsKnownLimitationTest case 1: X (capacity 3) held by pA (1 customer), pB (3) without a unit, Y
        // (capacity 1) idle. With Y in reach pA moves to Y and hands X to pB.
        for (boolean greedy : List.of(false, true)) {
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3),
                    new TestTrackable("Y", 1))).withExactIdleUnits();
            TestPlan holder = plan("pA", "Z1", 1);
            holder.setTrackable(assignment.getTrackables().get(0));
            List<TestPlan> group = new ArrayList<>(List.of(holder, plan("pB", "Z1", 3)));
            List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

            boolean assigned = greedy ? assignment.assignGreedy(heldUnitsOnly, group)
                    : assignment.assign(heldUnitsOnly, group);

            assertThat(assigned).isFalse();
            assertThat(assignment.wantedIdleUnits(heldUnitsOnly)).as(greedy ? "assignGreedy" : "assign").isTrue();
            assertThat(units(group)).as("the probe ran on copies").containsExactly("pA=X#0", "pB=null");
        }
    }

    @Test
    void zoneGroupsGiveTheHandOverGroupItsSecondPass() {
        // IdleUnitsKnownLimitationTest case 2: the exact mode flags group Z1, which phase 2 runs again with Y in
        // reach; the result is the single-group result.
        List<TestPlan> plans = new ArrayList<>(List.of(plan("pA", "Z1", 1), plan("pB", "Z1", 3), plan("q", "Z2", 1)));
        MatrixCostCalculation calculation = isolatedZones(plans, origin);
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3), new TestTrackable("Y", 1),
                new TestTrackable("W", 5))).withExactIdleUnits();
        plans.get(0).setTrackable(assignment.getTrackables().get(0));
        plans.get(2).setTrackable(assignment.getTrackables().get(2));
        List<String> calls = Collections.synchronizedList(new ArrayList<>());
        BiFunction<List<TestPlan>, List<TestPlan>, List<TestPlan>> optimizer = (others, group) -> {
            List<TestPlan> candidate = new ArrayList<>(group.stream().map(TestPlan::copy).toList());
            calls.add(group.getFirst().getZone() + "=" + assignment.assign(others, candidate));
            return candidate;
        };

        List<TestPlan> grouped = ZoneGroups.apply(calculation, assignment, 2, plans, optimizer);

        assertThat(calls.subList(0, 2)).containsExactlyInAnyOrder("Z1=false", "Z2=true");
        assertThat(calls.subList(2, calls.size())).as("the ordered second pass").containsExactly("Z1=true");
        assertThat(units(grouped)).containsExactly("pA=Y#0", "pB=X#0", "q=W#0");
        assertThat(units(ZoneGroups.apply(calculation, assignment, 1, plans, optimizer)))
                .as("the single-group result").containsExactlyElementsOf(units(grouped));
    }

    @Test
    void aUnitFreedByAnotherGroupInTheParallelPhaseIsOffered() {
        // IdleUnitsKnownLimitationTest case 3: no unit is idle at the start; group Z1 gives up a plan and with it Y
        // during phase 1, and group Z2, which saw a refusal, gets its second pass and takes Y.
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", "Z1", 1), plan("p1b", "Z1", 1),
                plan("p2", "Z2", 1), plan("p2b", "Z2", 1)));
        MatrixCostCalculation calculation = isolatedZones(plans, origin);
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5), new TestTrackable("Y", 5),
                new TestTrackable("W", 5))).withExactIdleUnits();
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

        assertThat(calls.subList(0, 2)).containsExactlyInAnyOrder("Z1=true", "Z2=false");
        assertThat(calls.subList(2, calls.size())).as("only Z2 runs again").containsExactly("Z2=true");
        assertThat(units(result)).containsExactly("p1=X#0", "p2=W#0", "p2b=Y#0");
        assertThat(assignment.hasIdleUnits(result)).isFalse();
    }

    // ---------------------------------------------------------------- precision

    @Test
    void aRefusalTheIdleUnitsCannotCureIsNotFlagged() {
        // Three plans of three customers, X (capacity 3) in the group, Y (capacity 3) idle: pB fits Y on its own, so
        // the heuristic flags the group, but even with Y two plans fit no unit.
        for (boolean exact : List.of(false, true)) {
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3),
                    new TestTrackable("Y", 3)));
            if (exact) {
                assignment.withExactIdleUnits();
            }
            TestPlan holder = plan("pA", "Z1", 3);
            holder.setTrackable(assignment.getTrackables().get(0));
            List<TestPlan> group = new ArrayList<>(List.of(holder, plan("pB", "Z1", 3), plan("pC", "Z1", 3)));
            List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

            assertThat(assignment.assign(heldUnitsOnly, group)).isFalse();
            assertThat(assignment.wantedIdleUnits(heldUnitsOnly)).as(exact ? "exact" : "heuristic").isEqualTo(!exact);
        }
    }

    @Test
    void theProbeCompletesWithTheAugmentingPathMatchingWhenThatIsOn() {
        // Units by code: U1 (2) and U2 (3) are the group's, U3 (1) is idle. Even with U3 in reach the plans pX (1),
        // pY (2), pZ (3) need two simultaneous hand-overs, which relocate cannot do and the matching can.
        for (boolean augmenting : List.of(false, true)) {
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("U1", 2),
                    new TestTrackable("U2", 3), new TestTrackable("U3", 1)),
                    Comparator.comparing(TestTrackable::getCode)).withExactIdleUnits();
            if (augmenting) {
                assignment.withAugmentingPaths();
            }
            List<TestPlan> group = new ArrayList<>(List.of(plan("pX", "Z1", 1), plan("pY", "Z1", 2),
                    plan("pZ", "Z1", 3)));
            group.get(0).setTrackable(assignment.getTrackables().get(0));
            group.get(1).setTrackable(assignment.getTrackables().get(1));
            List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

            assertThat(assignment.assign(heldUnitsOnly, group)).isFalse();
            assertThat(assignment.wantedIdleUnits(heldUnitsOnly)).as(augmenting ? "matching" : "relocate")
                    .isEqualTo(augmenting);
        }
    }

    @Test
    void aSuccessfulCallStillUsesTheCheaperCategoryTest() {
        // Cost = route length x capacity: p runs 100 on X (capacity 5) for 500; the idle Y (capacity 2) would cost 200.
        SpeedAwareAssignment assignment = new SpeedAwareAssignment(List.of(new TestTrackable("X", 5),
                new TestTrackable("Y", 2))).withExactIdleUnits();
        TestPlan p = new TestPlan("p", List.of(origin, TestNode.customer("p-c", 0, 100, 1)));
        assignment.assignWithTrackable(p, assignment.getTrackables().getFirst());
        List<TestPlan> group = new ArrayList<>(List.of(p));
        List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

        assertThat(assignment.assign(heldUnitsOnly, group)).isTrue();
        assertThat(assignment.wantedIdleUnits(heldUnitsOnly)).isTrue();
        assertThat(assignment.wantedFreedUnits(heldUnitsOnly, group)).as("no refusal").isFalse();
    }

    // ---------------------------------------------------------------- wantedFreedUnits

    @Test
    void freedUnitsAreReportedOnlyForARefusedGroupWhoseFreedUnitCameFromAnotherGroup() {
        for (boolean exact : List.of(false, true)) {
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 1),
                    new TestTrackable("Y", 1), new TestTrackable("W", 1)));
            if (exact) {
                assignment.withExactIdleUnits();
            }
            TestPlan other = plan("other", "Z1", 1);
            other.setTrackable(assignment.getTrackables().get(0));
            TestPlan own = plan("own", "Z2", 1);
            own.setTrackable(assignment.getTrackables().get(1));
            TestPlan third = plan("third", "Z2", 1);
            third.setTrackable(assignment.getTrackables().get(2));
            List<TestPlan> group = new ArrayList<>(List.of(own, third, plan("new", "Z2", 1)));
            List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(other), group);

            assertThat(assignment.wantedFreedUnits(heldUnitsOnly, List.of(other, own, third)))
                    .as("no refusal yet").isFalse();
            assertThat(assignment.assign(heldUnitsOnly, group)).as("three plans, two units").isFalse();

            TestPlan otherWithoutUnit = plan("other", "Z1", 1);
            List<TestPlan> otherFreedX = List.of(otherWithoutUnit, own, third);
            assertThat(assignment.wantedFreedUnits(heldUnitsOnly, otherFreedX)).as(exact ? "exact" : "default")
                    .isEqualTo(exact);
            List<TestPlan> groupFreedY = List.of(other, third);
            assertThat(assignment.wantedFreedUnits(heldUnitsOnly, groupFreedY))
                    .as("the group's own unit was in its reach all along").isFalse();
            assertThat(assignment.wantedFreedUnits(new ArrayList<>(List.of(other)), otherFreedX))
                    .as("a plain list").isFalse();
        }
    }

}
