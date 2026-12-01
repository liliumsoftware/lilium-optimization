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

import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The oracle of the constraint tests, {@link ConstraintModel}, checked by hand on routes small enough to compute on
 * paper (Manhattan travel times, so every edge below is the sum of its coordinate differences), together with the
 * two consumer hooks built on it. Every other constraint test trusts this class, so its rules are pinned here one by
 * one.
 */
class ConstraintModelTest {

    private static final TestNode O = TestNode.origin("O", 0, 0);
    private static final TestNode D = TestNode.destination("D", 0, 0);
    private static final TestNode A = TestNode.customer("A", 0, 10, 4);
    private static final TestNode B = TestNode.customer("B", 0, 20, 7);
    private static final TestNode C = TestNode.customer("C", 0, 30, 2);

    private static TestPlan route(TestNode... nodes) {
        return new TestPlan("R", List.of(nodes));
    }

    private static TestPlan route(TestTrackable unit, TestNode... nodes) {
        TestPlan plan = route(nodes);
        plan.setTrackable(unit);
        return plan;
    }

    @Test
    void demandCapacityIsJudgedWithTheUnitTheRouteHoldsAndWithTheLargestUnitWithoutOne() {
        TestTrackable small = new TestTrackable("S", 10);
        TestTrackable large = new TestTrackable("L", 15);
        ConstraintModel model = new ConstraintModel().withDemandCapacity(List.of(small, large));
        // load 4 + 7 = 11
        assertThat(model.isFeasible(route(small, O, A, B, D))).isFalse();
        assertThat(model.firstViolation(route(small, O, A, B, D))).isEqualTo("capacity 11 > 10");
        assertThat(model.isFeasible(route(large, O, A, B, D))).isTrue();
        assertThat(model.isFeasible(route(O, A, B, D))).as("no unit: the largest, 15").isTrue();
        assertThat(model.isFeasible(route(O, A, B, C, D))).as("13 <= 15").isTrue();
        assertThat(model.fitsUnit(route(O, A, B, D), small)).isFalse();
        assertThat(model.fitsUnit(route(O, A, B, D), large)).isTrue();
    }

    @Test
    void distanceSumsTheDirectedEdgesOfOpenAndClosedRoutes() {
        ConstraintModel model = new ConstraintModel().withMaxDistance(60);
        assertThat(model.distance(route(O, A, B, C).getNodes())).isEqualTo(30);
        assertThat(model.distance(route(O, A, B, C, D).getNodes())).isEqualTo(60);
        assertThat(model.distance(route(O, B, A, C, D).getNodes())).isEqualTo(20 + 10 + 20 + 30);
        assertThat(model.isFeasible(route(O, A, B, C, D))).isTrue();
        assertThat(model.firstViolation(route(O, B, A, C, D))).isEqualTo("distance 80 > 60");
    }

    @Test
    void durationAddsTheServiceTimeOfEveryCustomerToTheTravelTime() {
        ConstraintModel model = new ConstraintModel().withServiceTimes(Map.of("A", 5L, "B", 7L, "C", 11L))
                .withMaxDuration(80);
        // travel 60 + service 23
        assertThat(model.duration(route(O, A, B, C, D).getNodes())).isEqualTo(83);
        assertThat(model.firstViolation(route(O, A, B, C, D))).isEqualTo("duration 83 > 80");
        // travel 40 + service 12
        assertThat(model.isFeasible(route(O, A, B, D))).isTrue();
        assertThat(model.duration(route(O, A, B).getNodes())).as("open: no way back").isEqualTo(20 + 12);
    }

    @Test
    void timeWindowsWaitWhenEarlyRefuseALateArrivalAndDependOnTheOrder() {
        ConstraintModel model = new ConstraintModel()
                .withServiceTimes(Map.of("A", 5L, "B", 5L, "C", 5L))
                .withTimeWindows(Map.of("A", new long[] {50, 100}, "B", new long[] {0, 25}))
                .withHorizon(200);
        // O -> B at 20 (start 20, leave 25) -> A at 35, wait until 50, leave 55 -> C at 75, leave 80 -> D at 110
        ConstraintModel.Schedule schedule = model.schedule(route(O, B, A, C, D).getNodes());
        assertThat(schedule.starts()).containsExactly(20L, 50L, 75L);
        assertThat(schedule.end()).isEqualTo(110);
        assertThat(schedule.violation()).isNull();
        // O -> A at 10, wait until 50, leave 55 -> B at 65 > 25
        assertThat(model.firstViolation(route(O, A, B, C, D))).isEqualTo("time.window B arrival 65 > 25");
        // the same three customers, reversed segment: the window rule is order-dependent
        assertThat(model.isFeasible(route(O, B, C, A, D))).isTrue();
        assertThat(model.isFeasible(route(O, C, B, A, D))).isFalse();
    }

