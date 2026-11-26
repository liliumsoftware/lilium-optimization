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

package com.github.liliumsoftware.optimization.localsearch;

import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedOrOpt;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.SwitchableExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Hand-derived outcomes of the Or-opt template, with the arithmetic in the comments (Manhattan costs unless an
 * explicit matrix is given), each run with and without the edge-additive capability; plus the feasibility gate, the
 * search order, short and unusual routes, signals, determinism, the caller's plan left alone, and the agreement of
 * both evaluation paths on longer random routes.
 */
@Timeout(10)
class OrOptTest {

    private static final TestNode O = TestNode.origin("O", 0, 0);
    private static final TestNode D = TestNode.destination("D", 0, 0);
    private static final TestNode A = TestNode.customer("A", 0, 10);
    private static final TestNode B = TestNode.customer("B", 0, 20);
    private static final TestNode C = TestNode.customer("C", 0, 30);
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

    private static MatrixCostCalculation calculation(boolean additive) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(O, D, A, B, C));
        return additive ? calculation.declareEdgeAdditive() : calculation;
    }

    private static TestPlan plan(TestNode... nodes) {
        return new TestPlan("P", Arrays.asList(nodes));
    }

    private static List<String> codes(List<TestNode> nodes) {
        return nodes.stream().map(TestNode::getCode).toList();
    }

    /**
     * Open route O A C B = 10 + 20 + 10 = 40. In search order: from A, [A C B] has no other slot, [A C] at the end
     * gives O B A C = 50, [A] gives O C A B = 60 and O C B A = 50; from C, [C B] in front gives O C B A = 50, [C] in
     * front gives O C A B = 60 and [C] at the end gives O A B C = 30, the first improvement. From 30 (the optimum of
     * an open line) nothing improves.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void movesASingleCustomerToTheEndOfAnOpenRoute(boolean additive) {
        TestOrOpt orOpt = new TestOrOpt(calculation(additive), new AlwaysFeasibleChecker());

        TestPlan result = orOpt.apply(plan(O, A, C, B));

        assertThat(codes(result.getNodes())).containsExactly("O", "A", "B", "C");
        assertThat(PlanInvariants.referenceCost(result)).isEqualTo(30);
        if (additive) {
            assertThat(orOpt.builtRoutes()).as("only the accepted route is built").isEqualTo(1);
        } else {
            // every candidate up to the accepted one (7) and of the final pass from O A B C is built
            assertThat(orOpt.builtRoutes()).isGreaterThan(7);
        }
    }

    /**
     * A route without an origin: C(0,30) A(0,10) B(0,20) D(0,0) = 20 + 10 + 20 = 50. From C: [C A B] has no other
     * slot; [C A] behind B gives B C A D = 10 + 20 + 10 = 40, the first improvement. From B C A D: [B C] behind A gives
     * A B C D = 10 + 10 + 30 = 50; [B] behind C gives C B A D = 10 + 10 + 10 = 30, accepted. 30 is the optimum (the
     * route must cover the line from 30 down to the destination at 0).
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void improvesARouteWithoutAnOriginInTwoMoves(boolean additive) {
        TestOrOpt orOpt = new TestOrOpt(calculation(additive), new AlwaysFeasibleChecker());

        TestPlan result = orOpt.apply(plan(C, A, B, D));

        assertThat(codes(result.getNodes())).containsExactly("C", "B", "A", "D");
        assertThat(PlanInvariants.referenceCost(result)).isEqualTo(30);
        if (additive) {
            assertThat(orOpt.builtRoutes()).isEqualTo(2);
        }
    }

    /**
     * Explicit asymmetric matrix, every cell 50 unless listed: O→u 10, u→v 40, v→w 10, w→D 10, O→w 10, u→D 10, w→v 5
     * and v→u as given. O u v w D = 10 + 40 + 10 + 10 = 70. With {@code v→u = 5} the first improving move in search
     * order is [u v] reversed behind w: O w v u D = 10 + 5 + 5 + 10 = 30 (forward it costs O w u v D = 10 + 50 + 40 +
     * 50 = 150), and nothing improves on 30 (every other order uses a cell of 40 or 50). With {@code v→u = 60} the same
     * move costs 10 + 5 + 60 + 10 = 85 and no move improves on 70: a search that charged the reversed segment its
     * forward cost (40) would see 65 and accept it. Without {@code reverse}, the route is a local optimum in both
     * cases.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void reversesASegmentOnlyWhenItsBackwardCostPays(boolean additive) {
        TestNode o = TestNode.origin("O", 0, 0);
        TestNode d = TestNode.destination("D", 0, 0);
        TestNode u = TestNode.customer("u", 0, 0);
        TestNode v = TestNode.customer("v", 0, 0);
        TestNode w = TestNode.customer("w", 0, 0);
        for (long backward : new long[] {5, 60}) {
            long[][] costs = new long[5][5];
            for (long[] row : costs) {
                Arrays.fill(row, 50);
            }
            costs[0][2] = 10;           // O -> u
            costs[2][3] = 40;           // u -> v
            costs[3][4] = 10;           // v -> w
            costs[4][1] = 10;           // w -> D
            costs[4][3] = 5;            // w -> v
            costs[0][4] = 10;           // O -> w
            costs[2][1] = 10;           // u -> D
            costs[3][2] = backward;     // v -> u
            MatrixOracle oracle = new MatrixOracle(List.of(o, d, u, v, w), costs);
            SwitchableExplicitMatrixCostCalculation calculation = SwitchableExplicitMatrixCostCalculation.of(oracle,
                    additive);

            CachedCostPlan reversed = new CachedOrOpt(calculation, CachedFeasibility.always(), 3, true)
                    .apply(CachedCostPlan.of("P", o, u, v, w, d));
            CachedCostPlan forwardOnly = new CachedOrOpt(calculation, CachedFeasibility.always(), 3, false)
                    .apply(CachedCostPlan.of("P", o, u, v, w, d));

            assertThat(reversed.route()).as("v->u = %d", backward)
                    .containsExactlyElementsOf(backward == 5 ? List.of("O", "w", "v", "u", "D")
                            : List.of("O", "u", "v", "w", "D"));
            assertThat(oracle.cost(reversed)).isEqualTo(backward == 5 ? 30 : 70);
            assertThat(forwardOnly.route()).containsExactly("O", "u", "v", "w", "D");
            if (backward == 5) {
                oracle.assertCachedCostsAreTruthful(List.of(reversed));
            }
        }
    }

    /**
     * On O A C B (open) the only improving moves lead to O A B C: [C] to the end (asked first) and [B] in front of C.
     * A checker that refuses B right behind A vetoes both, and is asked for nothing else.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void theFeasibilityGateIsAskedOnlyForImprovingCandidates(boolean additive) {
        List<List<String>> judged = new ArrayList<>();
        FeasibilityChecker<TestPlan> notBehindA = new FeasibilityChecker<>() {
            @Override
            public FeasibilityResult getResult(TestPlan plan) {
                judged.add(codes(plan.getNodes()));
                int a = plan.getNodes().indexOf(A);
                return a >= 0 && a + 1 < plan.getCount() && plan.getNodes().get(a + 1).equals(B) ? REFUSED
                        : FeasibilityResult.FEASIBLE;
            }

            @Override
            public String getMessage(String key, Object... params) {
                return key;
            }
        };
        TestPlan input = plan(O, A, C, B);

        TestPlan result = new TestOrOpt(calculation(additive), notBehindA).apply(input);

        assertThat(result).isSameAs(input);
        assertThat(judged).containsExactly(List.of("O", "A", "B", "C"), List.of("O", "A", "B", "C"));
    }

    @Test
    void isRouteFeasibleIsTheOverridableGate() {
        AbstractOrOptAlgorithm<TestPlan, TestNode> neverFeasible = new AbstractOrOptAlgorithm<>(calculation(true),
                new AlwaysFeasibleChecker()) {
            @Override
            protected boolean isRouteFeasible(TestPlan plan) {
                return false;
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };
        TestPlan input = plan(O, A, C, B);

        assertThat(neverFeasible.apply(input)).isSameAs(input);
    }

    /**
     * The search order: segment starts ascending, for each the lengths from the longest down, each asked through
     * {@code supports(plan, x, x + L)} on the route as it is. On the already optimal open route O A B C nothing is
     * accepted, so the single pass asks (1,4) (1,3) (1,2) (2,4) (2,3) (3,4).
     */
    @Test
    void asksSupportsForEverySegmentInSearchOrder() {
        List<String> asked = new ArrayList<>();
        AbstractOrOptAlgorithm<TestPlan, TestNode> recording = new AbstractOrOptAlgorithm<>(calculation(true),
                new AlwaysFeasibleChecker()) {
            @Override
            protected boolean supports(TestPlan plan, int i, int j) {
                asked.add("(" + i + "," + j + ")");
                return super.supports(plan, i, j);
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };

        recording.apply(plan(O, A, B, C));

        assertThat(asked).containsExactly("(1,4)", "(1,3)", "(1,2)", "(2,4)", "(2,3)", "(3,4)");
    }

    @Test
    void segmentsLongerThanTheLimitAreNotMoved() {
        // Open route O X Y A with X(0,40), Y(0,50), A(0,10) = 40 + 10 + 40 = 90; only segments starting at X or Y may
        // move (A is pinned through supports). Moving [X Y] behind A gives O A X Y = 10 + 30 + 10 = 50. Single
        // customers do not pay: X behind Y gives O Y X A = 50 + 10 + 30 = 90, X at the end O Y A X = 50 + 40 + 30 =
        // 120, Y in front O Y X A = 90, Y at the end O X A Y = 40 + 30 + 40 = 110.
        TestNode x = TestNode.customer("X", 0, 40);
        TestNode y = TestNode.customer("Y", 0, 50);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(O, A, x, y));
        calculation.declareEdgeAdditive();
        AbstractOrOptAlgorithm<TestPlan, TestNode> singles = pinned(calculation, 1, x, y);
        AbstractOrOptAlgorithm<TestPlan, TestNode> pairs = pinned(calculation, 2, x, y);

        assertThat(codes(singles.apply(plan(O, x, y, A)).getNodes())).containsExactly("O", "X", "Y", "A");
        assertThat(codes(pairs.apply(plan(O, x, y, A)).getNodes())).containsExactly("O", "A", "X", "Y");
    }

    private static AbstractOrOptAlgorithm<TestPlan, TestNode> pinned(MatrixCostCalculation calculation, int length,
            TestNode x, TestNode y) {
        return new AbstractOrOptAlgorithm<>(calculation, new AlwaysFeasibleChecker(), length, false) {
            @Override
            protected boolean supports(TestPlan plan, int i, int j) {
                return plan.getNodes().get(i).equals(x) || plan.getNodes().get(i).equals(y);
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void leavesShortAndUnsupportedRoutesAlone(boolean additive) {
        TestOrOpt orOpt = new TestOrOpt(calculation(additive), new AlwaysFeasibleChecker(), 3, true);
        for (TestPlan route : List.of(plan(), plan(O), plan(O, D), plan(O, A, D), plan(A), plan(A, D), plan(O, A))) {
            assertThat(orOpt.apply(route)).as("%s", route).isSameAs(route);
        }
        AbstractOrOptAlgorithm<TestPlan, TestNode> unsupported = new AbstractOrOptAlgorithm<>(calculation(additive),
                new AlwaysFeasibleChecker()) {
            @Override
            protected boolean supports(TestPlan plan) {
                return false;
            }

            @Override
            protected TestPlan getPlan(TestPlan plan, List<TestNode> nodes) {
                return plan.withNodes(nodes);
            }
        };
        TestPlan improvable = plan(O, A, C, B);
        assertThat(unsupported.apply(improvable)).isSameAs(improvable);
    }

    @Test
    void validatesItsConstructorArguments() {
        MatrixCostCalculation calculation = calculation(false);
        AlwaysFeasibleChecker checker = new AlwaysFeasibleChecker();
        assertThatThrownBy(() -> new TestOrOpt(calculation, checker, 0, false))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maxSegmentLength");
        assertThatThrownBy(() -> new TestOrOpt(null, checker)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new TestOrOpt(calculation, null)).isInstanceOf(NullPointerException.class);
        TestOrOpt defaults = new TestOrOpt(calculation, checker);
        assertThat(defaults.maxSegmentLength).isEqualTo(AbstractOrOptAlgorithm.DEFAULT_MAX_SEGMENT_LENGTH)
                .isEqualTo(3);
        assertThat(defaults.reverse).isFalse();
    }

    @Test
    void cancelAbortsAndInterruptReturnsTheBestSoFar() {
        TestOrOpt cancelled = new TestOrOpt(calculation(true), new AlwaysFeasibleChecker());
        cancelled.cancel();
        assertThatThrownBy(() -> cancelled.apply(plan(C, A, B, D))).isInstanceOf(CancelException.class);

        TestOrOpt interrupted = new TestOrOpt(calculation(true), new AlwaysFeasibleChecker());
        interrupted.interrupt();
        TestPlan input = plan(C, A, B, D);
        assertThat(interrupted.apply(input)).isSameAs(input);

        // interrupted from the gate of the first accepted move: that move (B C A D, see above) is kept
        AtomicReference<TestOrOpt> self = new AtomicReference<>();
        self.set(new TestOrOpt(calculation(true), new FeasibilityChecker<>() {
            @Override
            public FeasibilityResult getResult(TestPlan plan) {
                self.get().interrupt();
                return FeasibilityResult.FEASIBLE;
            }

            @Override
            public String getMessage(String key, Object... params) {
                return key;
            }
        }));
        assertThat(codes(self.get().apply(plan(C, A, B, D)).getNodes())).containsExactly("B", "C", "A", "D");
    }

    /**
     * Longer random routes (closed and open): both evaluation paths give the same route, the additive one building
     * only the accepted routes; the result never costs more, the caller's plan is untouched, and a second run on the
     * same input gives the same route.
     */
    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void bothEvaluationPathsAgreeOnLongRoutes(long seed) {
        Problems.Problem problem = seed % 2 == 0 ? Problems.random(seed, 25, 1, 25, 400)
                : Problems.randomClosed(seed, 25, 1, 25, 400);
        List<TestNode> order = new ArrayList<>(problem.customers());
        Collections.shuffle(order, new Random(seed));
        TestPlan input = problem.plan("P", order);
        TestPlan snapshot = input.copy();
        List<TestPlan> results = new ArrayList<>();
        List<Long> built = new ArrayList<>();
        for (boolean additive : new boolean[] {false, true, true}) {
            MatrixCostCalculation calculation = problem.calculation();
            if (additive) {
                calculation.declareEdgeAdditive();
            }
            TestOrOpt orOpt = new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true);
            TestPlan result = orOpt.apply(input);
            assertThat(result.getNodes()).containsExactlyInAnyOrderElementsOf(input.getNodes());
            assertThat(PlanInvariants.referenceCost(result)).isLessThan(PlanInvariants.referenceCost(input));
            results.add(result);
            built.add(orOpt.builtRoutes());
        }
        assertThat(input).isEqualTo(snapshot);
        assertThat(results.get(1)).isEqualTo(results.getFirst()).isEqualTo(results.get(2));
        assertThat(built.get(1) * 20).as("routes built: %s", built).isLessThan(built.getFirst());
    }

    /**
     * Or-opt after 2-opt: applied to a 2-opt local optimum it never makes the route worse, and on random routes it
     * usually finds something 2-opt cannot (a short segment moved without reversing the stretch in between).
     */
    @Test
    void complementsTwoOpt() {
        int improved = 0;
        for (long seed = 1; seed <= 8; seed++) {
            Problems.Problem problem = Problems.randomClosed(seed, 20, 1, 20, 400);
            MatrixCostCalculation calculation = problem.calculation().declareEdgeAdditive();
            List<TestNode> order = new ArrayList<>(problem.customers());
            Collections.shuffle(order, new Random(seed));
            TestPlan twoOpt = new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(problem.plan("P", order));
            TestPlan orOpt = new TestOrOpt(calculation, new AlwaysFeasibleChecker()).apply(twoOpt);
            assertThat(PlanInvariants.referenceCost(orOpt)).isLessThanOrEqualTo(PlanInvariants.referenceCost(twoOpt));
            improved += PlanInvariants.referenceCost(orOpt) < PlanInvariants.referenceCost(twoOpt) ? 1 : 0;
        }
        assertThat(improved).isPositive();
    }

}
