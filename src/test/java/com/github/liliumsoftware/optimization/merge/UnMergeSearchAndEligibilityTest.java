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

package com.github.liliumsoftware.optimization.merge;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestDoubleUnMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestSingleUnMerge;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Pins the parts of the un-merge algorithms that an identity local search and symmetric two-zone fixtures cannot
 * show: the scans restart from the first pair after an accepted un-merge, a plan is never un-merged with itself, both
 * touched plans are returned as the local search leaves them, and the double un-merge refuses plans that share a
 * missing zone or share other than exactly two zones.
 */
class UnMergeSearchAndEligibilityTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode a1 = TestNode.customer("A1", "Z1", 0, 10, 1);
    private final TestNode a2 = TestNode.customer("A2", "Z1", 0, 20, 1);
    private final TestNode b1 = TestNode.customer("B1", "Z2", 100, 30, 1);
    private final TestNode b2 = TestNode.customer("B2", "Z2", 100, 10, 1);
    private final TestNode b3 = TestNode.customer("B3", "Z2", 100, 20, 1);
    private final TestNode c1 = TestNode.customer("C1", "Z3", -100, 10, 1);
    private final TestNode c2 = TestNode.customer("C2", "Z3", -100, 20, 1);
    private final TestNode noZone1 = new TestNode("X1", TestNode.Type.CUSTOMER, null, 50, 30, 1);
    private final TestNode noZone2 = new TestNode("X2", TestNode.Type.CUSTOMER, null, 50, 40, 1);

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getNodes().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    private static TestAssignment fleet(int units) {
        return new TestAssignment(List.of(new TestTrackable("T", 9, units, false)));
    }

    private MatrixCostCalculation calculation() {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, a1, a2, b1, b2, b3, c1, c2, noZone1, noZone2));
        return calculation;
    }

    private TestPlan plan(String code, TestNode... customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(List.of(customers));
        return new TestPlan(code, nodes, "Z1");
    }

    // ---------------------------------------------------------------- scan

    @Test
    void afterAnAcceptedSingleUnMergeTheScanRestartsFromTheFirstPair() {
        // p1 = [A1, B1] and p2 = [A2, B2] both span Z1 and Z2, p3 = [B3] serves Z2 only. The pairs with p1 as the
        // receiver are not eligible (p1 spans two zones); (p3, p1) is: p3 pulls B1 out of p1, which leaves p1 = [A1],
        // a single-zone plan. Only a scan that goes back to the pair (p1, p2) lets p1 pull A2 out of p2; p2 = [B2] is
        // then a Z2-only plan as well and pulls p3's customers over, so p3 is dropped. A scan that went on behind p1
        // would instead let p3 take B2 and stop with three plans.
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", a1, b1), plan("p2", a2, b2), plan("p3", b3)));
        TestAssignment assignment = fleet(3);
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> new TestSingleUnMerge(assignment, new RecostingLocalSearch(calculation)).apply(plans));

        assertThat(routes(result)).containsExactly(List.of("p1", "O", "A1", "A2"),
                List.of("p2", "O", "B2", "B3", "B1"));
    }

    @Test
    void afterAnAcceptedDoubleUnMergeAnEarlierPairTheFleetCouldNotResourceIsTriedAgain() {
        // Vehicles with 4, 4, 3 and 2 seats (a plan needs one seat per customer). p0 (2 x Z1, 2 x Z2) and p1 (Z1, Z2)
        // would separate into two plans of three customers; with p2 and p3 holding three each, that needs four
        // vehicles of three seats or more, so the first pair is refused in both orientations. p2 and p3 (2 x Z3 and
        // 1 x Z4 each) do separate, into D-D (two customers) and C-C-C-C (four), which frees a three-seat vehicle. Only
        // a scan that returns to the first pair then separates p0 and p1 as well.
        List<TestNode> zone1 = new ArrayList<>();
        List<TestNode> zone2 = new ArrayList<>();
        List<TestNode> zone3 = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            zone1.add(TestNode.customer("A" + i, "Z1", 10 + i, 0, 1));
            zone2.add(TestNode.customer("B" + i, "Z2", 0, 10 + i, 1));
            zone3.add(TestNode.customer("C" + i, "Z3", -10 - i, 0, 1));
        }
        TestNode d0 = TestNode.customer("D0", "Z4", 0, -10, 1);
        TestNode d1 = TestNode.customer("D1", "Z4", 0, -11, 1);
        List<TestNode> nodes = new ArrayList<>(List.of(origin, d0, d1));
        nodes.addAll(zone1);
        nodes.addAll(zone2);
        nodes.addAll(zone3);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("p0", zone1.get(0), zone1.get(1), zone2.get(0), zone2.get(1)),
                plan("p1", zone1.get(2), zone2.get(2)),
                plan("p2", zone3.get(0), zone3.get(1), d0),
                plan("p3", zone3.get(2), zone3.get(3), d1)));
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("F1", 4), new TestTrackable("F2", 4),
                new TestTrackable("F3", 3), new TestTrackable("F4", 2)));
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> new TestDoubleUnMerge(assignment, new RecostingLocalSearch(calculation)).apply(plans));

        assertThat(routes(result)).containsExactly(List.of("p0", "O", "B0", "B1", "B2"),
                List.of("p1", "O", "A2", "A0", "A1"), List.of("p2", "O", "D0", "D1"),
                List.of("p3", "O", "C2", "C3", "C0", "C1"));
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertCustomerCountWithinCapacity(result);
    }

    @Test
    void aPlanListedTwiceIsNotUnMergedWithItself() {
        // The same plan object at two positions passes every eligibility test against itself (it shares its own
        // zones). Un-merging it with itself changes nothing a scan could ever finish on, so the pair is skipped and
        // the list comes back as it was.
        MatrixCostCalculation calculation = calculation();
        TestPlan single = plan("single", a1, a2);
        TestPlan mixed = plan("mixed", a1, b1);
        List<TestPlan> singleTwice = new ArrayList<>(List.of(single, single));
        List<TestPlan> mixedTwice = new ArrayList<>(List.of(mixed, mixed));

        List<TestPlan> singleResult = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> new TestSingleUnMerge(fleet(2), new RecostingLocalSearch(calculation)).apply(singleTwice));
        List<TestPlan> doubleResult = assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> new TestDoubleUnMerge(fleet(2), new RecostingLocalSearch(calculation)).apply(mixedTwice));

        assertThat(singleResult).hasSize(2).allSatisfy(plan -> assertThat(plan).isSameAs(single));
        assertThat(doubleResult).hasSize(2).allSatisfy(plan -> assertThat(plan).isSameAs(mixed));
        assertThat(routes(List.of(single, mixed))).containsExactly(List.of("single", "O", "A1", "A2"),
                List.of("mixed", "O", "A1", "B1"));
    }

    // ---------------------------------------------------------------- local search

    @Test
    void bothPlansOfASingleUnMergeAreReturnedAsTheLocalSearchLeavesThem() {
        // single = [A2(0,20)] receives A1(0,10) behind A2: O-A2-A1 costs 30, the open 2-opt turns it into O-A1-A2
        // (20). mixed = [B1(100,30), A1, B2(100,10)] is left with O-B1-B2 (130 + 20 = 150), which the 2-opt turns into
        // O-B2-B1 (110 + 20 = 130). With an identity local search the routes would stay O-A2-A1 and O-B1-B2.
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = new ArrayList<>(List.of(plan("single", a2), plan("mixed", b1, a1, b2)));
        TestAssignment assignment = fleet(2);
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = new TestSingleUnMerge(assignment,
                new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker())).apply(plans);

        assertThat(routes(result)).containsExactly(List.of("single", "O", "A1", "A2"),
                List.of("mixed", "O", "B2", "B1"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(20 + 130);
        PlanInvariants.assertEveryPlanHasTrackable(result);
    }

    @Test
    void bothPlansOfADoubleUnMergeAreReturnedAsTheLocalSearchLeavesThem() {
        // p1 = [A1, B1(100,30)] gives up A1 and receives B2(100,10) behind B1: O-B1-B2 (150) becomes O-B2-B1 (130).
        // p2 = [A2(0,20), B2] gives up B2 and receives A1(0,10) behind A2: O-A2-A1 (30) becomes O-A1-A2 (20).
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = new ArrayList<>(List.of(plan("p1", a1, b1), plan("p2", a2, b2)));
        TestAssignment assignment = fleet(2);
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = new TestDoubleUnMerge(assignment,
                new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker())).apply(plans);

        assertThat(routes(result)).containsExactly(List.of("p1", "O", "B2", "B1"), List.of("p2", "O", "A1", "A2"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(130 + 20);
        PlanInvariants.assertEveryPlanHasTrackable(result);
    }

    // ---------------------------------------------------------------- double un-merge eligibility

    @Test
    void twoPlansSharingARealZoneAndCustomersWithoutAZoneAreNotSeparated() {
        // Both plans span "the same two zones", Z1 and no zone at all (null), which is not a zone a plan could be
        // confined to; the pair is refused before the zones are ordered.
        MatrixCostCalculation calculation = calculation();
        TestDoubleUnMerge unMerge = new TestDoubleUnMerge(fleet(2), new RecostingLocalSearch(calculation));
        TestPlan first = plan("p1", a1, noZone1);
        TestPlan second = plan("p2", a2, noZone2);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));

        assertThat(unMerge.supportsPair(first, second)).isFalse();
        assertThat(unMerge.apply(plans)).containsExactly(first, second);
        assertThat(routes(plans)).containsExactly(List.of("p1", "O", "A1", "X1"), List.of("p2", "O", "A2", "X2"));
    }

    @Test
    void plansSharingTheSameZonesButNotExactlyTwoAreNotSeparated() {
        MatrixCostCalculation calculation = calculation();
        TestDoubleUnMerge unMerge = new TestDoubleUnMerge(fleet(2), new RecostingLocalSearch(calculation));
        // Z1+Z2+Z3 on both plans: the same zones, but swapping two of them would not leave either plan on one zone.
        TestPlan threeZones = plan("three", a1, b1, c1);
        TestPlan alsoThreeZones = plan("alsoThree", a2, b2, c2);
        // Z1 on both plans: the same single zone, nothing to separate.
        TestPlan oneZone = plan("one", a1);
        TestPlan sameOneZone = plan("sameOne", a2);

        assertThat(unMerge.supportsPair(threeZones, alsoThreeZones)).as("three shared zones").isFalse();
        assertThat(unMerge.supportsPair(oneZone, sameOneZone)).as("one shared zone").isFalse();
        for (List<TestPlan> pair : List.of(List.of(threeZones, alsoThreeZones), List.of(oneZone, sameOneZone))) {
            List<TestPlan> plans = new ArrayList<>(pair);
            List<List<String>> before = routes(plans);

            assertThat(unMerge.apply(plans)).containsExactlyElementsOf(pair);
            assertThat(routes(plans)).isEqualTo(before);
        }
    }

}
