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
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedTwoOptStar;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.SwitchableExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hand-derived outcomes of the 2-opt* template, each with the arithmetic in a comment (Manhattan costs unless an
 * explicit matrix is given), run with and without the edge-additive capability: both evaluation paths must reach the
 * same answer. Covers closed, open and origin-less routes, a route without any stop, two depots, a spare vehicle at
 * another depot, the resource assignment (capacity), the feasibility gate, the zone rule and constructor validation.
 *
 * <p>The crossing used throughout: {@code L1(-10,10) L2(-10,20)} left of the depot, {@code R1(10,10) R2(10,20)}
 * right of it; route A visits {@code L1, R2}, route B {@code R1, L2}, so each crosses over once.
 */
@Timeout(10)
class TwoOptStarTest {

    private static final TestNode O = TestNode.origin("O", 0, 0);
    private static final TestNode D = TestNode.destination("D", 0, 0);
    private static final TestNode L1 = TestNode.customer("L1", -10, 10, 1);
    private static final TestNode L2 = TestNode.customer("L2", -10, 20, 1);
    private static final TestNode R1 = TestNode.customer("R1", 10, 10, 1);
    private static final TestNode R2 = TestNode.customer("R2", 10, 20, 1);
    private static final FeasibilityResult REFUSED = new FeasibilityResult() {
        @Override
        public String getCause() {
            return "refused";
        }

        @Override
        public Object[] getParams() {
            return new Object[0];
        }
    };

