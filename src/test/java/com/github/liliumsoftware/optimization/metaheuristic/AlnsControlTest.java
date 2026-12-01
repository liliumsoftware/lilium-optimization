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

package com.github.liliumsoftware.optimization.metaheuristic;

import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CancelSpyLocalSearch;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.PARAMETERS;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.alns;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.chunked;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.problem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The signals of {@link AbstractAlnsAlgorithm} ({@code interrupt()} returns the best solution so far, {@code cancel()}
 * aborts, both forwarded to the repair operators and the local search), its constructor checks and the hooks that pin
 * customers and open routes.
 */
@Timeout(30)
class AlnsControlTest {

    // ---------------------------------------------------------------- signals

    @Test
    void anInterruptReturnsTheBestSolutionSoFar() {
        Problems.Problem problem = problem(2);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        final long before = PlanInvariants.referenceTotalCost(plans);
        TestAlns[] holder = new TestAlns[1];
        CountingInsertion repair = new CountingInsertion(calculation, 6, 40, () -> holder[0].interrupt());
        holder[0] = new TestAlns(calculation, assignment, new NoOpLocalSearch(), List.of(repair),
                PARAMETERS.withIterations(100_000, Integer.MAX_VALUE));

        List<TestPlan> result = holder[0].apply(plans);

        // the iteration in progress is completed, the next one does not start
        assertThat(repair.batches).as("iterations run").isEqualTo(40);
        assertThat(repair.interrupted).as("interrupt forwarded to the repair").isTrue();
        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(before);
    }

    @Test
    void anInterruptBeforeTheRunReturnsTheInput() {
        Problems.Problem problem = problem(2);
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        List<TestPlan> originals = List.copyOf(plans);
        TestAlns alns = alns(problem.calculation(), assignment, 6, null, PARAMETERS);

        alns.interrupt();

        assertThat(alns.apply(plans)).containsExactlyElementsOf(originals);
    }

    @Test
    void aCancelAbortsTheRunAndIsForwardedToTheRepair() {
        Problems.Problem problem = problem(2);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        final List<TestPlan> originals = List.copyOf(plans);
        TestAlns[] holder = new TestAlns[1];
        CountingInsertion repair = new CountingInsertion(calculation, 6, 20, () -> holder[0].cancel());
        holder[0] = new TestAlns(calculation, assignment, null, List.of(repair), PARAMETERS);

        assertThatThrownBy(() -> holder[0].apply(plans)).isInstanceOf(CancelException.class);
        assertThat(repair.cancelled).isTrue();
        assertThat(repair.batches).isEqualTo(20);
        assertThat(plans).containsExactlyElementsOf(originals);
    }

    @Test
    void aCancelTakesPrecedenceOverAnInterruptAndBothReachTheLocalSearch() {
        Problems.Problem problem = problem(2);
        TestAssignment assignment = problem.assignment();
        CancelSpyLocalSearch spy = new CancelSpyLocalSearch();
        TestAlns alns = alns(problem.calculation(), assignment, 6, spy, PARAMETERS);

        alns.interrupt();
        assertThat(spy.isInterrupted()).isTrue();
        alns.cancel();
        assertThat(spy.isCancelled()).isTrue();
        assertThatThrownBy(() -> alns.apply(chunked(problem, assignment, 5))).isInstanceOf(CancelException.class);
    }

    @Test
    void withoutALocalSearchTheSearchStillImproves() {
        Problems.Problem problem = problem(2);
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        final long before = PlanInvariants.referenceTotalCost(plans);
        TestAlns alns = alns(problem.calculation(), assignment, 6, null, PARAMETERS.withIterations(50,
                Integer.MAX_VALUE));

        List<TestPlan> result = alns.apply(plans);

        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(before);
        alns.cancel();
        assertThatThrownBy(() -> alns.apply(chunked(problem, assignment, 5))).isInstanceOf(CancelException.class);
    }

    // ---------------------------------------------------------------- construction

