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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.SpeedAwareAssignment;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code isCostIndependentOfResources()}: when a consumer declares that a plan costs the same whichever resource
 * serves it, a candidate move is compared <em>before</em> the fleet is re-assigned, and a candidate that is not
 * cheaper is dropped without an assignment. Two things are pinned here:
 * <ul>
 *   <li>with a resource-independent cost the search accepts exactly the same moves either way (identical plans and
 *       units), while the resource assignment is asked far less often;</li>
 *   <li>with a resource-dependent cost the short cut is wrong, which is why the default stays "assign first": a move
 *       that only pays off once the units have been re-dealt is refused by the cost-first order.</li>
 * </ul>
 */
class ExchangeRelocateCostFirstTest {

    private static final int SEEDS = 4;

    // ---------------------------------------------------------------- same result, fewer assignments

    private static void assertSameSolution(List<TestPlan> actual, List<TestPlan> expected, Instance instance,
            long seed) {
        // TestPlan equality covers the code, the zone, the node sequence and the assigned unit.
        assertThat(actual).as("seed %d: cost-first result", seed).isEqualTo(expected);
        PlanInvariants.assertValidSolution(actual, instance.problem.origin(), null, instance.problem.customers());
        PlanInvariants.assertEveryPlanHasTrackable(actual);
    }

    private static void assertFarFewerAssignments(Tally costFirst, Tally assignFirst) {
        // Not vacuous: the searches did accept moves, and the same number of them either way.
        assertThat(assignFirst.improved).as("seeds on which the search improved the plans").isGreaterThan(SEEDS / 2);
        assertThat(costFirst.improved).isEqualTo(assignFirst.improved);
        // Assign-first re-assigns the fleet for every candidate it builds; cost-first only for the candidates that
        // are cheaper before the assignment, a small minority. Measured over the four seeds, as assign(otherPlans,
        // plans) calls / domain hook calls, assign-first against cost-first:
        //   exchange SIMPLE and TWO_OPT 2453 / 36705 against 47 / 687, INSERTION 2349 / 33990 against 45 / 668;
        //   relocate SIMPLE and TWO_OPT 3039 / 33836 against 65 / 760, INSERTION 598 / 6083 against 69 / 645.
        // The weakest ratio is 8.7, so a factor of five keeps the assertion clear of fixture noise.
        assertThat(costFirst.assignments * 5).as("assign(otherPlans, plans) calls: cost-first %d, assign-first %d",
                costFirst.assignments, assignFirst.assignments).isLessThan(assignFirst.assignments);
        assertThat(costFirst.hookCalls * 5).as("assign hook calls: cost-first %d, assign-first %d",
                costFirst.hookCalls, assignFirst.hookCalls).isLessThan(assignFirst.hookCalls);
    }

    private static TestExchange exchange(Instance instance, CountingAssignment assignment, ExchangeRelocateType type) {
        return new TestExchange(instance.calculation, assignment, new RecostingLocalSearch(instance.calculation),
                new TestInsertion(instance.calculation, new AlwaysFeasibleChecker(), false), type,
                instance.problem.customers().size(), 2, true);
    }

    private static TestRelocate relocate(Instance instance, CountingAssignment assignment, ExchangeRelocateType type) {
        return new TestRelocate(instance.calculation, assignment, new RecostingLocalSearch(instance.calculation),
                new TestInsertion(instance.calculation, new AlwaysFeasibleChecker(), false), type,
                instance.problem.customers().size(), 2);
    }

    // ---------------------------------------------------------------- why the default assigns first

    /**
     * Ten to twelve customers dealt out at random to plans of at most four, with a mixed fleet (units of four and
     * of six seats, one spare of each), so that the assignment is a real constraint and not a formality.
     */
    private static Instance instance(long seed) {
        int customerCount = 10 + (int) (seed % 3);
        int planCount = (customerCount + 3) / 4 + 1;
        Problems.Problem problem = Problems.random(seed, customerCount, 1, 4, 200);
        List<TestTrackable> fleet = new ArrayList<>();
        for (int i = 0; i <= planCount / 2; i++) {
            fleet.add(new TestTrackable("S" + i, 4));
            fleet.add(new TestTrackable("L" + i, 6));
        }
        List<TestPlan> plans = InterRoutePlans.random(problem, seed, planCount, 4, new TestAssignment(fleet));
        return new Instance(problem, problem.calculation(), fleet, plans, PlanInvariants.referenceTotalCost(plans));
    }

