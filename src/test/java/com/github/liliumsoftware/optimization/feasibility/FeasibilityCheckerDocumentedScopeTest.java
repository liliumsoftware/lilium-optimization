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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.DemandFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins a <strong>documented design fact</strong>, not a wish: which inter-route moves consult the
 * {@link FeasibilityChecker}. The splice moves (exchange and relocate under {@link ExchangeRelocateType#SIMPLE} and
 * {@link ExchangeRelocateType#TWO_OPT}) and the merge build their candidate themselves and are gated by the resource
 * assignment and the cost comparison only; they hold no checker and never ask one. Only
 * {@link ExchangeRelocateType#INSERTION} goes through the insertion algorithm, which asks its checker for every
 * placement. A domain rule that must hold after these moves therefore belongs in the {@code TrackableAssignment}
 * hooks (or the consumer picks {@code INSERTION}).
 *
 * <p>Every test here shows a move that the checker would veto and that is accepted nevertheless. If one of them starts
 * failing because the move is now refused, the behaviour has changed on purpose or by accident: update the
 * {@link FeasibilityChecker} Javadoc and the README together with this class.
 */
class FeasibilityCheckerDocumentedScopeTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static TestAssignment fleet(int seats) {
        return new TestAssignment(List.of(new TestTrackable("T1", seats), new TestTrackable("T2", seats)));
    }

    private static List<TestPlan> assigned(TestAssignment assignment, TestPlan... plans) {
        List<TestPlan> list = new ArrayList<>(List.of(plans));
        assertThat(assignment.assign(list)).isTrue();
        return list;
    }

    private static long infeasiblePlans(FeasibilityChecker<TestPlan> checker, List<TestPlan> plans) {
        return plans.stream().filter(plan -> !checker.getResult(plan).isFeasible()).count();
    }

    // ---------------------------------------------------------------- relocate

    @ParameterizedTest
    @EnumSource(value = ExchangeRelocateType.class, names = {"SIMPLE", "TWO_OPT"})
    void documentedBehaviourSpliceRelocateNeverAsksTheFeasibilityChecker(ExchangeRelocateType type) {
        // A (0,10), B (0,20), D (0,30) up the y axis, C (100,0) on the x axis. The domain rule "at most two customers
        // per route" lives in the checker; the vehicles could carry ten.
        // P1 [O, A, B] = 20, P2 [O, C, D] = 100 + 130 = 230: 250 before.
        // Scanning P1 against P2, the first improving candidate is D in front of A: P1 [O, D, A, B] = 30 + 20 + 10
        // = 60, P2 [O, C] = 100, 160 in total (before it: A in front of C 270, C in front of A 250, A in front of D
        // 250). Nothing improves on 160 afterwards. P1 now serves three customers, which the checker rejects.
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 100, 0);
        TestNode d = TestNode.customer("D", 0, 30);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, c, d));
        AskCountingChecker checker = new AskCountingChecker(new MaxCustomersFeasibilityChecker(2));
        TestAssignment assignment = fleet(10);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a, b)),
                new TestPlan("P2", List.of(ORIGIN, c, d)));

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                new TestInsertion(calculation, checker, false), type, 10, 1).apply(plans);

        assertThat(checker.asked).as("the checker was never consulted").isZero();
        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(ORIGIN, d, a, b),
                List.of(ORIGIN, c));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(160);
        assertThat(infeasiblePlans(checker.delegate, result)).as("plans the checker rejects").isEqualTo(1);
    }

    @Test
    void documentedBehaviourInsertionRelocateRespectsTheFeasibilityChecker() {
        // The same instance: every relocation would create a three-customer plan, so insertion places nothing and the
        // plans stay as they are (250).
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 100, 0);
        TestNode d = TestNode.customer("D", 0, 30);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, c, d));
        AskCountingChecker checker = new AskCountingChecker(new MaxCustomersFeasibilityChecker(2));
        TestAssignment assignment = fleet(10);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a, b)),
                new TestPlan("P2", List.of(ORIGIN, c, d)));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                new TestInsertion(calculation, checker, false), ExchangeRelocateType.INSERTION, 10, 1).apply(plans);

        assertThat(checker.asked).as("the checker judged the placements").isPositive();
        assertThat(result).isEqualTo(snapshot);
        assertThat(infeasiblePlans(checker.delegate, result)).isZero();
    }

    // ---------------------------------------------------------------- exchange

    @ParameterizedTest
    @EnumSource(value = ExchangeRelocateType.class, names = {"SIMPLE", "TWO_OPT"})
    void documentedBehaviourSpliceExchangeNeverAsksTheFeasibilityChecker(ExchangeRelocateType type) {
        // A (0,10) and Y (0,20) weigh 3 each, X (100,0) and B (100,10) weigh 1 each; the checker allows a load of 5,
        // the vehicles carry any two customers.
        // P1 [O, A, X] = 10 + 110 = 120 (load 4), P2 [O, Y, B] = 20 + 110 = 130 (load 4): 250 before.
        // A against Y changes nothing (140 + 110 = 250); A against B gives P1 [O, B, X] = 110 + 10 = 120 and
        // P2 [O, Y, A] = 20 + 10 = 30, 150 in total, and is accepted although P2 now carries 6. No swap improves on
        // 150.
        TestNode a = TestNode.customer("A", 0, 10, 3);
        TestNode x = TestNode.customer("X", 100, 0, 1);
        TestNode y = TestNode.customer("Y", 0, 20, 3);
        TestNode b = TestNode.customer("B", 100, 10, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, x, y, b));
        AskCountingChecker checker = new AskCountingChecker(new DemandFeasibilityChecker(5));
        TestAssignment assignment = fleet(10);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a, x)),
                new TestPlan("P2", List.of(ORIGIN, y, b)));

        List<TestPlan> result = new TestExchange(calculation, assignment, new NoOpLocalSearch(),
                new TestInsertion(calculation, checker, false), type, 10, 1, false).apply(plans);

        assertThat(checker.asked).as("the checker was never consulted").isZero();
        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(ORIGIN, b, x),
                List.of(ORIGIN, y, a));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(150);
        assertThat(result).extracting(DemandFeasibilityChecker::load).containsExactly(2L, 6L);
        assertThat(infeasiblePlans(checker.delegate, result)).as("plans the checker rejects").isEqualTo(1);
    }

    @Test
    void documentedBehaviourInsertionExchangeRespectsTheFeasibilityChecker() {
        // The same instance: the only swaps the load limit allows are A against Y and X against B, neither of which
        // lowers the cost (250 both), so the plans stay as they are.
        TestNode a = TestNode.customer("A", 0, 10, 3);
        TestNode x = TestNode.customer("X", 100, 0, 1);
        TestNode y = TestNode.customer("Y", 0, 20, 3);
        TestNode b = TestNode.customer("B", 100, 10, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, x, y, b));
        AskCountingChecker checker = new AskCountingChecker(new DemandFeasibilityChecker(5));
        TestAssignment assignment = fleet(10);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a, x)),
                new TestPlan("P2", List.of(ORIGIN, y, b)));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = new TestExchange(calculation, assignment, new NoOpLocalSearch(),
                new TestInsertion(calculation, checker, false), ExchangeRelocateType.INSERTION, 10, 1, false)
                .apply(plans);

        assertThat(checker.asked).as("the checker judged the placements").isPositive();
        assertThat(result).isEqualTo(snapshot);
        assertThat(infeasiblePlans(checker.delegate, result)).isZero();
    }

    // ---------------------------------------------------------------- merge

    @Test
    void documentedBehaviourMergeHasNoFeasibilityCheckerAndOnlyTheAssignmentGatesIt() {
        // P1 [O, A, B] = 20 and P2 [O, D] = 30: merged [O, A, B, D] = 30 < 50. A merge takes a cost calculation, an
        // assignment and a local search; there is no checker to hand it. With ten-seat vehicles the three-customer
        // route is created, which a "two customers per route" checker would reject; the very same rule expressed as
        // vehicle capacity (two seats, enforced by the assignment hook) refuses the merge.
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode d = TestNode.customer("D", 0, 30);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, d));
        MaxCustomersFeasibilityChecker rule = new MaxCustomersFeasibilityChecker(2);

        TestAssignment roomy = fleet(10);
        List<TestPlan> merged = new TestMerge(calculation, roomy, new NoOpLocalSearch()).apply(assigned(roomy,
                new TestPlan("P1", List.of(ORIGIN, a, b)), new TestPlan("P2", List.of(ORIGIN, d))));

        assertThat(merged).extracting(TestPlan::getNodes).containsExactly(List.of(ORIGIN, a, b, d));
        assertThat(infeasiblePlans(rule, merged)).as("plans the checker would reject").isEqualTo(1);

        TestAssignment tight = fleet(2);
        List<TestPlan> plans = assigned(tight, new TestPlan("P1", List.of(ORIGIN, a, b)),
                new TestPlan("P2", List.of(ORIGIN, d)));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        assertThat(new TestMerge(calculation, tight, new NoOpLocalSearch()).apply(plans)).isEqualTo(snapshot);
    }

    @ParameterizedTest
    @EnumSource(value = ExchangeRelocateType.class, names = {"SIMPLE", "TWO_OPT"})
    void documentedBehaviourTheResourceAssignmentIsWhatGatesASpliceRelocate(ExchangeRelocateType type) {
        // The relocate instance again, with the rule moved from the checker into the fleet: two-seat vehicles. Every
        // relocation would need a three-seat vehicle, so the assignment refuses each candidate and nothing moves.
        TestNode a = TestNode.customer("A", 0, 10);
        TestNode b = TestNode.customer("B", 0, 20);
        TestNode c = TestNode.customer("C", 100, 0);
        TestNode d = TestNode.customer("D", 0, 30);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, c, d));
        AskCountingChecker checker = new AskCountingChecker(new MaxCustomersFeasibilityChecker(2));
        TestAssignment assignment = fleet(2);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a, b)),
                new TestPlan("P2", List.of(ORIGIN, c, d)));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                new TestInsertion(calculation, checker, false), type, 10, 1).apply(plans);

        assertThat(result).isEqualTo(snapshot);
        assertThat(checker.asked).isZero();
    }

    /**
     * Delegates to a real rule and counts how often it is asked.
     */
    private static final class AskCountingChecker implements FeasibilityChecker<TestPlan> {

        private final FeasibilityChecker<TestPlan> delegate;
        private int asked;

        private AskCountingChecker(FeasibilityChecker<TestPlan> delegate) {
            this.delegate = delegate;
        }

        @Override
        public FeasibilityResult getResult(TestPlan plan) {
            asked++;
            return delegate.getResult(plan);
        }

        @Override
        public String getMessage(String key, Object... params) {
            return delegate.getMessage(key, params);
        }
    }

}