    @Test
    void theConstructorValidatesItsArguments() {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("T", 1)));
        TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);

        assertThatThrownBy(() -> new TestAlns(calculation, assignment, null, List.of(), PARAMETERS))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TestAlns(null, assignment, null, List.of(insertion), PARAMETERS))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestAlns(calculation, null, null, List.of(insertion), PARAMETERS))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestAlns(calculation, assignment, null, List.of(insertion), null))
                .isInstanceOf(NullPointerException.class);
        List<TestInsertion> withNull = new ArrayList<>();
        withNull.add(null);
        assertThatThrownBy(() -> new TestAlns(calculation, assignment, null, withNull, PARAMETERS))
                .isInstanceOf(NullPointerException.class);
    }

    // ---------------------------------------------------------------- hooks

    @Test
    void newRoutesAreOpenedOnlyThroughTheHook() {
        // Open routes from O(0,0): A1(0,100), A2(1,100), B1(0,-100), B2(1,-100). The best single route is
        // [O, A1, A2, B2, B1] = 100 + 1 + 200 + 1 = 302; one route per side costs 101 + 101 = 202, which needs a second
        // route.
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a1 = TestNode.customer("A1", 0, 100, 1);
        TestNode a2 = TestNode.customer("A2", 1, 100, 1);
        TestNode b1 = TestNode.customer("B1", 0, -100, 1);
        TestNode b2 = TestNode.customer("B2", 1, -100, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, a1, a2, b1, b2));
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("T1", 4),
                new TestTrackable("T2", 4)));
        List<TestPlan> start = new ArrayList<>(List.of(new TestPlan("p", List.of(origin, a1, a2, b1, b2))));
        assertThat(assignment.assign(start)).isTrue();
        AlnsParameters halves = PARAMETERS.withRemoval(0.5, 0.5, 30);

        List<TestPlan> closed = alns(calculation, assignment, 4, halves).apply(PlanInvariants.deepCopyMutable(start));
        List<TestPlan> opened = alns(calculation, assignment, 4, halves).opensRoutes(origin, null)
                .apply(PlanInvariants.deepCopyMutable(start));

        assertThat(closed).hasSize(1);
        assertThat(PlanInvariants.referenceTotalCost(closed)).as("[O, A1, A2, B2, B1]").isEqualTo(302);
        assertThat(opened).extracting(TestPlan::getCode).containsExactlyInAnyOrder("p", "alns-1");
        assertThat(PlanInvariants.referenceTotalCost(opened)).isEqualTo(202);
        PlanInvariants.assertValidSolution(opened, origin, null, List.of(a1, a2, b1, b2));
        PlanInvariants.assertEveryPlanHasTrackable(opened);
    }

    @Test
    void aNewPlanWithCustomersIsRejected() {
        Problems.Problem problem = problem(1);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        TestNode stray = problem.customers().getFirst();
        AbstractAlnsAlgorithm<TestPlan, TestNode> broken = new AbstractAlnsAlgorithm<>(calculation, assignment, null,
                List.of(new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(6), false)), PARAMETERS) {
            @Override
            protected TestPlan newPlan(List<TestPlan> plans) {
                return problem.plan("new", stray);
            }
        };

        assertThatThrownBy(() -> broken.apply(chunked(problem, assignment, 5)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("new");
    }

    @Test
    void pinnedCustomersStayInTheirRoutes() {
        Problems.Problem problem = problem(2);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> start = chunked(problem, assignment, 5);
        Map<String, String> routeOf = new HashMap<>();
        Set<String> pinned = new HashSet<>();
        for (TestPlan plan : start) {
            TestNode first = plan.getCustomers().getFirst();
            pinned.add(first.getCode());
            routeOf.put(first.getCode(), plan.getCode());
        }

        List<TestPlan> result = alns(calculation, assignment, 6, PARAMETERS.withIterations(50, Integer.MAX_VALUE))
                .pin(pinned)
                .apply(PlanInvariants.deepCopyMutable(start));

        for (String code : pinned) {
            assertThat(result).filteredOn(plan -> plan.getCustomers().stream().anyMatch(c -> c.getCode().equals(code)))
                    .extracting(TestPlan::getCode).as("route of %s", code).containsExactly(routeOf.get(code));
        }
        assertThat(PlanInvariants.referenceTotalCost(result))
                .isLessThan(PlanInvariants.referenceTotalCost(start));
    }

    /**
     * Cheapest insertion that counts its batches, runs an action at a given batch and records the signals it receives.
     */
    static final class CountingInsertion extends TestInsertion {

        private final int trigger;
        private final Runnable action;
        private int batches;
        private boolean cancelled;
        private boolean interrupted;

        CountingInsertion(MatrixCostCalculation calculation, int capacity, int trigger, Runnable action) {
            super(calculation, new MaxCustomersFeasibilityChecker(capacity), false);
            this.trigger = trigger;
            this.action = action;
        }

        @Override
        public List<TestNode> insert(List<TestPlan> plans, List<TestNode> customers, int... index) {
            if (++batches == trigger) {
                action.run();
            }
            return super.insert(plans, customers, index);
        }

        @Override
        public void cancel() {
            cancelled = true;
            super.cancel();
        }

        @Override
        public void interrupt() {
            interrupted = true;
            super.interrupt();
        }

    }

}