    // ---------------------------------------------------------------- fixtures

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void costFirstExchangeAcceptsTheSameMovesWithFarFewerAssignments(ExchangeRelocateType type) {
        Tally assignFirst = new Tally();
        Tally costFirst = new Tally();
        for (long seed = 1; seed <= SEEDS; seed++) {
            Instance instance = instance(seed);
            CountingAssignment plain = new CountingAssignment(instance.fleet);
            CountingAssignment counted = new CountingAssignment(instance.fleet);

            List<TestPlan> expected = exchange(instance, plain, type).apply(instance.plans());
            List<TestPlan> actual = exchange(instance, counted, type).costFirst().apply(instance.plans());

            assertSameSolution(actual, expected, instance, seed);
            assignFirst.add(plain, PlanInvariants.referenceTotalCost(expected) < instance.before);
            costFirst.add(counted, PlanInvariants.referenceTotalCost(actual) < instance.before);
        }
        assertFarFewerAssignments(costFirst, assignFirst);
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void costFirstRelocateAcceptsTheSameMovesWithFarFewerAssignments(ExchangeRelocateType type) {
        Tally assignFirst = new Tally();
        Tally costFirst = new Tally();
        for (long seed = 1; seed <= SEEDS; seed++) {
            Instance instance = instance(seed);
            CountingAssignment plain = new CountingAssignment(instance.fleet);
            CountingAssignment counted = new CountingAssignment(instance.fleet);

            List<TestPlan> expected = relocate(instance, plain, type).apply(instance.plans());
            List<TestPlan> actual = relocate(instance, counted, type).costFirst().apply(instance.plans());

            assertSameSolution(actual, expected, instance, seed);
            assignFirst.add(plain, PlanInvariants.referenceTotalCost(expected) < instance.before);
            costFirst.add(counted, PlanInvariants.referenceTotalCost(actual) < instance.before);
        }
        assertFarFewerAssignments(costFirst, assignFirst);
    }

    @Test
    void withAResourceDependentCostOnlyAssignFirstFindsAMoveThatPaysOffThroughTheReassignment() {
        // SpeedAwareAssignment: a plan costs its length times the capacity of its vehicle, and a vehicle carries at
        // most "capacity" customers. Fleet: S (one customer, factor 1) and B (two customers, factor 2).
        // x (100,0) is the far customer, y (10,5) a small detour on the way to it, z (0,-8) sits next to the depot:
        //   O-y 15, y-x 95, O-x 100, O-z 8, y-z 23, z-x 108.
        //   PA [O, y, x] = 110 on B: 220;   PB [O, z] = 8 on S: 8;   228 before.
        // Moving y in front of z gives PA' [O, x] = 100 and PB' [O, y, z] = 38.
        //   Before the re-assignment the plans still hold their old units: 2 * 100 + 1 * 38 = 238 > 228, so the
        //   cost-first order drops the candidate.
        //   Re-assigned, the one-customer plan takes S and the other B: 1 * 100 + 2 * 38 = 176 < 228: the long haul
        //   to x now runs on the cheap vehicle, an improvement no cost comparison on the old units can see.
        // Cost first finds nothing else either: y behind z is 200 + 31 = 231 before the assignment; x behind z looks
        // cheaper at first (2 * 15 + 116 = 146) but is 15 + 2 * 116 = 247 once assigned; every other slot costs more,
        // and z cannot join PA, since no vehicle carries three customers.
        // From the improved plans nothing goes back: y in front of x is 220 + 8 = 228 again, z in front of x is
        // 2 * 116 + 15 = 247, and x cannot join PB.
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode x = TestNode.customer("x", 100, 0);
        TestNode y = TestNode.customer("y", 10, 5);
        TestNode z = TestNode.customer("z", 0, -8);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, x, y, z));
        List<TestTrackable> fleet = List.of(new TestTrackable("S", 1), new TestTrackable("B", 2));

        List<List<TestPlan>> results = new ArrayList<>();
        for (boolean costFirst : new boolean[] {false, true}) {
            SpeedAwareAssignment assignment = new SpeedAwareAssignment(fleet);
            List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("PA", List.of(origin, y, x)),
                    new TestPlan("PB", List.of(origin, z))));
            assertThat(assignment.assign(plans)).isTrue();
            assertThat(CostCalculation.totalCost(plans)).isEqualTo(228);
            TestRelocate relocate = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                    new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), ExchangeRelocateType.SIMPLE,
                    10, 1);

            results.add(costFirst ? relocate.costFirst().apply(plans) : relocate.apply(plans));
        }

        List<TestPlan> assignFirst = results.get(0);
        assertThat(CostCalculation.totalCost(assignFirst)).as("assign first (the default)").isEqualTo(176);
        assertThat(assignFirst).extracting(TestPlan::getNodes).containsExactly(List.of(origin, x),
                List.of(origin, y, z));
        assertThat(assignFirst).extracting(plan -> plan.getTrackable().getCode()).containsExactly("S", "B");
        List<TestPlan> costFirst = results.get(1);
        assertThat(CostCalculation.totalCost(costFirst)).as("cost first misses the move").isEqualTo(228);
        assertThat(costFirst).extracting(TestPlan::getNodes).containsExactly(List.of(origin, y, x),
                List.of(origin, z));
    }

    private record Instance(Problems.Problem problem, MatrixCostCalculation calculation, List<TestTrackable> fleet,
                            List<TestPlan> start, long before) {

        /**
         * A fresh mutable copy of the starting plans: both orders start from the same state.
         */
        List<TestPlan> plans() {
            return PlanInvariants.deepCopyMutable(start);
        }
    }

    /**
     * Sums the assignment work of one configuration over the seeds.
     */
    private static final class Tally {

        private long assignments;
        private long hookCalls;
        private int improved;

        private void add(CountingAssignment assignment, boolean improvedPlans) {
            assignments += assignment.assignments;
            hookCalls += assignment.hookCalls;
            improved += improvedPlans ? 1 : 0;
        }
    }

    /**
     * The capacity rule of {@link TestAssignment} (which is final), counting how often the search asks for a
     * re-assignment and how often that reaches the two domain hooks.
     */
    private static final class CountingAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private long assignments;
        private long hookCalls;

        private CountingAssignment(List<TestTrackable> trackables) {
            super(trackables);
        }

        @Override
        public boolean assign(List<TestPlan> otherPlans, List<TestPlan> plans) {
            assignments++;
            return super.assign(otherPlans, plans);
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            hookCalls++;
            return CapacityRules.assign(plan, trackable);
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
            hookCalls++;
            return CapacityRules.assign(plan, trackables);
        }

        @Override
        protected Comparator<TestTrackable> comparator(TestPlan plan) {
            return CapacityRules.comparator();
        }

        @Override
        protected TrackableCategory getCategory(TestTrackable trackable) {
            return CapacityRules.category(trackable);
        }
    }

}