    private static MatrixCostCalculation calculation(boolean additive, TestNode... nodes) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(nodes));
        return additive ? calculation.declareEdgeAdditive() : calculation;
    }

    private static TestAssignment fleet(int units, int capacity) {
        List<TestTrackable> trackables = new ArrayList<>();
        for (int i = 0; i < units; i++) {
            trackables.add(new TestTrackable("T" + i, capacity));
        }
        return new TestAssignment(trackables);
    }

    private static TestTwoOptStar twoOptStar(MatrixCostCalculation calculation, TestAssignment assignment) {
        return new TestTwoOptStar(calculation, assignment, new NoOpLocalSearch(), new AlwaysFeasibleChecker(), 0);
    }

    private static TestPlan plan(String code, TestNode... nodes) {
        return new TestPlan(code, Arrays.asList(nodes));
    }

    /**
     * Each plan as its code followed by its stop codes.
     */
    private static List<String> routes(List<? extends com.github.liliumsoftware.optimization.domain.Planable<?,
            TestNode, ?>> plans) {
        return plans.stream().map(plan -> plan.getCode() + plan.getNodes().stream().map(TestNode::getCode).toList())
                .toList();
    }

    private static List<TestPlan> run(TestTwoOptStar algorithm, TrackableAssignment<TestPlan, ?> assignment,
            TestPlan... plans) {
        List<TestPlan> list = new ArrayList<>(List.of(plans));
        assertThat(assignment.assign(list)).as("the starting plans are assignable").isTrue();
        return algorithm.apply(list);
    }

    // ---------------------------------------------------------------- closed routes, capacity via assignment

    /**
     * A = O L1 R2 D = 20 + 30 + 30 = 80 and B = O R1 L2 D = 20 + 30 + 30 = 80, total 160. The improving cuts are (0,2):
     * B' = O R1 L2 L1 R2 D = 20 + 30 + 10 + 30 + 30 = 120 (A emptied); (1,1): A' = O L1 L2 D = 20 + 10 + 30 = 60, B' =
     * O R1 R2 D = 60, total 120; (2,0): A' = O L1 R2 R1 L2 D = 120 (B emptied); (1,2): 40 + 110 = 150; (2,1): 110 + 40
     * = 150. With two seats per vehicle both merges are refused by the assignment, so (1,1) wins. Afterwards only the
     * merges of the uncrossed routes improve (100, e.g. O R1 R2 L1 L2 D) and the assignment refuses them; every other
     * cut costs at least 120, so the search stops at 120.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void uncrossesTwoClosedRoutesWhenTheFleetCannotMergeThem(boolean additive) {
        TestAssignment assignment = fleet(2, 2);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, O, D, L1, L2, R1, R2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D));

        assertThat(routes(result)).containsExactly("A[O, L1, L2, D]", "B[O, R1, R2, D]");
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(120);
        PlanInvariants.assertValidSolution(result, O, D, List.of(L1, L2, R1, R2));
    }

    /**
     * The same crossing with ten seats: the three improving cuts at 120 tie, and ties are tried in index order, so
     * (0,2) comes first: A gives all its customers to the end of B and is dropped, B' = O R1 L2 L1 R2 D = 120.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mergesRoutesWhenTheFleetAllowsItAndBreaksTiesInIndexOrder(boolean additive) {
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, O, D, L1, L2, R1, R2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D));

        assertThat(routes(result)).containsExactly("B[O, R1, L2, L1, R2, D]");
        assertThat(result.getFirst().getTrackable()).as("the merged route holds a unit").isNotNull();
        PlanInvariants.assertValidSolution(result, O, D, List.of(L1, L2, R1, R2));
    }

    // ---------------------------------------------------------------- route shapes

    /**
     * Open routes (no destination): A = O L1 R2 = 20 + 30 = 50, B = O R1 L2 = 50, total 100. Cut (1,1) gives
     * O L1 L2 = 20 + 10 = 30 and O R1 R2 = 30, total 60; the other improving cuts are the merges (0,2) and (2,0) at
     * 90 (O R1 L2 L1 R2 = 20 + 30 + 10 + 30), so (1,1) is the best. From 60 nothing improves: the merges cost 70
     * (O R1 R2 L1 L2 = 20 + 10 + 30 + 10) and every other cut 80 or more. The routes stay open.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void uncrossesOpenRoutesAndKeepsThemOpen(boolean additive) {
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, O, L1, L2, R1, R2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", O, L1, R2), plan("B", O, R1, L2));

        assertThat(routes(result)).containsExactly("A[O, L1, L2]", "B[O, R1, R2]");
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(60);
    }

    /**
     * Routes without an origin: A = L1 R2 D = 30 + 30 = 60, B = R1 L2 D = 60, total 120. (1,1) gives L1 L2 D = 10 + 30
     * = 40 and R1 R2 D = 40, total 80, below every other cut ((0,2) and (2,0): 100, the rest 110 or 120). From 80 the
     * merges tie at 80 (R1 R2 L1 L2 D = 10 + 30 + 10 + 30) and are not taken.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void handlesRoutesWithoutAnOrigin(boolean additive) {
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, D, L1, L2, R1, R2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", L1, R2, D), plan("B", R1, L2, D));

        assertThat(routes(result)).containsExactly("A[L1, L2, D]", "B[R1, R2, D]");
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(80);
    }

    /**
     * A route without any stop takes part with the single cut 0. A = O a1(0,10) a2(0,20) D = 10 + 10 + 20 = 40 and
     * E = [] (cost 0). Cut (0,0) empties A (dropped) and gives E' = a1 a2 = 10; cut (1,0) gives O a1 D = 20 and E' = a2
     * = 0, total 20. The best is (0,0): a route of customers only costs only its inner edges.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aRouteWithoutStopsCanTakeOverTheCustomers(boolean additive) {
        TestNode a1 = TestNode.customer("a1", 0, 10, 1);
        TestNode a2 = TestNode.customer("a2", 0, 20, 1);
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, O, D, a1, a2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", O, a1, a2, D), plan("E"));

        assertThat(routes(result)).containsExactly("E[a1, a2]");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void leavesEmptySingleAndUnimprovableListsAlone(boolean additive) {
        TestAssignment assignment = fleet(2, 10);
        MatrixCostCalculation calculation = calculation(additive, O, D, L1, L2, R1, R2);

        assertThat(twoOptStar(calculation, assignment).apply(new ArrayList<>())).isEmpty();

        TestPlan single = plan("A", O, L1, R2, D);
        List<TestPlan> one = new ArrayList<>(List.of(single));
        assertThat(twoOptStar(calculation, assignment).apply(one)).containsExactly(single);
        assertThat(one.getFirst()).as("not even replaced by a copy").isSameAs(single);

        // two routes without customers: only the cut (0, 0), which empties both and is never an improvement
        TestPlan first = plan("A", O, D);
        TestPlan second = plan("B", O, D);
        List<TestPlan> empty = new ArrayList<>(List.of(first, second));
        assertThat(twoOptStar(calculation, assignment).apply(empty)).containsExactly(first, second);
    }

    // ---------------------------------------------------------------- depots belong to the vehicle

    /**
     * Two depots: O1 = D1 = (0,0) and O2 = D2 = (100,0); x1(10,0) x2(10,10) near the first, y1(90,10) y2(90,0) near the
     * second. A = O1 x1 y2 D1 = 10 + 80 + 90 = 180, B = O2 y1 x2 D2 = 20 + 80 + 100 = 200, total 380. Cut (1,1) gives
     * O1 x1 x2 D1 = 10 + 10 + 20 = 40 and O2 y1 y2 D2 = 20 + 10 + 10 = 40, total 80; the merges cost 200 and every
     * other cut keeps a crossing edge of 80. Each route keeps its own depots.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eachRouteKeepsItsOwnDepots(boolean additive) {
        TestNode o1 = TestNode.origin("O1", 0, 0);
        TestNode d1 = TestNode.destination("D1", 0, 0);
        TestNode o2 = TestNode.origin("O2", 100, 0);
        TestNode d2 = TestNode.destination("D2", 100, 0);
        TestNode x1 = TestNode.customer("x1", 10, 0, 1);
        TestNode x2 = TestNode.customer("x2", 10, 10, 1);
        TestNode y1 = TestNode.customer("y1", 90, 10, 1);
        TestNode y2 = TestNode.customer("y2", 90, 0, 1);
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, o1, d1, o2, d2, x1, x2, y1, y2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", o1, x1, y2, d1), plan("B", o2, y1, x2, d2));

        assertThat(routes(result)).containsExactly("A[O1, x1, x2, D1]", "B[O2, y1, y2, D2]");
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(80);
    }

    /**
     * A spare vehicle at another depot: A = O1(0,0) y1(100,10) y2(100,20) D1(0,0) = 110 + 10 + 120 = 240 and the empty
     * route E = O2(100,0) D2(100,0), cost 0. Cut (0,0) empties A (dropped) and gives E' = O2 y1 y2 D2 = 10 + 10 + 20 =
     * 40; cut (1,0) gives 220 + 40 = 260. The vehicle at the near depot takes over and the other is released.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSpareVehicleAtANearerDepotTakesOverAndTheOtherRouteIsDropped(boolean additive) {
        TestNode o1 = TestNode.origin("O1", 0, 0);
        TestNode d1 = TestNode.destination("D1", 0, 0);
        TestNode o2 = TestNode.origin("O2", 100, 0);
        TestNode d2 = TestNode.destination("D2", 100, 0);
        TestNode y1 = TestNode.customer("y1", 100, 10, 1);
        TestNode y2 = TestNode.customer("y2", 100, 20, 1);
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation(additive, o1, d1, o2, d2, y1, y2), assignment);

        List<TestPlan> result = run(algorithm, assignment, plan("A", o1, y1, y2, d1), plan("E", o2, d2));
        // the cut creates no customer-to-customer edge, so the nearest-neighbour limit does not apply to it
        List<TestPlan> limited = run(new TestTwoOptStar(calculation(additive, o1, d1, o2, d2, y1, y2), assignment,
                new NoOpLocalSearch(), new AlwaysFeasibleChecker(), 1), assignment, plan("A", o1, y1, y2, d1),
                plan("E", o2, d2));

        assertThat(routes(result)).containsExactly("E[O2, y1, y2, D2]");
        assertThat(routes(limited)).containsExactly("E[O2, y1, y2, D2]");
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(40);
    }

    /**
     * The nearest-neighbour limit on the two-seat crossing, with two decoy nodes in the matrix that are on no route:
     * X(-10,11) next to L1 and Y(10,11) next to R1 (each 1 away; L2 and R2 are 9 away from them). With
     * {@code neighbors = 1} the nearest node of L1, L2 is X and of R1, R2 is Y, so no cut that creates a
     * customer-to-customer edge is admissible ((1,1) creates L1→L2 and R1→R2); the full swap (0,0) is admissible but
     * costs the same 160; the input stays. With {@code neighbors = 2} L2 is the second nearest node of L1 (10, before
     * the depots and R1 at 20), so (1,1) is admissible and uncrosses the routes as without a limit.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theNearestNeighbourLimitRanksTheFirstStopOfEachNewEdge(boolean additive) {
        TestNode x = TestNode.customer("X", -10, 11, 1);
        TestNode y = TestNode.customer("Y", 10, 11, 1);
        TestAssignment assignment = fleet(2, 2);
        List<String> byLimit = new ArrayList<>();
        for (int neighbors : new int[] {1, 2}) {
            TestTwoOptStar algorithm = new TestTwoOptStar(calculation(additive, O, D, L1, L2, R1, R2, x, y),
                    assignment, new NoOpLocalSearch(), new AlwaysFeasibleChecker(), neighbors);
            byLimit.addAll(routes(run(algorithm, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D))));
        }

        assertThat(byLimit).containsExactly("A[O, L1, R2, D]", "B[O, R1, L2, D]", "A[O, L1, L2, D]",
                "B[O, R1, R2, D]");
    }

    // ---------------------------------------------------------------- directed costs

    /**
     * An explicit asymmetric matrix (every cell 100 unless listed): O→a1 = O→b1 = 1, a1→a2 = b1→b2 = 30, a2→D = b2→D =
     * 1, a1→b2 = b1→a2 = 2 (their reverses stay 100). A = O a1 a2 D = 32, B = O b1 b2 D = 32, total 64. Cut (1,1)
     * gives O a1 b2 D = 1 + 2 + 1 = 4 and O b1 a2 D = 4, total 8; every other cut uses a 100 edge or swaps whole
     * routes (64). A search that read the new edges backwards (b2→a1) would see 100s and miss the move.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readsEveryNewEdgeInItsDirection(boolean additive) {
        TestNode o = TestNode.origin("O", 0, 0);
        TestNode d = TestNode.destination("D", 0, 0);
        TestNode a1 = TestNode.customer("a1", 0, 0);
        TestNode a2 = TestNode.customer("a2", 0, 0);
        TestNode b1 = TestNode.customer("b1", 0, 0);
        TestNode b2 = TestNode.customer("b2", 0, 0);
        final List<TestNode> nodes = List.of(o, d, a1, a2, b1, b2);
        long[][] costs = new long[6][6];
        for (long[] row : costs) {
            Arrays.fill(row, 100);
        }
        costs[0][2] = 1;    // O -> a1
        costs[0][4] = 1;    // O -> b1
        costs[2][3] = 30;   // a1 -> a2
        costs[4][5] = 30;   // b1 -> b2
        costs[3][1] = 1;    // a2 -> D
        costs[5][1] = 1;    // b2 -> D
        costs[2][5] = 2;    // a1 -> b2
        costs[4][3] = 2;    // b1 -> a2
        MatrixOracle oracle = new MatrixOracle(nodes, costs);
        SwitchableExplicitMatrixCostCalculation calculation = SwitchableExplicitMatrixCostCalculation.of(oracle,
                additive);
        CachedAssignment assignment = new CachedAssignment(List.of(new TestTrackable("T", 10, 2, false)));
        List<CachedCostPlan> plans = new ArrayList<>(List.of(CachedCostPlan.of("A", o, a1, a2, d),
                CachedCostPlan.of("B", o, b1, b2, d)));
        plans.forEach(calculation::calculateCost);
        assertThat(assignment.assign(plans)).isTrue();

        List<CachedCostPlan> result = new CachedTwoOptStar(calculation, assignment, recosting(calculation),
                CachedFeasibility.always(), 0).apply(plans);

        assertThat(routes(result)).containsExactly("A[O, a1, b2, D]", "B[O, b1, a2, D]");
        assertThat(oracle.totalCost(result)).isEqualTo(8);
        oracle.assertCachedCostsAreTruthful(result);
    }

    static LocalSearchAlgorithm<CachedCostPlan> recosting(PathCostCalculation<CachedCostPlan, TestNode, ?> calc) {
        return new LocalSearchAlgorithm<>() {
            @Override
            public CachedCostPlan apply(CachedCostPlan plan) {
                calc.calculateCost(plan);
                return plan;
            }
        };
    }

    // ---------------------------------------------------------------- the gates

    /**
     * The crossing with two seats, and a checker that refuses a route holding both L1 and L2. The best assignable
     * candidate, (1,1) with A' = O L1 L2 D, is vetoed; the merges never reach the checker because the assignment
     * refuses them first, and the cuts at 150 put three customers on one vehicle. Nothing else improves, so the input
     * comes back unchanged, and the checker saw exactly one route: A'. (B' was not asked once A' failed.)
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theFeasibilityGateVetoesTheCostBestMoveAndIsAskedOnlyAfterCostAndAssignment(boolean additive) {
        TestAssignment assignment = fleet(2, 2);
        List<String> judged = new ArrayList<>();
        FeasibilityChecker<TestPlan> notBothLefts = new FeasibilityChecker<>() {
            @Override
            public FeasibilityResult getResult(TestPlan plan) {
                judged.add(routes(List.of(plan)).getFirst());
                boolean both = plan.getNodes().contains(L1) && plan.getNodes().contains(L2);
                return both ? REFUSED : FeasibilityResult.FEASIBLE;
            }

            @Override
            public String getMessage(String key, Object... params) {
                return key;
            }
        };
        TestTwoOptStar algorithm = new TestTwoOptStar(calculation(additive, O, D, L1, L2, R1, R2), assignment,
                new NoOpLocalSearch(), notBothLefts, 0);

        List<TestPlan> result = run(algorithm, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D));

        assertThat(routes(result)).containsExactly("A[O, L1, R2, D]", "B[O, R1, L2, D]");
        assertThat(judged).containsExactly("A[O, L1, L2, D]");
    }

    /**
     * The cheap veto {@code supports(first, second, i, j)} on the two-seat crossing. Without it every merge candidate
     * is built (one route each) and refused by the assignment: (0,2) before (1,1) is accepted (two routes), then, from
     * the uncrossed routes, the merges (0,2) and (2,0) at 100 (O R1 R2 L1 L2 D = 20 + 10 + 30 + 10 + 30) when the pair
     * is retried and again in the final pass: 1 + 2 + 2 + 2 = 7 routes. A customer-count check against the two seats
     * vetoes every merge before it is built: same result, only the 2 routes of the accepted move built.
     */
    @Test
    void theCheapVetoSkipsCandidatesBeforeTheyAreBuiltOrAssigned() {
        TestAssignment assignment = fleet(2, 2);
        TestTwoOptStar plain = twoOptStar(calculation(true, O, D, L1, L2, R1, R2), assignment);
        TestTwoOptStar checked = twoOptStar(calculation(true, O, D, L1, L2, R1, R2), assignment).capacityPreCheck(2);

        List<TestPlan> plainResult = run(plain, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D));
        List<TestPlan> checkedResult = run(checked, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D));

        assertThat(routes(checkedResult)).isEqualTo(routes(plainResult))
                .containsExactly("A[O, L1, L2, D]", "B[O, R1, R2, D]");
        assertThat(plain.builtRoutes()).isEqualTo(7);
        assertThat(checked.builtRoutes()).isEqualTo(2);
    }

    /**
     * {@code isRouteFeasible} is the gate; overriding it replaces the checker. Refusing every route holding R2 behind
     * R1 forbids (1,1) (B' = O R1 R2 D) on the two-seat crossing, so the input is returned.
     */
    @Test
    void isRouteFeasibleIsTheOverridableGate() {
        TestAssignment assignment = fleet(2, 2);
        TestTwoOptStar plain = twoOptStar(calculation(true, O, D, L1, L2, R1, R2), assignment);
        AbstractTwoOptStarAlgorithm<TestPlan, TestNode> gated = new AbstractTwoOptStarAlgorithm<>(
                calculation(true, O, D, L1, L2, R1, R2), assignment, new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0) {
            @Override
            protected boolean isRouteFeasible(TestPlan plan) {
                return !plan.getNodes().containsAll(List.of(R1, R2));
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };

        assertThat(routes(run(plain, assignment, plan("A", O, L1, R2, D), plan("B", O, R1, L2, D))))
                .containsExactly("A[O, L1, L2, D]", "B[O, R1, R2, D]");
        List<TestPlan> plans = new ArrayList<>(List.of(plan("A", O, L1, R2, D), plan("B", O, R1, L2, D)));
        assertThat(assignment.assign(plans)).isTrue();
        assertThat(routes(gated.apply(plans))).containsExactly("A[O, L1, R2, D]", "B[O, R1, L2, D]");
    }

    /**
     * Zones Z1 = {L1, L2} and Z2 = {R1, R2}, each zone listing only itself; A has zone Z1, B zone Z2, ten seats.
     * Without zones the merge (0,2) wins (see the tie test); under {@code LOCATION_ZONE} it would carry L1 into B, so
     * it is not admissible, nor is (2,0) (R1 into A); (1,1) moves L2 into A and R2 into B, both admitted.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void movesOnlyStopsTheReceivingRoutesZoneAdmits(boolean additive) {
        TestNode l1 = TestNode.customer("L1", "Z1", -10, 10, 1);
        TestNode l2 = TestNode.customer("L2", "Z1", -10, 20, 1);
        TestNode r1 = TestNode.customer("R1", "Z2", 10, 10, 1);
        TestNode r2 = TestNode.customer("R2", "Z2", 10, 20, 1);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        calculation.initializeCostMatrix(List.of(O, D, l1, l2, r1, r2));
        if (additive) {
            calculation.declareEdgeAdditive();
        }
        TestAssignment assignment = fleet(2, 10);
        TestTwoOptStar algorithm = twoOptStar(calculation, assignment);

        List<TestPlan> result = run(algorithm, assignment, new TestPlan("A", List.of(O, l1, r2, D), "Z1"),
                new TestPlan("B", List.of(O, r1, l2, D), "Z2"));

        assertThat(routes(result)).containsExactly("A[O, L1, L2, D]", "B[O, R1, R2, D]");
        assertThat(InterRoutePlans.zoneViolations(calculation, result)).isEmpty();
    }

    @Test
    void validatesItsConstructorArguments() {
        MatrixCostCalculation calculation = calculation(false, O, D);
        TestAssignment assignment = fleet(1, 1);
        assertThatThrownBy(() -> new TestTwoOptStar(calculation, assignment, new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), -1)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("neighbors");
        assertThatThrownBy(() -> new TestTwoOptStar(null, assignment, new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestTwoOptStar(calculation, null, new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestTwoOptStar(calculation, assignment, null,
                new AlwaysFeasibleChecker(), 0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestTwoOptStar(calculation, assignment, new NoOpLocalSearch(), null, 0))
                .isInstanceOf(NullPointerException.class);
    }

}
