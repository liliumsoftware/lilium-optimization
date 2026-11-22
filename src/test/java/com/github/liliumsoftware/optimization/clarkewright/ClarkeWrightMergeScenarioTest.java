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

package com.github.liliumsoftware.optimization.clarkewright;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedClarkeWright;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedTwoOpt;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Merge-walk scenarios whose outcome is derived by hand: which of two equal savings is merged, what the order of the
 * customer list may and may not change, routes of different depots, the final assignment pass next to a fixed
 * previous plan, and the effect of running the local search between merges rather than once at the end.
 *
 * <p>Distances are Manhattan from {@code O(0,0)}. For open routes (no return depot, a fleet that does not return) the
 * saving of chaining {@code i} before {@code j} is {@code s(i, j) = c(O, j) − c(i, j)}: the start leg of {@code j} that
 * is no longer driven, minus the new edge.
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightMergeScenarioTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private static List<String> routes(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getNodes().stream().map(TestNode::getCode).collect(Collectors.joining("-")))
                .toList();
    }

    private static TestTrackable unit(String code, int capacity, int count, int index) {
        TestTrackable unit = new TestTrackable(code, capacity, count, false);
        unit.setIndex(index);
        return unit;
    }

    private MatrixCostCalculation calculation(List<TestNode> customers, TestNode... depots) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(customers);
        nodes.addAll(List.of(depots));
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    private TestClarkeWright open(MatrixCostCalculation calculation, TestTrackable... fleet) {
        return new TestClarkeWright(calculation, new TestAssignment(List.of(fleet)),
                new RecostingLocalSearch(calculation), null, OptimizationType.NO_RESTRICTION);
    }

    // ---------------------------------------------------------------- ties

    @Test
    void ofTwoEqualSavingsTheOneWithTheSmallerOriginCodeIsMergedFirst() {
        // Two pairs on two axes: s(A,B) = c(O,B) − c(A,B) = 20 − 10 = 10 and s(C,D) = 10 as well; the reverse
        // orientations save 0 and every pair across the axes saves less than nothing. One vehicle for two customers,
        // so exactly one pair can be merged and the tie decides which. The documented tie-break is the origin code
        // (A before C), not the order of the customer list, which names C and D first here.
        TestNode a = TestNode.customer("A", 10, 0, 1);
        TestNode b = TestNode.customer("B", 20, 0, 1);
        TestNode c = TestNode.customer("C", 0, 10, 1);
        TestNode d = TestNode.customer("D", 0, 20, 1);
        List<TestNode> customers = List.of(c, d, a, b);
        TestClarkeWright cw = open(calculation(customers), new TestTrackable("T", 2));

        assertThat(cw.savingsForPlans(origin, customers, cw.initialPlans(origin, customers), 1.0).subList(0, 2))
                .extracting(s -> s.origin().getCode() + s.destination().getCode() + "=" + s.value())
                .containsExactly("AB=10.0", "CD=10.0");
        assertThat(routes(cw.plan(origin, customers))).containsExactly("O-A-B");
    }

    @Test
    void savingsEqualInValueAndOriginAreTriedInTheOrderOfTheCustomerList() {
        // The last tie-break is not a property of the instance: A(5,5), B(5,0), C(0,5) with a return depot give
        // s(A,B) = s(A,C) = 10 (five units of the way out and back in common each), the same value and the same
        // origin. The destination listed first is tried first, so with one vehicle for two customers the order of the
        // customer list decides whether B or C rides with A; the other one is not served.
        TestNode depot = TestNode.destination("Z", 0, 0);
        TestNode a = TestNode.customer("A", 5, 5, 1);
        TestNode b = TestNode.customer("B", 5, 0, 1);
        TestNode c = TestNode.customer("C", 0, 5, 1);
        MatrixCostCalculation calculation = calculation(List.of(a, b, c), depot);

        List<TestPlan> listedBFirst = new TestClarkeWright(calculation, new TestAssignment(List.of(
                new TestTrackable("T", 2))), new RecostingLocalSearch(calculation), depot,
                OptimizationType.NO_RESTRICTION).plan(origin, List.of(a, b, c));
        List<TestPlan> listedCFirst = new TestClarkeWright(calculation, new TestAssignment(List.of(
                new TestTrackable("T", 2))), new RecostingLocalSearch(calculation), depot,
                OptimizationType.NO_RESTRICTION).plan(origin, List.of(a, c, b));

        assertThat(routes(listedBFirst)).containsExactly("O-A-B-Z");
        assertThat(routes(listedCFirst)).containsExactly("O-A-C-Z");
    }

    // ---------------------------------------------------------------- order of the customer list

    @Test
    void anyOrderOfTheCustomerListGivesAStructurallyValidSolution() {
        // Manhattan instances, open and closed, where savings tie all the time (every customer beyond i in both
        // coordinates saves the same with i), so the routes may legitimately depend on the order of the list. What
        // may not: the structure of the result.
        for (long seed = 1; seed <= 40; seed++) {
            Problems.Problem problem = seed % 2 == 0 ? Problems.random(seed, 9, 3, 4, 500)
                    : Problems.randomClosed(seed, 9, 3, 4, 500);
            MatrixCostCalculation calculation = problem.calculation();
            Random random = new Random(seed);
            for (int shuffle = 0; shuffle < 3; shuffle++) {
                List<TestNode> shuffled = new ArrayList<>(problem.customers());
                Collections.shuffle(shuffled, random);

                List<TestPlan> plans = new TestClarkeWright(calculation, problem.assignment(),
                        new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination(),
                        OptimizationType.NO_RESTRICTION).plan(problem.origin(), shuffled);

                PlanInvariants.assertValidSolution(plans, problem.origin(), problem.destination(),
                        PlanInvariants.customersOf(plans));
                PlanInvariants.assertEveryPlanHasTrackable(plans);
                PlanInvariants.assertNoEmptyPlans(plans);
                PlanInvariants.assertLibraryCostMatchesIndependentCost(plans, calculation::calculateCost);
                // three vehicles: at least one customer each, whatever the walk merged
                assertThat(PlanInvariants.customersOf(plans)).as("%s in the order %s", problem.name(), shuffled)
                        .isSubsetOf(problem.customers()).hasSizeGreaterThanOrEqualTo(3);
            }
        }
    }

    @Test
    void withoutFullTiesTheRoutesDoNotDependOnTheOrderOfTheCustomerList() {
        // Random asymmetric matrices with cells up to 100 000, where two savings practically never share both value
        // and origin (checked per instance from the oracle's cells). The savings order is then the same for every
        // order of the customer list, and with it every merge, so the set of routes is invariant; with one vehicle
        // size the assignment does not depend on the order of the plans either. Not invariant, and not asserted: the
        // order of the returned plans and the unit each route holds.
        TestNode depot = TestNode.destination("Z", 0, 0);
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            customers.add(TestNode.customer("C" + i, i, 0, 1));
        }
        List<TestNode> nodes = new ArrayList<>(List.of(origin, depot));
        nodes.addAll(customers);
        int compared = 0;
        for (long seed = 1; seed <= 40; seed++) {
            Random random = new Random(seed);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 100_000, false);
            if (hasSavingsEqualInValueAndOrigin(oracle, customers, depot)) {
                continue;
            }
            Set<List<String>> expectedRoutes = routeSet(plan(oracle, customers, depot));
            for (int shuffle = 0; shuffle < 3; shuffle++) {
                List<TestNode> shuffled = new ArrayList<>(customers);
                Collections.shuffle(shuffled, random);

                List<CachedCostPlan> plans = plan(oracle, shuffled, depot);

                assertThat(routeSet(plans)).as("seed %d in the order %s", seed, shuffled).isEqualTo(expectedRoutes);
                PlanInvariants.assertValidSolution(plans, origin, depot, customers);
                oracle.assertCachedCostsAreTruthful(plans);
            }
            compared++;
        }
        assertThat(compared).as("instances without full ties").isGreaterThan(30);
    }

    private List<CachedCostPlan> plan(MatrixOracle oracle, List<TestNode> customers, TestNode depot) {
        ExplicitMatrixCostCalculation calculation = oracle.calculation();
        return new CachedClarkeWright(calculation,
                new CachedAssignment(List.of(new TestTrackable("T", 4, 3, false))),
                new CachedTwoOpt(calculation, CachedFeasibility.always()), depot).plan(origin, customers);
    }

    private static Set<List<String>> routeSet(List<CachedCostPlan> plans) {
        return plans.stream().map(CachedCostPlan::route).collect(Collectors.toSet());
    }

    /**
     * Whether two savings {@code cost(i, Z) + cost(O, j) − cost(i, j)} with the same {@code i} are equal: the only
     * ties the customer order decides.
     */
    private boolean hasSavingsEqualInValueAndOrigin(MatrixOracle oracle, List<TestNode> customers, TestNode depot) {
        for (TestNode i : customers) {
            Set<Long> values = new HashSet<>();
            for (TestNode j : customers) {
                if (i != j && !values.add(oracle.edge(i, depot) + oracle.edge(origin, j) - oracle.edge(i, j))) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- routes of different depots

    @Test
    void aMergedRouteStartsWhereTheFirstRouteStartedAndEndsWhereTheSecondOneEnded() {
        // Both routes have both depot stops and all four depots differ, so keeping the wrong origin or the wrong
        // destination shows. (The existing shape test merges a route without a destination with one without an
        // origin, where there is only one candidate for each end.)
        TestNode startOne = TestNode.origin("S1", 0, 0);
        TestNode endOne = TestNode.destination("E1", 0, 5);
        TestNode startTwo = TestNode.origin("S2", 50, 0);
        TestNode endTwo = TestNode.destination("E2", 50, 5);
        TestNode c1 = TestNode.customer("c1", 10, 0, 1);
        TestNode c2 = TestNode.customer("c2", 40, 0, 1);
        MatrixCostCalculation calculation = calculation(List.of(c1, c2), startOne, endOne, startTwo, endTwo);
        TestClarkeWright cw = new TestClarkeWright(calculation, new TestAssignment(List.of(new TestTrackable("T", 9))),
                new NoOpLocalSearch(), null, OptimizationType.NO_RESTRICTION);

        List<TestPlan> oneThenTwo = cw.merge(new ArrayList<>(List.of(
                new TestPlan("one", List.of(startOne, c1, endOne)),
                new TestPlan("two", List.of(startTwo, c2, endTwo)))), new ArrayList<>(List.of(new Saving(c1, c2, 1))));
        List<TestPlan> twoThenOne = cw.merge(new ArrayList<>(List.of(
                new TestPlan("one", List.of(startOne, c1, endOne)),
                new TestPlan("two", List.of(startTwo, c2, endTwo)))), new ArrayList<>(List.of(new Saving(c2, c1, 1))));

        assertThat(routes(oneThenTwo)).containsExactly("S1-c1-c2-E2");
        assertThat(routes(twoThenOne)).containsExactly("S2-c2-c1-E1");
    }

    @Test
    void seedRoutesOfTwoDepotsAreChainedInTheOrientationTheirOwnDepotsMakeCheaper() {
        // All on the x axis: a(10) drives S1(0) -> a -> E1(-10), cost 10 + 20 = 30; b(20) drives S2(40) -> b ->
        // E2(30), cost 20 + 10 = 30. The savings use each route's own ends:
        //   s(a, b) = c(a, E1) + c(S2, b) − c(a, b) = 20 + 20 − 10 = 30  ->  S1-a-b-E2 = 10 + 10 + 10 = 30
        //   s(b, a) = c(b, E2) + c(S1, a) − c(b, a) = 10 + 10 − 10 = 10  ->  S2-b-a-E1 = 20 + 10 + 20 = 50
        // so a is chained before b, and the merged route keeps the origin of a's route and the destination of b's.
        TestNode startOne = TestNode.origin("S1", 0, 0);
        TestNode endOne = TestNode.destination("E1", -10, 0);
        TestNode startTwo = TestNode.origin("S2", 40, 0);
        TestNode endTwo = TestNode.destination("E2", 30, 0);
        TestNode a = TestNode.customer("a", 10, 0, 1);
        TestNode b = TestNode.customer("b", 20, 0, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(startOne, endOne, startTwo, endTwo, a, b));
        TwoDepotClarkeWright cw = new TwoDepotClarkeWright(calculation,
                Map.of("a", List.of(startOne, endOne), "b", List.of(startTwo, endTwo)));

        // listed b first: the orientation must come from the savings, not from the order or the codes
        List<TestPlan> plans = cw.plan(startOne, List.of(b, a));

        assertThat(routes(plans)).containsExactly("S1-a-b-E2");
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(30);
        PlanInvariants.assertNodeLayout(plans);
    }

    // ---------------------------------------------------------------- final assignment pass and a fixed previous plan

    @Test
    void aNewRouteNeverGetsTheUnitOfAFixedPreviousPlanInTheFinalPass() {
        // The previous plan serves three customers on T#0, more than a unit takes (two), so it cannot be re-assigned
        // and is fixed. The one new customer has nobody to merge with, so its seed route reaches the final assignment
        // pass, where the fixed plan's unit is not on offer: with two units it gets T#1, with one unit it is dropped
        // (and the previous plan keeps its unit either way).
        TestNode a = TestNode.customer("A", 0, 10, 1);
        TestNode p1 = TestNode.customer("P1", 0, -10, 1);
        TestNode p2 = TestNode.customer("P2", 0, -20, 1);
        TestNode p3 = TestNode.customer("P3", 0, -30, 1);
        MatrixCostCalculation calculation = calculation(List.of(a, p1, p2, p3));
        TestPlan previous = new TestPlan("previous", List.of(origin, p1, p2, p3));
        previous.setTrackable(unit("T", 2, 2, 0));
        TestPlan onlyUnit = new TestPlan("previous", List.of(origin, p1, p2, p3));
        onlyUnit.setTrackable(unit("T", 2, 1, 0));

        List<TestPlan> twoUnits = open(calculation, new TestTrackable("T", 2, 2, false)).plan(origin, List.of(a),
                previous);
        List<TestPlan> oneUnit = open(calculation, new TestTrackable("T", 2, 1, false)).plan(origin, List.of(a),
                onlyUnit);

        assertThat(routes(twoUnits)).containsExactly("O-A", "O-P1-P2-P3");
        assertThat(twoUnits).extracting(TestPlan::getTrackable).containsExactly(unit("T", 2, 2, 1), unit("T", 2, 2, 0));
        assertThat(routes(oneUnit)).as("A is left out rather than double-booking T#0").containsExactly("O-P1-P2-P3");
        assertThat(oneUnit).extracting(TestPlan::getTrackable).containsExactly(unit("T", 2, 1, 0));
    }

    @Test
    void aVehicleWithoutCapacityNeverGetsARoute() {
        // A(0,10) and B(0,20) merge into O-A-B (s(A,B) = 20 − 10 = 10). The unit with no seats sorts first (smallest
        // capacity) but fits nothing: with a second unit of two seats the route goes there, alone it leaves both
        // customers unserved rather than booked on a vehicle that cannot take them.
        TestNode a = TestNode.customer("A", 0, 10, 1);
        TestNode b = TestNode.customer("B", 0, 20, 1);
        MatrixCostCalculation calculation = calculation(List.of(a, b));

        List<TestPlan> withARealVehicle = open(calculation, new TestTrackable("Empty", 0), new TestTrackable("T", 2))
                .plan(origin, List.of(a, b));
        List<TestPlan> withoutOne = open(calculation, new TestTrackable("Empty", 0)).plan(origin, List.of(a, b));

        assertThat(routes(withARealVehicle)).containsExactly("O-A-B");
        assertThat(withARealVehicle.getFirst().getTrackable()).isEqualTo(new TestTrackable("T", 2));
        assertThat(withoutOne).isEmpty();
    }

    // ---------------------------------------------------------------- local search between merges

    @Test
    void theLocalSearchBetweenMergesChangesWhichSavingsStillApply() {
        // A(40,-40), B(-40,-10), C(30,0), D(10,-40), open routes, one vehicle for all four.
        //   c(O,·): A 80, B 50, C 30, D 50;  c(A,B) 110, c(A,C) 50, c(A,D) 30, c(B,C) 80, c(B,D) 80, c(C,D) 60
        //   savings: DA 50, CA 30, AD 20, CD −10, AC −20, then BA, BD, CB, DB, DC at −30 (by origin code), BC −50,
        //   AB −60
        // (D,A) merges into O-D-A. (C,A) and (A,D) do not apply. (C,D) prepends C: O-C-D-A = 30 + 60 + 30 = 120, which
        // 2-opt improves to O-C-A-D = 30 + 50 + 30 = 110 by reversing [D, A]. The route now ends at D, so of the
        // savings at −30 it is (D,B) that applies: O-C-A-D-B = 110 + 80 = 190, a 2-opt optimum.
        // Without a local search between the merges the route still ends at A after the second merge: (D,B) does not
        // apply, B is prepended by (B,C) instead, O-B-C-D-A = 220, and one 2-opt at the end only reaches
        // O-B-C-A-D = 50 + 80 + 50 + 30 = 210.
        TestNode a = TestNode.customer("A", 40, -40, 1);
        TestNode b = TestNode.customer("B", -40, -10, 1);
        TestNode c = TestNode.customer("C", 30, 0, 1);
        TestNode d = TestNode.customer("D", 10, -40, 1);
        List<TestNode> customers = List.of(a, b, c, d);
        MatrixCostCalculation calculation = calculation(customers);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new AlwaysFeasibleChecker());

        List<TestPlan> searchedBetweenMerges = new TestClarkeWright(calculation,
                new TestAssignment(List.of(new TestTrackable("T", 4))), twoOpt, null, OptimizationType.NO_RESTRICTION)
                .plan(origin, customers);
        List<TestPlan> neverSearched = new TestClarkeWright(calculation,
                new TestAssignment(List.of(new TestTrackable("T", 4))), new NoOpLocalSearch(), null,
                OptimizationType.NO_RESTRICTION).plan(origin, customers);

        assertThat(routes(searchedBetweenMerges)).containsExactly("O-C-A-D-B");
        assertThat(PlanInvariants.referenceTotalCost(searchedBetweenMerges)).isEqualTo(190);
        assertThat(routes(neverSearched)).containsExactly("O-B-C-D-A");
        assertThat(neverSearched.stream().map(twoOpt::apply).map(TestPlan::getNodes))
                .as("one local search at the end").containsExactly(List.of(origin, b, c, a, d));
        assertThat(PlanInvariants.referenceCost(List.of(origin, b, c, a, d))).isEqualTo(210);
    }

    /**
     * Clarke-Wright whose seed route for each customer starts and ends at that customer's own pair of depots.
     */
    private static final class TwoDepotClarkeWright extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

        private final Map<String, List<TestNode>> depots;

        private TwoDepotClarkeWright(MatrixCostCalculation calculation, Map<String, List<TestNode>> depots) {
            super(calculation, new TestAssignment(List.of(new TestTrackable("T", 9))), new NoOpLocalSearch(),
                    OptimizationType.NO_RESTRICTION);
            this.depots = depots;
        }

        @Override
        protected Comparator<TestPlan> planComparator() {
            return Comparator.comparing(TestPlan::getCode);
        }

        @Override
        protected List<TestPlan> getInitialPlans(TestNode node, List<TestNode> customers) {
            List<TestPlan> plans = new ArrayList<>();
            for (TestNode customer : customers) {
                List<TestNode> ends = depots.get(customer.getCode());
                plans.add(new TestPlan("cw-" + customer.getCode(), List.of(ends.get(0), customer, ends.get(1))));
            }
            return plans;
        }

        @Override
        protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
            return new TestPlan(plan.getCode(), nodes);
        }

    }

}
