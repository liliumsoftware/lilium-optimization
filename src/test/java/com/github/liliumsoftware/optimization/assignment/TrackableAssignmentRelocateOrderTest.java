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

import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that the relocate repair pass of {@link TrackableAssignment} decides a pair of plans the same way whichever of
 * the two comes first in the list: it hands a unit over from the plan that holds one to the plan that has none, and
 * the donor must find a free replacement. It used to probe on the copies it had just changed, so a failed hand-over in
 * one order turned into a direct grant of a free unit, which the other order never tried.
 */
class TrackableAssignmentRelocateOrderTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private TestPlan plan(String code, int customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        for (int i = 0; i < customers; i++) {
            nodes.add(TestNode.customer(code + "-c" + i, 10 * (i + 1), 0, 1));
        }
        return new TestPlan(code, nodes);
    }

    private static List<String> units(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getCode() + "=" + p.getTrackable()).sorted().toList();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHandOverTheDonorCannotReplaceIsRefusedInEitherOrder(boolean unassignedFirst) {
        // big (3 customers) holds X (capacity 3); small (1 customer) has no unit; Y (capacity 1) is free. Handing X to
        // small leaves big with Y only, which is too small: there is no hand-over, and the pass does not grant the
        // free unit directly (the greedy step before it is the one that offers free units).
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3), new TestTrackable("Y", 1)));
        TestPlan big = plan("big", 3);
        big.setTrackable(assignment.getTrackables().get(0));
        TestPlan small = plan("small", 1);
        List<TestPlan> plans = new ArrayList<>(unassignedFirst ? List.of(small, big) : List.of(big, small));

        boolean allAssigned = assignment.repairRelocate(plans, new ArrayList<>(assignment.getTrackables()));

        assertThat(allAssigned).isFalse();
        assertThat(units(plans)).containsExactly("big=X#0", "small=null");
        assertThat(plans).as("a refused probe leaves the list as it was").containsExactly(
                unassignedFirst ? small : big, unassignedFirst ? big : small);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aHandOverTheDonorCanReplaceIsMadeInEitherOrder(boolean unassignedFirst) {
        // small (1 customer) holds X (capacity 3); big (3 customers) has no unit; Y (capacity 1) is free and too small
        // for big. small hands X over and takes Y.
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 3), new TestTrackable("Y", 1)));
        TestPlan small = plan("small", 1);
        small.setTrackable(assignment.getTrackables().get(0));
        TestPlan big = plan("big", 3);
        List<TestPlan> plans = new ArrayList<>(unassignedFirst ? List.of(big, small) : List.of(small, big));

        boolean allAssigned = assignment.repairRelocate(plans, new ArrayList<>(assignment.getTrackables()));

        assertThat(allAssigned).isTrue();
        assertThat(units(plans)).containsExactly("big=X#0", "small=Y#0");
        assertThat(plans).extracting(TestPlan::getCode).containsExactly(unassignedFirst ? "big" : "small",
                unassignedFirst ? "small" : "big");
    }

}
