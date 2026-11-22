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
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The inner workings of the destroy-repair search that only show on instances built for them: which chain of a start
 * position is committed, how long a chain may be, the order of equally ranked customers, where an interrupt lands
 * inside the small-plan step, and the pass cap behind a {@code compare} that accepts ties. Every expected value is
 * derived by hand in the test's comment (Manhattan distances, open routes from {@code O(0,0)}).
 */
class DestroyRepairSearchTest {

    private static final int UNREACHABLE = 1_000;
    private static final int MAX_PASSES = 100_000;

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getCustomers().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    private static TestAssignment fleet(int units, int seats) {
        List<TestTrackable> fleet = new ArrayList<>();
        for (int i = 0; i < units; i++) {
            fleet.add(new TestTrackable("T" + i, seats));
        }
        return new TestAssignment(fleet);
    }

    private static List<TestPlan> assigned(TestAssignment assignment, TestPlan... plans) {
        List<TestPlan> list = new ArrayList<>(List.of(plans));
        assertThat(assignment.assign(list)).isTrue();
        return list;
    }

    // ---------------------------------------------------------------- the best chain of a start position

    /**
     * A stray stop: u (0,90) sits next to w (0,100) but is served by P1, whose other stops v (50,0) and t (60,0) lie
     * on the x axis. P1 [O, u, v, t] = 90 + 140 + 10 = 240, P2 [O, w] = 100: 340. The chains starting at u, with
     * cheapest insertion into P2:
     * <ul>
     *   <li>[u]: P1 [O, v, t] = 60, P2 [O, u, w] = 100: <strong>160</strong>;</li>
     *   <li>[u, v]: P1 [O, t] = 60, P2 [O, v, u, w] = 50 + 140 + 10 = 200: 260;</li>
     *   <li>[u, v, t]: P1 is emptied, P2 [O, t, v, u, w] = 60 + 10 + 140 + 10 = 220: 220.</li>
     * </ul>
     * All three improve on 340, the shortest by far the most. From 160 nothing improves any more (v or t next to u and
     * w costs more than it saves; u or w back to the x-axis plan likewise), whereas from 260 or 220 the search can
     * never get back to 160.
     */
    private static List<TestPlan> strayStop(TestAssignment assignment) {
        TestNode u = TestNode.customer("u", 0, 90);
        TestNode v = TestNode.customer("v", 50, 0);
        TestNode t = TestNode.customer("t", 60, 0);
        TestNode w = TestNode.customer("w", 0, 100);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, u, v, t)),
                new TestPlan("P2", List.of(ORIGIN, w)));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(340);
        return plans;
    }

    private static MatrixCostCalculation calculationOf(List<TestPlan> plans) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        nodes.addAll(PlanInvariants.customersOf(plans));
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    @Test
    void theRankedStepCommitsTheBestChainOfAStartNotTheLastImprovingOne() {
        // Only u reaches the threshold, so the ranked step probes the chains starting at u and nothing else; the
        // small-plan step then finds nothing to add (see strayStop).
        TestAssignment assignment = fleet(2, 9);
        List<TestPlan> plans = strayStop(assignment);
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculationOf(plans), assignment,
                new CountingLocalSearch(), 3, 1);
        destroyRepair.ranks = Map.of("u", 1, "v", 0, "t", 0, "w", 0);

        List<TestPlan> result = destroyRepair.apply(plans);

        assertThat(routes(result)).containsExactly(List.of("P1", "v", "t"), List.of("P2", "u", "w"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(160);
    }

    @Test
    void theSmallPlanStepCommitsTheBestChainOfAStartNotTheLastImprovingOne() {
        // No customer reaches the threshold: the ranked step is idle, and P1 (three customers, chains of up to three)
        // is destroyed by the small-plan step, which meets the same three chains at its first start position.
        TestAssignment assignment = fleet(2, 9);
        List<TestPlan> plans = strayStop(assignment);
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculationOf(plans), assignment,
                new CountingLocalSearch(), 3, UNREACHABLE);

        List<TestPlan> result = destroyRepair.apply(plans);

        assertThat(routes(result)).containsExactly(List.of("P1", "v", "t"), List.of("P2", "u", "w"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(160);
    }

    // ---------------------------------------------------------------- chain length

    /**
     * A pair that only moves together: u (0,100) and v (0,101) form P1 (zone ZA) = 101; w (0,90) forms P2 (zone ZB)
     * = 90: 191. ZB lists ZA, ZA does not list ZB, so w can never join P1. One stop alone does not pay: u behind w
     * gives [O, v] (101) + [O, w, u] (100) = 201, v behind w gives [O, u] (100) + [O, w, v] (101) = 201. Only the two
     * together would: P1 is emptied and P2 [O, w, u, v] = 101. That needs a chain of two.
     */
    private static List<TestPlan> pairThatOnlyMovesTogether(TestAssignment assignment) {
        TestNode u = TestNode.customer("u", "ZA", 0, 100);
        TestNode v = TestNode.customer("v", "ZA", 0, 101);
        TestNode w = TestNode.customer("w", "ZB", 0, 90);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, u, v), "ZA"),
                new TestPlan("P2", List.of(ORIGIN, w), "ZB"));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(191);
        return plans;
    }

    private static MatrixCostCalculation zonedCalculationOf(List<TestPlan> plans) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        nodes.addAll(PlanInvariants.customersOf(plans));
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("ZA", List.of("ZA"), "ZB", List.of("ZB", "ZA")));
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    @Test
    void aChainIsNeverLongerThanTheConfiguredLength() {
        TestAssignment assignment = fleet(2, 9);
        for (int chain : new int[] {1, 2}) {
            List<TestPlan> plans = pairThatOnlyMovesTogether(assignment);
            List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);
            ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(zonedCalculationOf(plans), assignment,
                    new CountingLocalSearch(), chain, 0);

            List<TestPlan> result = destroyRepair.apply(plans);

            if (chain == 1) {
                assertThat(result).as("chains of one stop").isEqualTo(snapshot);
            } else {
                // the control: with chains of two the pair does move, so chain 1 above is the bound at work
                assertThat(routes(result)).as("chains of two stops").containsExactly(List.of("P2", "w", "u", "v"));
                assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(101);
            }
        }
    }

    @Test
    void theSmallPlanHookHonoursTheChainLengthForAPlanOfAnySize() {
        // apply() only hands plans of at most "chain" customers to the small-plan hook, where the bound cannot bite;
        // a subclass may call the protected hook for any plan, and the bound must hold there as well.
        TestAssignment assignment = fleet(2, 9);
        List<TestPlan> plans = pairThatOnlyMovesTogether(assignment);
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(zonedCalculationOf(plans), assignment,
                new CountingLocalSearch(), 1, 0);

        destroyRepair.smallPlanStep(plans, plans.getFirst());

        assertThat(plans).isEqualTo(snapshot);
    }

    // ---------------------------------------------------------------- ranking order

    @Test
    void customersOfEqualRankAreTriedWorstCostRankFirst() {
        // Ranks: a 2, b 2, c 3; cost ranks: a 5, b 9, c 1. Higher rank first (c), and between a and b, which tie on
        // the rank, the higher cost rank first (b), although a comes first in the plan.
        TestNode a = TestNode.customer("a", 0, 10);
        TestNode b = TestNode.customer("b", 0, 20);
        TestNode c = TestNode.customer("c", 0, 30);
        TestAssignment assignment = fleet(1, 9);
        List<TestPlan> plans = assigned(assignment, new TestPlan("P", List.of(ORIGIN, a, b, c)));
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculationOf(plans), assignment,
                new CountingLocalSearch(), 1, 0);
        destroyRepair.ranks = Map.of("a", 2, "b", 2, "c", 3);
        destroyRepair.costRanks = Map.of("a", 5L, "b", 9L, "c", 1L);

        assertThat(destroyRepair.ranked(plans)).containsExactly(Map.entry(c, 3), Map.entry(b, 2), Map.entry(a, 2));

        ScriptedDestroyRepair strict = new ScriptedDestroyRepair(calculationOf(plans), assignment,
                new CountingLocalSearch(), 1, 3);
        strict.ranks = destroyRepair.ranks;
        strict.costRanks = destroyRepair.costRanks;
        assertThat(strict.ranked(plans)).as("threshold 3").containsExactly(Map.entry(c, 3));
    }

    // ---------------------------------------------------------------- interrupt inside the small-plan step

    @Test
    void anInterruptRaisedInTheSmallPlanStepStopsBeforeTheNextPlanAndSkipsTheLocalSearch() {
        // Q [O, n (0,-30), q1 (0,10), q2 (0,20)] = 30 + 40 + 10 = 80 passes the depot between n and q1.
        // P1 [O, a (0,5)] = 5 and P2 [O, b (0,-25)] = 25 are small plans whose stop lies on Q's way: 110 in total.
        // Chains of one stop, ranked step idle. The small-plan step visits P1 first: a fits between n and q1 at no
        // extra cost (in P2 it would cost 10), P1 is dissolved: 105. Then P2: b fits between O and n for free: 80.
        //
        // The interrupt is raised when the first move is accepted. The step must then stop before P2 and return at
        // once, without the local search that normally ends a pass.
        TestNode n = TestNode.customer("n", 0, -30);
        TestNode q1 = TestNode.customer("q1", 0, 10);
        TestNode q2 = TestNode.customer("q2", 0, 20);
        TestNode a = TestNode.customer("a", 0, 5);
        TestNode b = TestNode.customer("b", 0, -25);
        for (boolean interrupt : new boolean[] {true, false}) {
            TestAssignment assignment = fleet(3, 9);
            List<TestPlan> plans = assigned(assignment, new TestPlan("P1", List.of(ORIGIN, a)),
                    new TestPlan("P2", List.of(ORIGIN, b)), new TestPlan("Q", List.of(ORIGIN, n, q1, q2)));
            assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(110);
            CountingLocalSearch localSearch = new CountingLocalSearch();
            ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculationOf(plans), assignment,
                    localSearch, 1, UNREACHABLE);
            destroyRepair.interruptOnAccept = interrupt;

            List<TestPlan> result = destroyRepair.apply(plans);

            if (interrupt) {
                assertThat(routes(result)).containsExactly(List.of("P2", "b"), List.of("Q", "n", "a", "q1", "q2"));
                assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(105);
                assertThat(localSearch.calls).as("local search runs after the interrupt").isZero();
            } else {
                assertThat(routes(result)).containsExactly(List.of("Q", "b", "n", "a", "q1", "q2"));
                assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(80);
                assertThat(localSearch.calls).isPositive();
            }
            PlanInvariants.assertValidSolution(result, ORIGIN, null, List.of(n, q1, q2, a, b));
        }
    }

    // ---------------------------------------------------------------- pass cap

    @Test
    void aCompareThatAcceptsTiesStopsAtThePassCap() {
        // All five customers share one location, so every plan costs 10 however they are dealt out:
        // P1 [O, c1, c2, a] and P2 [O, b1, b2]. Only a reaches the rank threshold and no plan is small enough for the
        // small-plan step (chains of one stop), so a pass consists of one candidate: a moves to the other plan, at
        // the same total cost. A compare that accepts ties takes it, pass after pass, to and fro. Nothing ever
        // converges, so only the cap of 100 000 passes ends the run; each pass ends with the local search on both
        // plans.
        //
        // The collaborators play no part in the cap and would dominate the 100 000 passes, so they are the cheapest
        // doubles that keep the moves valid: the insertion appends to the only other plan, the assignment leaves
        // every plan on its unit.
        TestNode c1 = TestNode.customer("c1", 0, 10);
        TestNode c2 = TestNode.customer("c2", 0, 10);
        TestNode a = TestNode.customer("a", 0, 10);
        TestNode b1 = TestNode.customer("b1", 0, 10);
        TestNode b2 = TestNode.customer("b2", 0, 10);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, c1, c2, a, b1, b2));
        List<TestPlan> plans = assigned(fleet(2, 9), new TestPlan("P1", List.of(ORIGIN, c1, c2, a)),
                new TestPlan("P2", List.of(ORIGIN, b1, b2)));
        CountingLocalSearch localSearch = new CountingLocalSearch();
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculation, new KeepUnitsAssignment(),
                localSearch, new AppendingInsertion(calculation), 1, 1);
        destroyRepair.ranks = Map.of("a", 1, "c1", 0, "c2", 0, "b1", 0, "b2", 0);
        destroyRepair.acceptTies = true;

        List<TestPlan> result = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> destroyRepair.apply(plans));

        assertThat(result).isSameAs(plans).hasSize(2);
        assertThat(localSearch.calls).as("two plans searched at the end of each pass").isEqualTo(2L * MAX_PASSES);
        // an even number of moves brings a back to the end of P1
        assertThat(routes(result)).containsExactly(List.of("P1", "c1", "c2", "a"), List.of("P2", "b1", "b2"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(20);
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
    }

    @Test
    void theSameInstanceEndsAfterOnePassWhenCompareIsStrict() {
        // The control for the cap test: with the default compare the tie is not an improvement, so the first pass
        // accepts nothing and is the last.
        TestNode c1 = TestNode.customer("c1", 0, 10);
        TestNode c2 = TestNode.customer("c2", 0, 10);
        TestNode a = TestNode.customer("a", 0, 10);
        TestNode b1 = TestNode.customer("b1", 0, 10);
        TestNode b2 = TestNode.customer("b2", 0, 10);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, c1, c2, a, b1, b2));
        List<TestPlan> plans = assigned(fleet(2, 9), new TestPlan("P1", List.of(ORIGIN, c1, c2, a)),
                new TestPlan("P2", List.of(ORIGIN, b1, b2)));
        List<TestPlan> originals = List.copyOf(plans);
        CountingLocalSearch localSearch = new CountingLocalSearch();
        ScriptedDestroyRepair destroyRepair = new ScriptedDestroyRepair(calculation, new KeepUnitsAssignment(),
                localSearch, new AppendingInsertion(calculation), 1, 1);
        destroyRepair.ranks = Map.of("a", 1, "c1", 0, "c2", 0, "b1", 0, "b2", 0);

        List<TestPlan> result = destroyRepair.apply(plans);

        assertThat(result).containsExactlyElementsOf(originals);
        assertThat(localSearch.calls).isEqualTo(2);
    }

    // ---------------------------------------------------------------- doubles

    /**
     * Destroy-repair with scripted ranks, an optional tie-accepting {@code compare}, an interrupt raised on the first
     * accepted candidate, and access to the protected hooks.
     */
    private static final class ScriptedDestroyRepair extends AbstractDestroyRepairAlgorithm<TestPlan, TestNode> {

        private Map<String, Integer> ranks;
        private Map<String, Long> costRanks;
        private boolean acceptTies;
        private boolean interruptOnAccept;

        private ScriptedDestroyRepair(MatrixCostCalculation calculation, TestAssignment assignment,
                LocalSearchAlgorithm<TestPlan> localSearch, int chain, int threshold) {
            this(calculation, assignment, localSearch, new TestInsertion(calculation, new AlwaysFeasibleChecker(),
                    false), chain, threshold);
        }

        private ScriptedDestroyRepair(MatrixCostCalculation calculation,
                TrackableAssignment<TestPlan, TestTrackable> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                TestInsertion insertion, int chain, int threshold) {
            super(calculation, assignment, localSearch, insertion, chain, threshold);
        }

        private List<Map.Entry<TestNode, Integer>> ranked(List<TestPlan> plans) {
            return getHighestRankNodes(plans);
        }

        private void smallPlanStep(List<TestPlan> plans, TestPlan plan) {
            destroyAndRepair(new ArrayList<>(), plans, plan);
        }

        @Override
        protected int getRank(TestNode node, TestNode before, TestNode after) {
            return ranks == null ? super.getRank(node, before, after) : ranks.get(node.getCode());
        }

        @Override
        protected long getCostRank(TestNode node, TestNode before, TestNode after) {
            return costRanks == null ? super.getCostRank(node, before, after) : costRanks.get(node.getCode());
        }

        @Override
        protected boolean compare(List<TestPlan> newPlans, List<TestPlan> oldPlans) {
            boolean accepted = acceptTies
                    ? CostCalculation.totalCost(newPlans) <= CostCalculation.totalCost(oldPlans)
                    : super.compare(newPlans, oldPlans);
            if (accepted && interruptOnAccept) {
                interrupt();
            }
            return accepted;
        }

    }

    /**
     * Appends the customers to the first plan of the list, which the destroy step hands over as copies it owns.
     */
    private static final class AppendingInsertion extends TestInsertion {

        private AppendingInsertion(MatrixCostCalculation calculation) {
            super(calculation, new AlwaysFeasibleChecker(), false);
        }

        @Override
        public List<TestNode> insert(List<TestPlan> plans, List<TestNode> customers, int... index) {
            plans.getFirst().getNodes().addAll(customers);
            return customers;
        }

    }

    /**
     * Accepts every plan set as it is: the plans (copies included) keep the units they hold.
     */
    private static final class KeepUnitsAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private KeepUnitsAssignment() {
            super(List.of(new TestTrackable("T0", 9), new TestTrackable("T1", 9)));
        }

        @Override
        public boolean assign(List<TestPlan> otherPlans, List<TestPlan> plans) {
            return true;
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            return CapacityRules.assign(plan, trackable);
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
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

    /**
     * Identity local search that counts its calls.
     */
    private static final class CountingLocalSearch extends LocalSearchAlgorithm<TestPlan> {

        private long calls;

        @Override
        public TestPlan apply(TestPlan plan) {
            calls++;
            return plan;
        }

    }

}