    @Test
    void theHorizonBoundsTheReturnOfAClosedRouteAndTheLastServiceOfAnOpenOne() {
        ConstraintModel model = new ConstraintModel().withServiceTimes(Map.of("C", 10L)).withHorizon(60);
        // closed: C at 30, leave 40, D at 70
        assertThat(model.firstViolation(route(O, C, D))).isEqualTo("horizon 70 > 60");
        // open: C at 30, leave 40
        assertThat(model.isFeasible(route(O, C))).isTrue();
        assertThat(model.schedule(route(O, C).getNodes()).end()).isEqualTo(40);
    }

    @Test
    void aUnitDrivesOnlyRoutesFromItsDepotAndARouteReturnsToItsOwnDepot() {
        TestNode o2 = TestNode.origin("O2", 100, 0);
        TestNode d2 = TestNode.destination("D2", 100, 0);
        TestTrackable first = new TestTrackable("U1", 10);
        TestTrackable second = new TestTrackable("U2", 10);
        ConstraintModel model = new ConstraintModel().withDepots(Map.of("U1", "O", "U2", "O2"),
                Map.of("O", "D", "O2", "D2"));
        assertThat(model.isFeasible(route(first, O, A, D))).isTrue();
        assertThat(model.firstViolation(route(second, O, A, D))).startsWith("depot unit U2#0 of O2");
        assertThat(model.firstViolation(route(first, O, A, d2))).isEqualTo("depot route from O(0,0) returns to "
                + "D2(100,0)");
        assertThat(model.isFeasible(route(second, o2, A, d2))).isTrue();
        assertThat(model.violations(route(second, O, A, d2))).hasSize(2);
    }

    @Test
    void anExplicitTravelMatrixIsDirected() {
        ConstraintModel model = new ConstraintModel()
                .withTravel((from, to) -> from.getY() < to.getY() ? 3L * (to.getY() - from.getY())
                        : from.getY() - to.getY())
                .withMaxDistance(100);
        // uphill costs three times as much as downhill
        assertThat(model.distance(route(O, A, B, C, D).getNodes())).isEqualTo(90 + 30);
        assertThat(model.distance(route(O, C, B, A, D).getNodes())).isEqualTo(90 + 30);
        assertThat(model.distance(route(O, A, B, C).getNodes())).isEqualTo(90);
        assertThat(model.distance(route(O, C).getNodes())).isEqualTo(90);
        assertThat(model.isFeasible(route(O, A, B, C, D))).isFalse();
    }

    @Test
    void theCheckerAndTheAssignmentDelegateToTheModel() {
        TestTrackable small = new TestTrackable("S", 10);
        TestTrackable large = new TestTrackable("L", 15);
        ConstraintModel model = new ConstraintModel().withDemandCapacity(List.of(small, large)).withMaxDistance(40);
        ConstraintChecker<TestPlan> checker = ConstraintChecker.forPlans(model);
        assertThat(checker.getResult(route(small, O, A, B, D)).getCause()).isEqualTo("capacity 11 > 10");
        assertThat(checker.getResult(route(large, O, A, B, D)).isFeasible()).isTrue();
        assertThat(checker.calls()).isEqualTo(2);

        ConstraintAssignment<TestPlan> unitRules = ConstraintAssignment.forPlans(List.of(small, large), model,
                ConstraintAssignment.Scope.UNIT);
        ConstraintAssignment<TestPlan> allRules = ConstraintAssignment.forPlans(List.of(small, large), model,
                ConstraintAssignment.Scope.ROUTE);
        // load 11 needs L; [O, A, B, C, D] is 60 long, over the distance limit
        List<TestPlan> plans = new ArrayList<>(List.of(route(O, A, B, D)));
        assertThat(unitRules.assign(plans)).isTrue();
        assertThat(plans.getFirst().getTrackable().getCode()).as("the smallest unit that fits").isEqualTo("L");
        assertThat(unitRules.assign(new ArrayList<>(List.of(route(O, A, B, C, D))))).isTrue();
        assertThat(allRules.assign(new ArrayList<>(List.of(route(O, A, B, C, D))))).isFalse();
        assertThat(allRules.assign(new ArrayList<>(List.of(route(O, A, B, D))))).isTrue();
    }

}
