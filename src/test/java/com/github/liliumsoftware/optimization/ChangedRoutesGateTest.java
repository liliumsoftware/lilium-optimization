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

package com.github.liliumsoftware.optimization;

import com.github.liliumsoftware.optimization.support.ExposedBaseAlgorithm;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code BaseAlgorithm#areChangedRoutesFeasible}, the shared step behind every template's route gate: which routes of
 * a candidate count as changed (new stops by code and order, or a different unit), how the candidate is matched to the
 * plans before the move when one plan was removed, and that the gate is asked about the changed routes only, stopping
 * at the first refusal.
 */
class ChangedRoutesGateTest {

    private static final TestNode O = TestNode.origin("O", 0, 0);
    private static final TestNode A = TestNode.customer("A", 0, 10);
    private static final TestNode B = TestNode.customer("B", 0, 20);
    private static final TestNode C = TestNode.customer("C", 0, 30);
    private static final TestTrackable T1 = new TestTrackable("T1", 5);
    private static final TestTrackable T2 = new TestTrackable("T2", 5);

    private static TestPlan plan(String code, TestTrackable unit, TestNode... customers) {
        List<TestNode> nodes = new ArrayList<>();
        nodes.add(O);
        nodes.addAll(List.of(customers));
        TestPlan plan = new TestPlan(code, nodes);
        plan.setTrackable(unit);
        return plan;
    }

    private static List<String> asked(List<TestPlan> before, List<TestPlan> after, int removedIndex) {
        List<String> asked = new ArrayList<>();
        assertThat(ExposedBaseAlgorithm.changedRoutesFeasible(before, after, removedIndex, plan -> {
            asked.add(plan.getCode());
            return true;
        })).isTrue();
        return asked;
    }

    @Test
    void identicalCopiesAreNotAskedAbout() {
        List<TestPlan> before = List.of(plan("P1", T1, A), plan("P2", T2, B));
        List<TestPlan> after = before.stream().map(TestPlan::copy).toList();

        assertThat(asked(before, after, -1)).isEmpty();
    }

    @Test
    void newStopsAnotherOrderOrAnotherUnitMakeARouteChanged() {
        List<TestPlan> before = List.of(plan("P1", T1, A, B), plan("P2", T2, C), plan("P3", null, A));
        List<TestPlan> after = List.of(plan("P1", T1, B, A), plan("P2", T1, C), plan("P3", null, A));

        assertThat(asked(before, after, -1)).containsExactly("P1", "P2");
    }

    @Test
    void theRouteAfterTheRemovedOneIsMatchedToItsOwnSource() {
        List<TestPlan> before = List.of(plan("P1", T1, A), plan("P2", T2, B), plan("P3", null, C));
        // P2 was emptied and removed; P1 grew, P3 is unchanged
        List<TestPlan> after = List.of(plan("P1", T1, A, B), plan("P3", null, C));

        assertThat(asked(before, after, 1)).containsExactly("P1");
    }

    @Test
    void theFirstRefusalStopsTheQuestions() {
        List<TestPlan> before = List.of(plan("P1", T1, A), plan("P2", T2, B));
        List<TestPlan> after = List.of(plan("P1", T1, A, C), plan("P2", T2, B, C));
        List<String> asked = new ArrayList<>();

        boolean feasible = ExposedBaseAlgorithm.changedRoutesFeasible(before, after, -1, plan -> {
            asked.add(plan.getCode());
            return false;
        });

        assertThat(feasible).isFalse();
        assertThat(asked).containsExactly("P1");
    }

    @Test
    void sizesThatDoNotMatchTheRemovedIndexAreRejected() {
        List<TestPlan> before = List.of(plan("P1", T1, A), plan("P2", T2, B));

        assertThatThrownBy(() -> ExposedBaseAlgorithm.changedRoutesFeasible(before, before, 0, plan -> true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExposedBaseAlgorithm.changedRoutesFeasible(before, before.subList(0, 1), -1,
                plan -> true)).isInstanceOf(IllegalArgumentException.class);
    }

}
