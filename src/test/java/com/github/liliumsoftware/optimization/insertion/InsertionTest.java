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

package com.github.liliumsoftware.optimization.insertion;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestInsertionCandidate;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins cheapest/regret insertion: delta-cost correctness, the cannot-insert sentinel, and feasibility gating.
 */
class InsertionTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private MatrixCostCalculation calc(List<TestNode> nodes) {
        MatrixCostCalculation calc = new MatrixCostCalculation();
        calc.initializeCostMatrix(nodes);
        return calc;
    }

    @Test
    void cheapestInsertionPicksMinimalDeltaPosition() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 30);
        TestNode mid = TestNode.customer("M", 0, 20);   // best placed between A and B
        MatrixCostCalculation calc = calc(List.of(origin, a, b, mid));

        TestPlan plan = new TestPlan("p", new ArrayList<>(List.of(origin, a, b)));
        calc.calculateCost(plan);
        TestInsertion insertion = new TestInsertion(calc, new AlwaysFeasibleChecker(), false);

        TestInsertionCandidate candidate = insertion.getBestInsertionCandidate(List.of(plan), mid);
        assertThat(candidate).isNotNull();
        // O->A->M->B: inserting M between A(10) and B(30) adds |10-20|+|20-30|-|10-30| = 10+10-20 = 0.
        assertThat(candidate.getDeltaCost()).isZero();
        assertThat(Objects.requireNonNull(candidate.getCandidatePlan(), "no slot found").getNodes())
                .containsExactly(origin, a, mid, b);
    }

    @Test
    void deltaCostEqualsCandidateMinusOriginalCost() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 30);
        TestNode far = TestNode.customer("F", 0, 100);
        MatrixCostCalculation calc = calc(List.of(origin, a, b, far));

        TestPlan plan = new TestPlan("p", new ArrayList<>(List.of(origin, a, b)));
        long originalCost = calc.calculateCost(plan);
        TestInsertion insertion = new TestInsertion(calc, new AlwaysFeasibleChecker(), false);

        TestInsertionCandidate candidate = insertion.getBestInsertionCandidate(List.of(plan), far);
        assertThat(candidate.getDeltaCost())
                .isEqualTo(Objects.requireNonNull(candidate.getCandidatePlan()).getCost() - originalCost);
        // O-A-B costs 30. F(0,100) in front of A: 100 + 90 + 20 = 210 (+180); between A and B: 10 + 90 + 70 = 170
        // (+140); behind B: 30 + 70 = 100 (+70). The cheapest slot is the last one.
        assertThat(originalCost).isEqualTo(30);
        assertThat(candidate.getDeltaCost()).isEqualTo(70);
        assertThat(candidate.getCandidatePlan().getNodes()).containsExactly(origin, a, b, far);
    }

    @Test
    void insertIntoEmptyPlanListReturnsNothing() {
        MatrixCostCalculation calc = calc(List.of(origin, TestNode.customer("A", 1, 1)));
        TestInsertion insertion = new TestInsertion(calc, new AlwaysFeasibleChecker(), false);
        assertThat(insertion.insert(new ArrayList<>(), List.of(TestNode.customer("A", 1, 1)))).isEmpty();
    }

    @Test
    void infeasiblePlanYieldsNoInsertionCandidate() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        MatrixCostCalculation calc = calc(List.of(origin, a, b));
        TestPlan plan = new TestPlan("p", new ArrayList<>(List.of(origin, a)));
        calc.calculateCost(plan);
        // Plan already holds its max of 1 customer, so nothing else may be inserted.
        TestInsertion insertion = new TestInsertion(calc, new MaxCustomersFeasibilityChecker(1), false);
        assertThat(insertion.getBestInsertionCandidate(List.of(plan), b)).isNull();
    }

    @Test
    void insertAllReturnsEveryInsertedNode() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 0, 30);
        MatrixCostCalculation calc = calc(List.of(origin, a, b, c));
        TestPlan plan = new TestPlan("p", new ArrayList<>(List.of(origin, a)));
        calc.calculateCost(plan);
        List<TestPlan> plans = new ArrayList<>(List.of(plan));
        TestInsertion insertion = new TestInsertion(calc, new AlwaysFeasibleChecker(), false);

        List<TestNode> inserted = insertion.insert(plans, List.of(b, c));
        // Cheapest mode places the batch in its own order. B behind A adds 10 (in front of A: 20 + 10 − 10 = 20);
        // C behind B adds 10 (between A and B 20, in front of A 40).
        assertThat(inserted).containsExactly(b, c);
        assertThat(plans.getFirst().getNodes()).containsExactly(origin, a, b, c);
    }

    @Test
    void regretAndCheapestBothInsertAllFeasibleNodes() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 5, 5);
        TestNode c = TestNode.customer("C", 20, 2);
        MatrixCostCalculation calc = calc(List.of(origin, a, b, c));

        for (boolean regret : new boolean[] {false, true}) {
            TestPlan plan = new TestPlan("p", new ArrayList<>(List.of(origin, a)));
            calc.calculateCost(plan);
            List<TestPlan> plans = new ArrayList<>(List.of(plan));
            List<TestNode> inserted = new TestInsertion(calc, new AlwaysFeasibleChecker(), regret)
                    .insert(plans, List.of(b, c));
            // B(5,5) into O-A(0,10): in front of A 10 + 10 − 10 = 10, behind A 10: a tie, the earlier slot wins, O-B-A.
            // C(20,2) then: in front of B 22 + 18 − 10 = 30, between B and A 18 + 28 − 10 = 36, behind A 28: O-B-A-C.
            // With a single plan every regret is 0 and the cheaper insertion goes first: B (10) before C (28 behind
            // A in the original plan), so both policies place B, then C.
            assertThat(inserted).as("regret=%s", regret).containsExactly(b, c);
            assertThat(plans.getFirst().getNodes()).as("regret=%s", regret).containsExactly(origin, b, a, c);
        }
    }

    @Test
    void cannotInsertSentinelHasMonthDeltaAndNullCandidate() {
        TestNode a = TestNode.customer("A", 0, 10);
        TestPlan plan = new TestPlan("p", List.of(origin, a));
        InsertionCandidate<TestPlan, TestNode> sentinel = new TestInsertionCandidate(plan, a);
        assertThat(sentinel.getCandidatePlan()).isNull();
        assertThat(sentinel.getDeltaCost()).isEqualTo(2592000000L);
    }

}
