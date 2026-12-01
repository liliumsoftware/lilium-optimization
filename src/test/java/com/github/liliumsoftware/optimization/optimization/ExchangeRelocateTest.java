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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Exchange (swap segments between two plans) and relocate (move a segment one way) share the library's
 * reference move/accept loop: copy every plan, apply the move to the copies, keep it only if resources can
 * still be assigned <em>and</em> the summed cost strictly drops, then restart the scan.
 *
 * <p>The instance below is two tight clusters 1000 apart with one customer deliberately parked in the wrong
 * cluster. The repair is obvious on paper — moving/swapping that customer saves roughly two crossings of the
 * 1000-unit gap — which makes it possible to assert the outcome instead of merely "something improved". The
 * remaining tests are invariant-based, because <em>which</em> improving move a first-improvement search picks
 * is an implementation detail, while conserving customers and never worsening cost is a contract.
 */
class ExchangeRelocateTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode near1 = TestNode.customer("N1", 10, 0, 1);
    private final TestNode near2 = TestNode.customer("N2", 20, 0, 1);
    private final TestNode far1 = TestNode.customer("F1", 1000, 0, 1);
    private final TestNode far2 = TestNode.customer("F2", 1010, 0, 1);

    private List<TestNode> allNodes() {
        return List.of(origin, near1, near2, far1, far2);
    }

    private MatrixCostCalculation calculation() {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(allNodes());
        return calculation;
    }

    /**
     * Two plans, each holding one near and one far customer — the worst possible split, since both routes must
     * cross the 1000-unit gap.
     */
    private List<TestPlan> crossedPlans(MatrixCostCalculation calculation) {
        TestPlan first = new TestPlan("p1", List.of(origin, near1, far1));
        TestPlan second = new TestPlan("p2", List.of(origin, near2, far2));
        first.setTrackable(new TestTrackable("T1", 5));
        second.setTrackable(new TestTrackable("T2", 5));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        return new ArrayList<>(List.of(first, second));
    }

    private TestAssignment fleet() {
        return new TestAssignment(List.of(new TestTrackable("T1", 5), new TestTrackable("T2", 5)));
    }

    // ---------------------------------------------------------------- exchange

    @Test
    void exchangeSwapsTheMisplacedCustomersAndLowersTotalCost() {
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);
        long before = PlanInvariants.referenceTotalCost(plans);   // (10 + 990) + (20 + 990) = 2010

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 1, true);

        List<TestPlan> result = exchange.apply(plans);

        // Single stops are swapped in place. N1 against N2 changes nothing (2010); N1 against F2 is the first swap
        // that pays: [O, F2, F1] = 1010 + 10 and [O, N2, N1] = 20 + 10, 1050 in total. No further single swap improves
        // on that (the routes stay in the order the swap left them: the local search here only recosts).
        assertThat(before).isEqualTo(2010);
        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(origin, far2, far1),
                List.of(origin, near2, near1));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1050);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(near1, near2, far1, far2));
        PlanInvariants.assertNoDuplicateCustomers(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
        // Grouping by cluster is what removes a gap crossing, so each plan must end up cluster-pure.
        assertThat(result).allSatisfy(plan -> assertThat(plan.getCustomers().stream()
                .map(customer -> customer.getX() < 500).distinct())
                .as("plan %s mixes clusters", plan.getCode()).hasSize(1));
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void everyExchangeStrategyConservesCustomersAndNeverWorsensCost(ExchangeRelocateType type) {
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);
        long before = PlanInvariants.referenceTotalCost(plans);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), type, 4, 2, true);

        List<TestPlan> result = exchange.apply(plans);

        // Chains of two with cross. The first swap that pays is [N1, F1] against N2: p1 [O, N2] = 20 and
        // p2 [O, N1, F1, F2] = 10 + 990 + 10 = 1010 (insertion finds the same slots), 1030. Then N2 against N1:
        // p1 [O, N1] = 10 and p2 [O, N2, F1, F2] = 20 + 980 + 10 = 1010, 1020, where every further swap costs more.
        // The same for every strategy: each segment lands where cheapest insertion would put it anyway.
        assertThat(before).isEqualTo(2010);
        assertThat(result).as("%s", type).extracting(TestPlan::getNodes).containsExactly(List.of(origin, near1),
                List.of(origin, near2, far1, far2));
        assertThat(PlanInvariants.referenceTotalCost(result)).as("%s", type).isEqualTo(1020);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(near1, near2, far1, far2));
        PlanInvariants.assertNodeLayout(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
    }

    @Test
    void exchangeLeavesAnAlreadyGroupedSolutionAlone() {
        MatrixCostCalculation calculation = calculation();
        TestPlan nearPlan = new TestPlan("near", List.of(origin, near1, near2));
        TestPlan farPlan = new TestPlan("far", List.of(origin, far1, far2));
        nearPlan.setTrackable(new TestTrackable("T1", 5));
        farPlan.setTrackable(new TestTrackable("T2", 5));
        calculation.calculateCost(nearPlan);
        calculation.calculateCost(farPlan);
        List<TestPlan> plans = new ArrayList<>(List.of(nearPlan, farPlan));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2, true);

        assertThat(exchange.apply(plans)).isEqualTo(snapshot);
    }

    @Test
    void exchangeNeverMovesADepotNode() {
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 3, true);

        List<TestPlan> result = exchange.apply(plans);

        // A chain of three is longer than either plan has customers, so every three-stop segment would have to take
        // the origin along and is refused; the search behaves as with chains of two and ends at 1020 (see
        // everyExchangeStrategyConservesCustomersAndNeverWorsensCost).
        PlanInvariants.assertNodeLayout(result);
        assertThat(result).allSatisfy(plan -> assertThat(plan.getNodes().getFirst()).isEqualTo(origin));
        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(origin, near1),
                List.of(origin, near2, far1, far2));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1020);
    }

    @Test
    void aNeighbourLimitOfZeroBlocksEveryMove() {
        // Candidate targets are drawn from the source node's N nearest neighbours; with N = 0 nothing qualifies.
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 0, 2, true);

        assertThat(exchange.apply(plans)).isEqualTo(snapshot);
    }

    @Test
    void aChainLimitOfZeroBlocksEveryMove() {
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 0, true);

        assertThat(exchange.apply(plans)).isEqualTo(snapshot);
    }

    @Test
    void aSinglePlanHasNothingToExchangeWith() {
        MatrixCostCalculation calculation = calculation();
        TestPlan only = new TestPlan("only", List.of(origin, near1, far1));
        only.setTrackable(new TestTrackable("T1", 5));
        calculation.calculateCost(only);
        List<TestPlan> plans = new ArrayList<>(List.of(only));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestExchange exchange = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2, true);

        assertThat(exchange.apply(plans)).isEqualTo(snapshot);
        assertThat(exchange.apply(new ArrayList<>())).isEmpty();
    }

    @Test
    void exchangeIsDeterministic() {
        MatrixCostCalculation calculation = calculation();
        TestExchange first = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2, true);
        TestExchange second = new TestExchange(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2, true);

        assertThat(first.apply(crossedPlans(calculation)))
                .isEqualTo(second.apply(crossedPlans(calculation)));
    }

    // ---------------------------------------------------------------- relocate

    @Test
    void relocateMovesAMisplacedCustomerAndLowersTotalCost() {
        MatrixCostCalculation calculation = calculation();
        // p1 owns both near customers plus one far customer; p2 owns the other far one. Moving the stray far
        // customer over saves p1's 2×990 detour.
        TestPlan first = new TestPlan("p1", List.of(origin, near1, near2, far1));
        TestPlan second = new TestPlan("p2", List.of(origin, far2));
        first.setTrackable(new TestTrackable("T1", 5));
        second.setTrackable(new TestTrackable("T2", 5));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));
        long before = PlanInvariants.referenceTotalCost(plans);

        TestRelocate relocate = new TestRelocate(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 1);

        List<TestPlan> result = relocate.apply(plans);

        // [O, N1, N2, F1] (1000) + [O, F2] (1010) = 2010. Any route reaching F2 costs at least 1010, and the single
        // route [O, N1, N2, F1, F2] costs exactly that; the search gets there one stop at a time (F1, N2, N1), the
        // last move emptying p1.
        assertThat(before).isEqualTo(2010);
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getNodes()).containsExactly(origin, near1, near2, far1, far2);
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1010);
        PlanInvariants.assertNodeLayout(result);
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void everyRelocateStrategyConservesCustomersAndNeverWorsensCost(ExchangeRelocateType type) {
        MatrixCostCalculation calculation = calculation();
        List<TestPlan> plans = crossedPlans(calculation);
        long before = PlanInvariants.referenceTotalCost(plans);

        TestRelocate relocate = new TestRelocate(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), type, 4, 2);

        List<TestPlan> result = relocate.apply(plans);

        // Chains of two. The splice strategies place a segment in front of a given stop: the first candidate that
        // pays is [N1, F1] in front of F2, [O, N2, N1, F1, F2] = 20 + 10 + 990 + 10 = 1030, which empties p1 and
        // leaves a single plan with nothing to trade. INSERTION places N1 and F1 at their cheapest slots instead:
        // [O, N1, N2, F1, F2] = 1010, the optimum.
        long expected = type == ExchangeRelocateType.INSERTION ? 1010 : 1030;
        assertThat(before).isEqualTo(2010);
        assertThat(result).as("%s", type).hasSize(1);
        assertThat(result.getFirst().getNodes()).as("%s", type).containsExactlyElementsOf(
                type == ExchangeRelocateType.INSERTION ? List.of(origin, near1, near2, far1, far2)
                        : List.of(origin, near2, near1, far1, far2));
        assertThat(PlanInvariants.referenceTotalCost(result)).as("%s", type).isEqualTo(expected);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(near1, near2, far1, far2));
        PlanInvariants.assertNodeLayout(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
    }

    @Test
    void aPlanEmptiedByRelocationIsDropped() {
        MatrixCostCalculation calculation = calculation();
        // The lone far customer belongs with the other far one; moving it leaves p2 with no customers at all.
        TestPlan first = new TestPlan("p1", List.of(origin, far1));
        TestPlan second = new TestPlan("p2", List.of(origin, far2));
        first.setTrackable(new TestTrackable("T1", 5));
        second.setTrackable(new TestTrackable("T2", 5));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));

        TestRelocate relocate = new TestRelocate(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.TWO_OPT, 4, 1);

        List<TestPlan> result = relocate.apply(plans);

        // F1 in front of F2: [O, F1, F2] = 1010 for 1000 + 1010; p1 is left with its origin alone and is dropped.
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getCode()).isEqualTo("p2");
        assertThat(result.getFirst().getNodes()).containsExactly(origin, far1, far2);
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1010);
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertNoEmptyPlans(result);
    }

    @Test
    void relocateRefusesAMoveTheFleetCannotSupport() {
        MatrixCostCalculation calculation = calculation();
        // Both plans hold two customers and every vehicle tops out at two, so no transfer can be resourced.
        TestPlan first = new TestPlan("p1", List.of(origin, near1, far1));
        TestPlan second = new TestPlan("p2", List.of(origin, near2, far2));
        first.setTrackable(new TestTrackable("T1", 2));
        second.setTrackable(new TestTrackable("T2", 2));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestAssignment tightFleet = new TestAssignment(List.of(
                new TestTrackable("T1", 2), new TestTrackable("T2", 2)));
        TestRelocate relocate = new TestRelocate(calculation, tightFleet, new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 1);

        List<TestPlan> result = relocate.apply(plans);

        // With roomier vehicles F1 would join F2 (see everyRelocateStrategy...); here every relocation needs a
        // three-seat vehicle, so nothing may move at all.
        assertThat(result).isEqualTo(snapshot);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(near1, near2, far1, far2));
        PlanInvariants.assertCustomerCountWithinCapacity(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
    }

    // ---------------------------------------------------------------- zone splitting entry point

    @Test
    void zoneSplitEntryPointOptimizesEachGroupAndReturnsEveryPlan() {
        Problems.Problem problem = Problems.zoned();
        MatrixCostCalculation calculation = problem.calculation(OptimizationType.LOCATION_ZONE,
                Problems.zonedNeighbors());
        List<TestPlan> plans = new ArrayList<>(List.of(
                problem.plan("z1", problem.customer("A")),
                problem.plan("z2", problem.customer("B")),
                problem.plan("z3", problem.customer("C"))));
        plans.forEach(calculation::calculateCost);
        TestAssignment assignment = problem.assignment();
        assignment.assign(plans);

        TestExchange exchange = new TestExchange(calculation, assignment, new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2, true);

        List<TestPlan> result = exchange.apply(plans, 2);

        // Every plan serves a single customer, so a swap only trades the plans' customers and never lowers the
        // total (10 + 20 + 1000): each plan comes back with its own customer, in input order, on a unit of its own.
        assertThat(result).extracting(TestPlan::getCode).containsExactly("z1", "z2", "z3");
        assertThat(result).extracting(TestPlan::getCustomers).containsExactly(List.of(problem.customer("A")),
                List.of(problem.customer("B")), List.of(problem.customer("C")));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1030);
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertNodeLayout(result);
    }

    @Test
    void parallelZoneGroupsNeverBookTheSameIdleResource() {
        // Two separate zones, each holding the crossed near/far pair this class is built on, and one idle small
        // vehicle both groups would prefer. The groups run in parallel and each re-assigns its plans when it accepts
        // its swap; without the commit protocol of ZoneGroups both would hand the small vehicle to one of their plans.
        TestNode n1 = TestNode.customer("N1", "Z1", 10, 0, 1);
        TestNode n2 = TestNode.customer("N2", "Z1", 20, 0, 1);
        TestNode f1 = TestNode.customer("F1", "Z1", 1000, 0, 1);
        TestNode f2 = TestNode.customer("F2", "Z1", 1010, 0, 1);
        TestNode n3 = TestNode.customer("N3", "Z2", 0, 10, 1);
        TestNode n4 = TestNode.customer("N4", "Z2", 0, 20, 1);
        TestNode f3 = TestNode.customer("F3", "Z2", 0, 1000, 1);
        TestNode f4 = TestNode.customer("F4", "Z2", 0, 1010, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        calculation.initializeCostMatrix(List.of(origin, n1, n2, f1, f2, n3, n4, f3, f4));
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("b0", 5), new TestTrackable("b1", 5),
                new TestTrackable("b2", 5), new TestTrackable("b3", 5), new TestTrackable("small", 2)));
        List<TestPlan> plans = new ArrayList<>(List.of(
                new TestPlan("p1", new ArrayList<>(List.of(origin, n1, f1)), "Z1"),
                new TestPlan("p2", new ArrayList<>(List.of(origin, n2, f2)), "Z1"),
                new TestPlan("p3", new ArrayList<>(List.of(origin, n3, f3)), "Z2"),
                new TestPlan("p4", new ArrayList<>(List.of(origin, n4, f4)), "Z2")));
        for (int i = 0; i < plans.size(); i++) {
            String unit = "b" + i + "#0";
            plans.get(i).setTrackable(assignment.pool().stream()
                    .filter(t -> t.toString().equals(unit)).findFirst().orElseThrow());
        }
        long before = PlanInvariants.referenceTotalCost(plans);

        TestExchange exchange = new TestExchange(calculation, assignment, new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 1, true);
        List<TestPlan> result = exchange.apply(plans, 2);

        // Each group is the crossed pair of exchangeSwapsTheMisplacedCustomersAndLowersTotalCost, rotated for Z2:
        // 2010 before and 1050 after the one swap that pays, so 4020 before and 2100 after for the two groups.
        assertThat(before).isEqualTo(4020);
        assertThat(PlanInvariants.referenceTotalCost(result)).as("both groups improved").isEqualTo(2100);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(n1, n2, f1, f2, n3, n4, f3, f4));
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
    }

    @Test
    void zoneGroupsShareTheIdleFleetWithoutStarvingEachOther() {
        // Zone Z1 can only drop to one route if it gets the single four-seat vehicle. Dealing the idle units out
        // round-robin before the groups ran gave that vehicle to the Z2 group, which had no use for it: three routes
        // costing 310 instead of two costing 208.
        TestNode a1 = TestNode.customer("A1", "Z1", 100, 0, 1);
        TestNode a2 = TestNode.customer("A2", "Z1", 100, 2, 1);
        TestNode a3 = TestNode.customer("A3", "Z1", 100, 4, 1);
        TestNode a4 = TestNode.customer("A4", "Z1", 100, 6, 1);
        TestNode b1 = TestNode.customer("B1", "Z2", -100, 0, 1);
        TestNode b2 = TestNode.customer("B2", "Z2", -100, 2, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        calculation.initializeCostMatrix(List.of(origin, a1, a2, a3, a4, b1, b2));
        List<TestNode> customers = List.of(a1, a2, a3, a4, b1, b2);

        for (boolean split : new boolean[] {false, true}) {
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("T1", 2), new TestTrackable("T2",
                            2),
                    new TestTrackable("T3", 2), new TestTrackable("BIG", 4), new TestTrackable("S", 1)));
            List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("a1", List.of(origin, a1, a2), "Z1"),
                    new TestPlan("a2", List.of(origin, a3, a4), "Z1"), new TestPlan("b1", List.of(origin, b1, b2),
                            "Z2")));
            assertThat(assignment.assign(plans)).isTrue();
            TestRelocate relocate = new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
                    new TestInsertion(calculation, new AlwaysFeasibleChecker(),
                            false), ExchangeRelocateType.SIMPLE, 4, 1);

            List<TestPlan> result = split ? relocate.apply(plans, 2) : relocate.apply(plans);

            assertThat(result).as("split=%s", split).hasSize(2);
            assertThat(PlanInvariants.referenceTotalCost(result)).as("split=%s", split).isEqualTo(208);
            PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, customers);
            PlanInvariants.assertTrackablesAreDistinct(result);
            PlanInvariants.assertCustomerCountWithinCapacity(result);
        }
    }

    @Test
    void zoneGroupResultsComeBackInTheOrderOfTheirFirstInputPlan() {
        Problems.Problem problem = Problems.zoned();
        MatrixCostCalculation calculation = problem.calculation(OptimizationType.LOCATION_ZONE,
                Problems.zonedNeighbors());
        List<TestPlan> plans = new ArrayList<>(List.of(
                problem.plan("pC", problem.customer("C")),
                problem.plan("pA", problem.customer("A")),
                problem.plan("pB", problem.customer("B"))));
        TestAssignment assignment = problem.assignment();
        assignment.assign(plans);
        TestRelocate relocate = new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), ExchangeRelocateType.SIMPLE, 4, 1);

        // Z1 and Z2 neighbour each other and form one group, Z3 another. The hash order of the groups used to decide
        // the output order (here pA, pB, pC), which also varies between runs for plans without value-based hash codes.
        assertThat(relocate.apply(plans, 3)).extracting(TestPlan::getCode).containsExactly("pC", "pA", "pB");
    }

    @Test
    void zoneRestrictionKeepsNonNeighbouringPlansApart() {
        // A (Z1) and C (Z3) are not neighbours, so no move may mix them even though doing so would be cheap.
        TestNode zoneA = TestNode.customer("A", "Z1", 0, 10, 1);
        TestNode zoneC = TestNode.customer("C", "Z3", 0, 12, 1);
        List<TestNode> nodes = List.of(origin, zoneA, zoneC);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z3", List.of("Z3")));
        calculation.initializeCostMatrix(nodes);

        TestPlan first = new TestPlan("p1", List.of(origin, zoneA), "Z1");
        TestPlan second = new TestPlan("p2", List.of(origin, zoneC), "Z3");
        first.setTrackable(new TestTrackable("T1", 5));
        second.setTrackable(new TestTrackable("T2", 5));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        TestRelocate relocate = new TestRelocate(calculation, fleet(), new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.SIMPLE, 4, 2);

        assertThat(relocate.apply(plans)).isEqualTo(snapshot);
    }

    @Test
    void simpleAndTwoOptRelocateCanAppendBehindTheTargetsLastCustomer() {
        // The fixed-position strategies only ever inserted *before* a customer of the target, so the one improving
        // move of each instance — behind the last customer of an open plan (-12), or right before the destination
        // of a closed one (-14) — was never tried: cost stayed at 171 / 182 while INSERTION found it.
        TestNode o = TestNode.origin("O", 0, 0);
        TestNode d = TestNode.destination("D", 0, 0);
        List<List<List<TestNode>>> instances = List.of(
                List.of(List.of(o, TestNode.customer("C0", -30, 9, 1), TestNode.customer("C1", -5, 25, 1)),
                        List.of(o, TestNode.customer("C2", 18, -24, 1), TestNode.customer("C3", 21, 22, 1))),
                List.of(List.of(o, TestNode.customer("C0", -12, -22, 1), TestNode.customer("C1", 21, -15, 1), d),
                        List.of(o, TestNode.customer("C2", 3, -3, 1), TestNode.customer("C3", 10, 23, 1), d)));
        // Instance 0 (open): [O, C0, C1] = 39 + 41 = 80 and [O, C2, C3] = 42 + 49 = 91, 171. C1 behind C3 gives
        // [O, C0] = 39 and [O, C2, C3, C1] = 91 + 29 = 120: 159, and nothing improves on that.
        // Instance 1 (closed): [O, C0, C1, D] = 34 + 40 + 36 = 110 and [O, C2, C3, D] = 6 + 33 + 33 = 72, 182. C3 in
        // front of the destination gives [O, C0, C1, C3, D] = 34 + 40 + 49 + 33 = 156 and [O, C2, D] = 12: 168. That
        // opens a second move: C2 in front of C0 costs 6 + 34 - 34 = 6 extra and saves the 12 of its own plan, which
        // is dropped: [O, C2, C0, C1, C3, D] = 162.
        List<Long> expected = List.of(171L - 12, 182L - 14 - 6);
        for (int k = 0; k < instances.size(); k++) {
            List<List<TestNode>> instance = instances.get(k);
            Set<TestNode> nodes = new LinkedHashSet<>(instance.get(0));
            nodes.addAll(instance.get(1));
            MatrixCostCalculation calculation = new MatrixCostCalculation();
            calculation.initializeCostMatrix(new ArrayList<>(nodes));
            for (ExchangeRelocateType type : List.of(ExchangeRelocateType.SIMPLE, ExchangeRelocateType.TWO_OPT)) {
                List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("p1", instance.get(0)),
                        new TestPlan("p2", instance.get(1))));
                TestAssignment assignment = fleet();
                assignment.assign(plans);

                List<TestPlan> result = new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
                        new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), type, 10, 1).apply(plans);

                assertThat(PlanInvariants.referenceTotalCost(result)).as("instance %d, %s", k, type)
                        .isEqualTo(expected.get(k));
                PlanInvariants.assertNodeLayout(result);
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result,
                        nodes.stream().filter(n -> n.getType() == Nodeable.Type.CUSTOMER).toList());
            }
        }
    }

    @Test
    void simpleRelocateDropsAnEmptiedPlanBeforeJudgingTheMove() {
        // Closed plans to a separate destination D(100,0): an emptied plan [O, D] still costs 100. SIMPLE kept it in
        // the candidate set while comparing (204 vs 204, rejected), although the move removes that plan (104 < 204);
        // the other strategies drop it first and accept.
        TestNode o = TestNode.origin("O", 0, 0);
        TestNode d = TestNode.destination("D", 100, 0);
        TestNode a = TestNode.customer("A", 50, 1, 1);
        TestNode b = TestNode.customer("B", 50, -1, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(o, a, b, d));
        for (ExchangeRelocateType type : List.of(ExchangeRelocateType.SIMPLE, ExchangeRelocateType.TWO_OPT)) {
            List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("p1", List.of(o, a, d)),
                    new TestPlan("p2", List.of(o, b, d))));
            TestAssignment assignment = fleet();
            assignment.assign(plans);

            List<TestPlan> result = new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
                    new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), type, 4, 1).apply(plans);

            assertThat(result).as("%s", type).hasSize(1);
            assertThat(PlanInvariants.referenceTotalCost(result)).as("%s", type).isEqualTo(104);
            PlanInvariants.assertEveryPlanHasTrackable(result);
        }
    }

    @Test
    void relocateByInsertionCanDonateFromTheTailOfTheSecondPlan() {
        // Regression: for INSERTION the reverse direction only ever offered the second plan's segment at index 1,
        // so a misplaced customer further down that plan could never move into the first plan. The fleet (two
        // and three seats) blocks pushing p1's customer into p2 (four stops), p2's first two stops are the far pair
        // whose transfer would not pay, and p2's only misplaced stop is its last one.
        MatrixCostCalculation calculation = calculation();
        TestPlan first = new TestPlan("p1", List.of(origin, near1));
        TestPlan second = new TestPlan("p2", List.of(origin, far1, far2, near2));
        first.setTrackable(new TestTrackable("T1", 2));
        second.setTrackable(new TestTrackable("T2", 3));
        calculation.calculateCost(first);
        calculation.calculateCost(second);
        List<TestPlan> plans = new ArrayList<>(List.of(first, second));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(10 + 1000 + 10 + 990);
        TestAssignment fleet = new TestAssignment(List.of(new TestTrackable("T1", 2), new TestTrackable("T2", 3)));

        TestRelocate relocate = new TestRelocate(calculation, fleet, new RecostingLocalSearch(calculation),
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                ExchangeRelocateType.INSERTION, 4, 1);

        List<TestPlan> result = relocate.apply(plans);

        // Moving N2 next to N1 gives [O, N1, N2] (20) + [O, F1, F2] (1010) = 1030. The restarted scan then moves N2
        // back in front of F1, where it costs nothing extra: [O, N1] (10) + [O, N2, F1, F2] (20 + 980 + 10) = 1020.
        // N1 cannot follow (no vehicle carries four), and every other move costs more.
        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(origin, near1),
                List.of(origin, near2, far1, far2));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1020);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, List.of(near1, near2, far1, far2));
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertCustomerCountWithinCapacity(result);
    }

}
