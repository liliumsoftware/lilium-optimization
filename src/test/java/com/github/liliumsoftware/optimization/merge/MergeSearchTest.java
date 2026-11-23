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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.SpeedAwareAssignment;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parts of the merge search that symmetric zones and an identity local search cannot show: the direction of the
 * zone test, the local search of the merged route (which can decide whether the merge pays), the restart after an
 * accepted merge, and the repair pass of the resource assignment. Open routes from {@code O(0,0)}, Manhattan
 * distances; a merge of {@code first} and {@code second} is {@code first}'s stops followed by {@code second}'s
 * customers, and keeps {@code first}'s code and zone.
 */
class MergeSearchTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getCustomers().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    private static TestAssignment fleet() {
        return new TestAssignment(List.of(new TestTrackable("T1", 9), new TestTrackable("T2", 9),
                new TestTrackable("T3", 9)));
    }

    private static MatrixCostCalculation calculation(Map<String, List<String>> neighbours, TestNode... customers) {
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE, neighbours);
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        nodes.addAll(List.of(customers));
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    // ---------------------------------------------------------------- direction of the zone test

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aPlanOnlyAbsorbsAPlanWhoseZoneItsOwnZoneLists(boolean absorberListsTheOther) {
        // PA (zone ZA) [O, a (0,10)] = 10 and PB (zone ZB) [O, b (0,20)] = 20: 30.
        // PA absorbing PB gives [O, a, b] = 20, an improvement; PB absorbing PA gives [O, b, a] = 30, none.
        // So the only merge worth making needs ZA to list ZB. With ZA: [ZA, ZB], ZB: [ZB] it is made; with the lists
        // the other way round (ZA: [ZA], ZB: [ZB, ZA]) only the useless orientation is allowed and nothing happens.
        TestNode a = TestNode.customer("a", "ZA", 0, 10);
        TestNode b = TestNode.customer("b", "ZB", 0, 20);
        MatrixCostCalculation calculation = calculation(absorberListsTheOther
                ? Map.of("ZA", List.of("ZA", "ZB"), "ZB", List.of("ZB"))
                : Map.of("ZA", List.of("ZA"), "ZB", List.of("ZB", "ZA")), a, b);
        TestAssignment assignment = fleet();
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("PA", List.of(ORIGIN, a), "ZA"),
                new TestPlan("PB", List.of(ORIGIN, b), "ZB")));
        assertThat(assignment.assign(plans)).isTrue();
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = new TestMerge(calculation, assignment, new NoOpLocalSearch()).apply(plans);

        if (absorberListsTheOther) {
            assertThat(routes(result)).containsExactly(List.of("PA", "a", "b"));
            assertThat(result.getFirst().getZone()).isEqualTo("ZA");
            assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(20);
        } else {
            assertThat(result).isEqualTo(snapshot);
        }
    }

    // ---------------------------------------------------------------- local search of the merged route

    @Test
    void theMergedRouteIsJudgedAfterTheLocalSearchHasImprovedIt() {
        // PA (ZA) [O, a (0,20)] = 20 and PB (ZB) [O, b (0,10)] = 10: 30. Only ZA lists the other zone, so the one
        // allowed merge is PA absorbing PB: [O, a, b] = 20 + 10 = 30, no improvement as it stands. A 2-opt turns the
        // merged route into [O, b, a] = 20, which is one: the local search runs before the merge is judged.
        TestNode a = TestNode.customer("a", "ZA", 0, 20);
        TestNode b = TestNode.customer("b", "ZB", 0, 10);
        MatrixCostCalculation calculation = calculation(Map.of("ZA", List.of("ZA", "ZB"), "ZB", List.of("ZB")), a, b);
        List<LocalSearchAlgorithm<TestPlan>> searches = List.of(
                new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()), new NoOpLocalSearch());
        for (LocalSearchAlgorithm<TestPlan> localSearch : searches) {
            TestAssignment assignment = fleet();
            List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("PA", List.of(ORIGIN, a), "ZA"),
                    new TestPlan("PB", List.of(ORIGIN, b), "ZB")));
            assertThat(assignment.assign(plans)).isTrue();
            List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

            List<TestPlan> result = new TestMerge(calculation, assignment, localSearch).apply(plans);

            if (localSearch instanceof NoOpLocalSearch) {
                // the control: without an improving local search the merge does not pay and is not made
                assertThat(result).isEqualTo(snapshot);
            } else {
                assertThat(routes(result)).containsExactly(List.of("PA", "b", "a"));
                assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(20);
                PlanInvariants.assertEveryPlanHasTrackable(result);
            }
        }
    }

    // ---------------------------------------------------------------- restart after an accepted merge

    @Test
    void afterAnAcceptedMergeTheScanRestartsFromTheFirstPair() {
        // a (0,100) in P0 (zone Z0), b (-60,100) in P1 (Z1), c (-10,0) in P2 (Z2); only Z2 lists other zones, so only
        // P2 can absorb. O-a 100, O-b 160, O-c 10, c-a 110, c-b 150, b-a 60: 270 in total.
        // First scan: (P0, P1) is barred by the zones; (P0, P2): P2 absorbing P0 gives [O, c, a] = 120 for 110, no;
        // (P1, P2): P2 absorbing P1 gives [O, c, b] = 160 for 170: accepted, 260.
        // Only now does the first pair pay: P2 [O, c, b] absorbing P0 gives [O, c, b, a] = 220 for 260. The scan must
        // go back to the first plan to find it.
        TestNode a = TestNode.customer("a", "Z0", 0, 100);
        TestNode b = TestNode.customer("b", "Z1", -60, 100);
        TestNode c = TestNode.customer("c", "Z2", -10, 0);
        MatrixCostCalculation calculation = calculation(Map.of("Z0", List.of("Z0"), "Z1", List.of("Z1"),
                "Z2", List.of("Z2", "Z1", "Z0")), a, b, c);
        TestAssignment assignment = fleet();
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("P0", List.of(ORIGIN, a), "Z0"),
                new TestPlan("P1", List.of(ORIGIN, b), "Z1"), new TestPlan("P2", List.of(ORIGIN, c), "Z2")));
        assertThat(assignment.assign(plans)).isTrue();
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(270);

        List<TestPlan> result = new TestMerge(calculation, assignment, new NoOpLocalSearch()).apply(plans);

        assertThat(routes(result)).containsExactly(List.of("P2", "c", "b", "a"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(220);
        PlanInvariants.assertEveryPlanHasTrackable(result);
    }

    // ---------------------------------------------------------------- repair pass of the assignment

    @Test
    void aMergeThatOnlyPaysOnceTheUnitsAreExchangedIsAccepted() {
        // SpeedAwareAssignment: a plan costs its length times the capacity of its vehicle; units U2, U5, U9.
        // PA [O, a (0,10)] = 10, PB [O, b (0,12)] = 12, PC [O, c1 (100,0), c2 (110,0)] = 110.
        // The best start gives the long route the cheap unit: PC on U2 (220), PB on U5 (60), PA on U9 (90): 370.
        // PA absorbing PB gives [O, a, b] = 12. The greedy pass hands out the smallest fitting unit in list order:
        // the merged plan takes U2 (24) and PC is left with U5 (550), 574 in total, worse than 370. The exchange pass
        // of assignAndExchange swaps the two units: 5 * 12 + 2 * 110 = 280 < 370. Without the repair pass no merge of
        // this instance pays.
        TestNode a = TestNode.customer("a", 0, 10);
        TestNode b = TestNode.customer("b", 0, 12);
        TestNode c1 = TestNode.customer("c1", 100, 0);
        TestNode c2 = TestNode.customer("c2", 110, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, c1, c2));
        SpeedAwareAssignment assignment = new SpeedAwareAssignment(List.of(new TestTrackable("U2", 2),
                new TestTrackable("U5", 5), new TestTrackable("U9", 9)));
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("PA", List.of(ORIGIN, a)),
                new TestPlan("PB", List.of(ORIGIN, b)), new TestPlan("PC", List.of(ORIGIN, c1, c2))));
        assertThat(assignment.assignAndExchange(plans)).isTrue();
        assertThat(CostCalculation.totalCost(plans)).isEqualTo(370);

        List<TestPlan> result = new TestMerge(calculation, assignment, new NoOpLocalSearch()).apply(plans);

        assertThat(routes(result)).containsExactly(List.of("PA", "a", "b"), List.of("PC", "c1", "c2"));
        assertThat(result).extracting(plan -> plan.getTrackable().getCode()).containsExactly("U5", "U2");
        assertThat(CostCalculation.totalCost(result)).isEqualTo(280);
    }

}
