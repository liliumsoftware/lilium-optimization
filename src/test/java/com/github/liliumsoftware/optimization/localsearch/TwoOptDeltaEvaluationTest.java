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

import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Delta evaluation of both 2-opt templates under {@code CostCalculation#isEdgeAdditive()}: the search with the
 * capability declared must be <em>indistinguishable</em> from the full-recost search except for the candidates it no
 * longer builds.
 *
 * <p>Each differential case runs the same template twice on the same plan, once over a cost model that does not
 * declare the capability (every candidate built and recosted) and once over an identical model that declares it, and
 * compares the whole observable behaviour: the resulting stop order, every {@code supports(plan, i, j)} call in order,
 * and every question asked of the feasibility checker with its answer, in order (the answers marked {@code +} are the
 * accepted moves, so this is the acceptance sequence). The instances are seeded and cover symmetric Manhattan costs
 * over {@link TestPlan}s, asymmetric non-metric explicit matrices over {@link CachedCostPlan}s (whose cost is a cached
 * field), closed, open and origin-less routes, a pinned destination, and checkers that refuse some candidates.
 *
 * <p>The contract-violation tests show that a model which declares the capability falsely is detected with an
 * {@link IllegalStateException} instead of steering the search with wrong costs.
 */
@Timeout(20)
class TwoOptDeltaEvaluationTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);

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

    /**
     * The feasibility rules of the differential cases: accept everything, or refuse a deterministic third of the
     * candidates (by the hash of their stop order), so that cheaper candidates are refused and the search must go on
     * to later ones.
     */
    private static final List<Predicate<List<String>>> RULES = List.of(route -> true,
            route -> Math.floorMod(route.hashCode(), 3) != 0);

    private static List<String> codes(Planable<?, TestNode, ?> plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    private static List<TestNode> customers(Random random, int count) {
        List<TestNode> customers = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            customers.add(TestNode.customer("C" + k, random.nextInt(100) - 50, random.nextInt(100) - 50));
        }
        return customers;
    }

    /**
     * The four route shapes over {@code order}: closed (origin and destination), open (origin only), origin-less with
     * a destination, and customers only.
     */
    private static List<List<TestNode>> shapes(List<TestNode> order) {
        List<List<TestNode>> shapes = new ArrayList<>();
        for (int shape = 0; shape < 4; shape++) {
            List<TestNode> route = new ArrayList<>();
            if (shape < 2) {
                route.add(ORIGIN);
            }
            route.addAll(order);
            if (shape % 2 == 0) {
                route.add(DEPOT);
            }
            shapes.add(route);
        }
        return shapes;
    }

    private static List<TestNode> allNodes(List<TestNode> customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
        nodes.addAll(customers);
        return nodes;
    }

    private static <P extends Planable<P, TestNode, ?>> Run closed(PathCostCalculation<P, TestNode, ?> calculation,
            P plan, BiFunction<P, List<TestNode>, P> withNodes, Predicate<List<String>> rule) {
        RecordingChecker<P> checker = new RecordingChecker<>(rule);
        RecordingClosed<P> search = new RecordingClosed<>(calculation, checker, withNodes);
        P result = search.apply(plan);
        return new Run(codes(result), search.supportsCalls, checker.asked, search.built);
    }

    private static <P extends Planable<P, TestNode, ?>> Run open(PathCostCalculation<P, TestNode, ?> calculation,
            P plan, BiFunction<P, List<TestNode>, P> withNodes, Predicate<List<String>> rule) {
        RecordingChecker<P> checker = new RecordingChecker<>(rule);
        RecordingOpen<P> search = new RecordingOpen<>(calculation, checker, withNodes);
        P result = search.apply(plan);
        return new Run(codes(result), search.supportsCalls, checker.asked, search.built);
    }

    private static void assertSameSearch(Run delta, Run full, String what) {
        assertThat(delta.route()).as("result of %s", what).isEqualTo(full.route());
        assertThat(delta.asked()).as("feasibility questions and answers of %s", what).isEqualTo(full.asked());
        assertThat(delta.supports()).as("supports(plan, i, j) calls of %s", what).isEqualTo(full.supports());
        assertThat(delta.built()).as("candidates built by %s", what).isLessThanOrEqualTo(full.built());
    }

    private static List<TestNode> byCode(List<TestNode> nodes, List<String> codes) {
        return codes.stream().map(code -> nodes.stream().filter(n -> n.getCode().equals(code)).findFirst()
                .orElseThrow()).toList();
    }

    @SafeVarargs
    private static List<TestNode> join(List<TestNode>... parts) {
        List<TestNode> route = new ArrayList<>();
        for (List<TestNode> part : parts) {
            route.addAll(part);
        }
        return route;
    }

    private static List<TestNode> reversed(List<TestNode> stretch) {
        List<TestNode> reversed = new ArrayList<>(stretch);
        Collections.reverse(reversed);
        return reversed;
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4})
    void manhattanSearchesAreIdenticalWithAndWithoutTheCapability(long seed) {
        Random random = new Random(seed);
        int built = 0;
        int fullBuilt = 0;
        for (int trial = 0; trial < 3; trial++) {
            List<TestNode> customers = customers(random, 2 + random.nextInt(14));
            MatrixCostCalculation full = new MatrixCostCalculation();
            full.initializeCostMatrix(allNodes(customers));
            MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
            delta.initializeCostMatrix(allNodes(customers));
            List<TestNode> order = new ArrayList<>(customers);
            Collections.shuffle(order, random);
            for (List<TestNode> route : shapes(order)) {
                TestPlan plan = new TestPlan("P", route);
                for (Predicate<List<String>> rule : RULES) {
                    String what = "seed " + seed + " " + codes(plan);
                    Run fullClosed = closed(full, plan, TestPlan::withNodes, rule);
                    Run deltaClosed = closed(delta, plan, TestPlan::withNodes, rule);
                    assertSameSearch(deltaClosed, fullClosed, "closed 2-opt, " + what);
                    Run fullOpen = open(full, plan, TestPlan::withNodes, rule);
                    Run deltaOpen = open(delta, plan, TestPlan::withNodes, rule);
                    assertSameSearch(deltaOpen, fullOpen, "open 2-opt, " + what);
                    assertThat(PlanInvariants.referenceCost(byCode(route, deltaOpen.route())))
                            .as("open result never worse than its input").isLessThanOrEqualTo(plan.getCost());
                    built += deltaClosed.built() + deltaOpen.built();
                    fullBuilt += fullClosed.built() + fullOpen.built();
                }
            }
        }
        assertThat(built).as("candidates built with the capability").isLessThan(fullBuilt / 4);
    }

    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13, 14})
    void asymmetricSearchesAreIdenticalWithAndWithoutTheCapability(long seed) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 3; trial++) {
            List<TestNode> customers = customers(random, 2 + random.nextInt(12));
            // asymmetric (cost[i][j] != cost[j][i]), non-metric, non-zero diagonal
            MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 60, false);
            ExplicitMatrixCostCalculation full = oracle.calculation();
            ExplicitMatrixCostCalculation delta = oracle.calculation().declareEdgeAdditive();
            List<TestNode> order = new ArrayList<>(customers);
            Collections.shuffle(order, random);
            for (List<TestNode> route : shapes(order)) {
                for (Predicate<List<String>> rule : RULES) {
                    String what = "seed " + seed + " " + route;
                    Run fullClosed = closed(full, new CachedCostPlan("P", route), CachedCostPlan::withNodes, rule);
                    Run deltaClosed = closed(delta, new CachedCostPlan("P", route), CachedCostPlan::withNodes, rule);
                    assertSameSearch(deltaClosed, fullClosed, "closed 2-opt, " + what);
                    Run fullOpen = open(full, new CachedCostPlan("P", route), CachedCostPlan::withNodes, rule);
                    Run deltaOpen = open(delta, new CachedCostPlan("P", route), CachedCostPlan::withNodes, rule);
                    assertSameSearch(deltaOpen, fullOpen, "open 2-opt, " + what);
                    assertThat(oracle.cost(byCode(route, deltaClosed.route())))
                            .as("closed result never worse than its input").isLessThanOrEqualTo(oracle.cost(route));
                }
            }
        }
    }

    @Test
    void theReturnedPlanCarriesItsTrueCachedCost() {
        Random random = new Random(21);
        List<TestNode> customers = customers(random, 12);
        MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 50, false);
        ExplicitMatrixCostCalculation delta = oracle.calculation().declareEdgeAdditive();
        List<TestNode> route = new ArrayList<>(List.of(ORIGIN));
        route.addAll(customers);
        route.add(DEPOT);

        CachedCostPlan closedResult = new RecordingClosed<>(delta, new RecordingChecker<>(r -> true),
                CachedCostPlan::withNodes).apply(new CachedCostPlan("P", route));
        CachedCostPlan openResult = new RecordingOpen<>(delta, new RecordingChecker<>(r -> true),
                CachedCostPlan::withNodes).apply(new CachedCostPlan("P", route));

        assertThat(oracle.cost(closedResult)).isLessThan(oracle.cost(route));
        assertThat(closedResult.getCost()).as("cached cost of %s", closedResult).isEqualTo(oracle.cost(closedResult));
        assertThat(oracle.cost(openResult)).isLessThan(oracle.cost(route));
        assertThat(openResult.getCost()).as("cached cost of %s", openResult).isEqualTo(oracle.cost(openResult));
    }

    @Test
    void onlyImprovingCandidatesAreBuiltAndRecosted() {
        Random random = new Random(31);
        List<TestNode> customers = customers(random, 30);
        CountingCalculation full = new CountingCalculation(false);
        full.initializeCostMatrix(allNodes(customers));
        CountingCalculation delta = new CountingCalculation(true);
        delta.initializeCostMatrix(allNodes(customers));
        TestPlan plan = new TestPlan("P", shapes(customers).getFirst());

        Run fullRun = closed(full, plan, TestPlan::withNodes, route -> true);
        Run deltaRun = closed(delta, plan, TestPlan::withNodes, route -> true);

        assertSameSearch(deltaRun, fullRun, "closed 2-opt");
        // every built candidate is recosted once, plus the input
        assertThat(full.planCosts).isEqualTo(fullRun.built() + 1);
        assertThat(delta.planCosts).isEqualTo(deltaRun.built() + 1);
        // with the capability exactly the improving candidates are built, and every one of them is accepted (the
        // checker accepts everything): one gate question per build
        assertThat(deltaRun.built()).isEqualTo(deltaRun.asked().size());
        assertThat(deltaRun.built() * 20).as("built %d of %d", deltaRun.built(), fullRun.built())
                .isLessThan(fullRun.built());

        Run fullOpen = open(full, plan.withNodes(shapes(customers).get(1)), TestPlan::withNodes, route -> true);
        Run deltaOpen = open(delta, plan.withNodes(shapes(customers).get(1)), TestPlan::withNodes, route -> true);
        assertSameSearch(deltaOpen, fullOpen, "open 2-opt");
        assertThat(deltaOpen.built()).isEqualTo(deltaOpen.asked().size());
        assertThat(deltaOpen.built() * 20).as("built %d of %d", deltaOpen.built(), fullOpen.built())
                .isLessThan(fullOpen.built());
    }

    @Test
    void aFixedCostPerPlanIsDetectedBeforeTheFirstCandidate() {
        Random random = new Random(41);
        List<TestNode> customers = customers(random, 8);
        MatrixCostCalculation fixedCost = new MatrixCostCalculation() {
            @Override
            public long calculateCost(TestPlan plan) {
                return super.calculateCost(plan) + 100;
            }
        }.declareEdgeAdditive();
        fixedCost.initializeCostMatrix(allNodes(customers));
        TestPlan plan = new TestPlan("P", shapes(customers).getFirst());

        assertThatThrownBy(() -> closed(fixedCost, plan, TestPlan::withNodes, route -> true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()")
                .hasMessageContaining("plan P costs");
        assertThatThrownBy(() -> open(fixedCost, plan, TestPlan::withNodes, route -> true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
    }

    @Test
    void aCostThatDependsOnTheOrderIsDetectedOnTheFirstBuiltCandidate() {
        Random random = new Random(42);
        List<TestNode> customers = customers(random, 8);
        List<String> input = codes(new TestPlan("P", shapes(customers).getFirst()));
        // every reordering costs one unit more than its edges: invisible on the input, wrong on every candidate
        MatrixCostCalculation hiddenCost = new MatrixCostCalculation() {
            @Override
            public long calculateCost(TestPlan plan) {
                return super.calculateCost(plan) + (codes(plan).equals(input) ? 0 : 1);
            }
        }.declareEdgeAdditive();
        hiddenCost.initializeCostMatrix(allNodes(customers));
        TestPlan plan = new TestPlan("P", shapes(customers).getFirst());
        RecordingChecker<TestPlan> checker = new RecordingChecker<>(route -> true);

        assertThatThrownBy(() -> new RecordingClosed<>(hiddenCost, checker, TestPlan::withNodes).apply(plan))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
        assertThatThrownBy(() -> new RecordingOpen<>(hiddenCost, checker, TestPlan::withNodes).apply(plan))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
        assertThat(checker.asked).as("no candidate reached the gate on a wrong cost").isEmpty();

        // without the declaration the same model is simply recosted, and the search runs
        MatrixCostCalculation undeclared = new MatrixCostCalculation() {
            @Override
            public long calculateCost(TestPlan p) {
                return super.calculateCost(p) + (codes(p).equals(input) ? 0 : 1);
            }
        };
        undeclared.initializeCostMatrix(allNodes(customers));
        assertThat(closed(undeclared, plan, TestPlan::withNodes, route -> true).asked()).isNotEmpty();
    }

    @Test
    void aHookThatBuildsAnotherOrderIsDetected() {
        Random random = new Random(43);
        List<TestNode> customers = customers(random, 8);
        MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
        delta.initializeCostMatrix(allNodes(customers));
        AbstractTwoOptAlgorithm<TestPlan, TestNode> wrongHook = new AbstractTwoOptAlgorithm<>(delta,
                new RecordingChecker<>(route -> true)) {
            @Override
            protected TestPlan twoOptSwap(TestPlan plan, int i, int j) {
                return plan.withNodes(calculateTwoOptSwap(plan, i, j - 1));   // one stop short
            }
        };

        assertThatThrownBy(() -> wrongHook.apply(new TestPlan("P", shapes(customers).getFirst())))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
    }

    @Test
    void routesWhosePrefixSumsOverflowAreEvaluatedInFull() {
        // the input route O, C0..C8, Z drives cheap forward cells; every cell against that order costs about
        // MAX / (n - 2), so the backward prefix sum overflows while no single candidate does
        List<TestNode> customers = customers(new Random(51), 9);
        List<TestNode> route = shapes(customers).getFirst();
        int n = route.size();
        long[][] costs = new long[n][n];
        Random random = new Random(52);
        for (int a = 0; a < n; a++) {
            for (int b = 0; b < n; b++) {
                costs[a][b] = b > a ? 1 + random.nextInt(20) : Long.MAX_VALUE / (n - 2);
            }
        }
        ExplicitMatrixCostCalculation full = new ExplicitMatrixCostCalculation(route, costs);
        ExplicitMatrixCostCalculation delta = new ExplicitMatrixCostCalculation(route, costs).declareEdgeAdditive();
        assertThat(RouteEdgeSums.of(delta, new CachedCostPlan("P", route), delta.calculateCost(
                new CachedCostPlan("P", route)))).as("no sums for this route").isNull();

        Run fullRun = open(full, new CachedCostPlan("P", route), CachedCostPlan::withNodes, r -> true);
        Run deltaRun = open(delta, new CachedCostPlan("P", route), CachedCostPlan::withNodes, r -> true);
        assertSameSearch(deltaRun, fullRun, "open 2-opt");
        assertThat(deltaRun.built()).as("every candidate evaluated in full").isEqualTo(fullRun.built());
    }

    @Test
    void candidatesWhoseSumOverflowsAreEvaluatedInFullAndFailAsWithoutTheCapability() {
        // cells between route neighbours are cheap, every other cell is above MAX / 2: a candidate with two new
        // junctions does not fit a long, whichever way it is summed
        List<TestNode> customers = customers(new Random(53), 6);
        List<TestNode> route = shapes(customers).getFirst();
        int n = route.size();
        long[][] costs = new long[n][n];
        for (int a = 0; a < n; a++) {
            for (int b = 0; b < n; b++) {
                costs[a][b] = Math.abs(b - a) == 1 ? 1 : Long.MAX_VALUE / 2 + 1;
            }
        }
        ExplicitMatrixCostCalculation full = new ExplicitMatrixCostCalculation(route, costs);
        ExplicitMatrixCostCalculation delta = new ExplicitMatrixCostCalculation(route, costs).declareEdgeAdditive();
        CachedCostPlan plan = new CachedCostPlan("P", route);
        RouteEdgeSums<CachedCostPlan, TestNode> sums = RouteEdgeSums.of(delta, plan, delta.calculateCost(plan));
        assertThat(sums).isNotNull();
        assertThat(sums.reversal(2, 5)).isEqualTo(RouteEdgeSums.UNKNOWN);

        assertThatThrownBy(() -> closed(full, new CachedCostPlan("P", route), CachedCostPlan::withNodes, r -> true))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> closed(delta, new CachedCostPlan("P", route), CachedCostPlan::withNodes, r -> true))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    void theSumsCostEveryCandidateLikeTheOracle() {
        Random random = new Random(61);
        List<TestNode> customers = customers(random, 7);
        MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 90, false);
        ExplicitMatrixCostCalculation calculation = oracle.calculation().declareEdgeAdditive();
        for (List<TestNode> route : shapes(customers)) {
            CachedCostPlan plan = new CachedCostPlan("P", route);
            RouteEdgeSums<CachedCostPlan, TestNode> sums = RouteEdgeSums.of(calculation, plan, oracle.cost(route));
            assertThat(sums).isNotNull();
            int end = route.getLast() == DEPOT ? route.size() - 1 : route.size();
            for (int i = 0; i < route.size(); i++) {
                for (int j = i + 2; j <= end; j++) {
                    List<TestNode> head = route.subList(0, i);
                    List<TestNode> segment = route.subList(i, j);
                    List<TestNode> tail = route.subList(j, end);
                    List<TestNode> rest = route.subList(end, route.size());
                    assertThat(sums.reversal(i, j)).as("reversal %d %d of %s", i, j, route)
                            .isEqualTo(oracle.cost(join(head, reversed(segment), route.subList(j, route.size()))));
                    assertThat(sums.relocation(i, j, end, false)).as("relocation %d %d of %s", i, j, route)
                            .isEqualTo(oracle.cost(join(head, tail, segment, rest)));
                    assertThat(sums.relocation(i, j, end, true)).as("relocation %d %d of %s", i, j, route)
                            .isEqualTo(oracle.cost(join(head, reversed(tail), segment, rest)));
                }
            }
        }
    }

    @Test
    void theRouteGateIsTheOnlyFeasibilityQuestion() {
        Random random = new Random(71);
        List<TestNode> customers = customers(random, 10);
        TestPlan plan = new TestPlan("P", shapes(customers).getFirst());
        for (boolean declared : List.of(false, true)) {
            MatrixCostCalculation model = declared ? new MatrixCostCalculation().declareEdgeAdditive()
                    : new MatrixCostCalculation();
            model.initializeCostMatrix(allNodes(customers));
            RecordingChecker<TestPlan> checker = new RecordingChecker<>(route -> true);
            List<List<String>> gated = new ArrayList<>();
            AbstractTwoOptAlgorithm<TestPlan, TestNode> closedSearch = new AbstractTwoOptAlgorithm<>(model, checker) {
                @Override
                protected TestPlan twoOptSwap(TestPlan p, int i, int j) {
                    return p.withNodes(calculateTwoOptSwap(p, i, j));
                }

                @Override
                protected boolean isRouteFeasible(TestPlan p) {
                    gated.add(codes(p));
                    return false;
                }
            };
            AbstractOpenTwoOptAlgorithm<TestPlan, TestNode> openSearch = new AbstractOpenTwoOptAlgorithm<>(model,
                    checker) {
                @Override
                protected TestPlan getPlan(TestPlan p, List<TestNode> nodes) {
                    return p.withNodes(nodes);
                }

                @Override
                protected boolean isRouteFeasible(TestPlan p) {
                    gated.add(codes(p));
                    return false;
                }
            };

            assertThat(codes(closedSearch.apply(plan))).isEqualTo(codes(plan));
            assertThat(codes(openSearch.apply(plan))).isEqualTo(codes(plan));
            assertThat(gated).as("cheaper candidates reach the gate").isNotEmpty();
            assertThat(gated).allSatisfy(route -> assertThat(PlanInvariants.referenceCost(byCode(plan.getNodes(),
                    route))).isLessThan(plan.getCost()));
            assertThat(checker.asked).as("an overriding gate replaces the checker").isEmpty();
        }
    }

    /**
     * What a search did: its result, its {@code supports(plan, i, j)} calls, the questions it asked the checker with
     * the answers, and the number of candidates it built.
     */
    private record Run(List<String> route, List<String> supports, List<String> asked, int built) {
    }

    /**
     * A checker that decides by a rule on the stop order and records every question with its answer.
     */
    private static final class RecordingChecker<P extends Planable<P, TestNode, ?>> implements FeasibilityChecker<P> {

        private final List<String> asked = new ArrayList<>();
        private final Predicate<List<String>> rule;

        RecordingChecker(Predicate<List<String>> rule) {
            this.rule = rule;
        }

        @Override
        public FeasibilityResult getResult(P plan) {
            boolean feasible = rule.test(codes(plan));
            asked.add(codes(plan) + (feasible ? "+" : "-"));
            return feasible ? FeasibilityResult.FEASIBLE : REFUSED;
        }

        @Override
        public String getMessage(String key, Object... params) {
            return key;
        }
    }

    /**
     * Closed 2-opt over any plan type that records its {@code supports} calls and counts the candidates it builds.
     */
    private static final class RecordingClosed<P extends Planable<P, TestNode, ?>>
            extends AbstractTwoOptAlgorithm<P, TestNode> {

        private final List<String> supportsCalls = new ArrayList<>();
        private final BiFunction<P, List<TestNode>, P> withNodes;
        private int built;

        RecordingClosed(PathCostCalculation<P, TestNode, ?> calculation, FeasibilityChecker<P> checker,
                BiFunction<P, List<TestNode>, P> withNodes) {
            super(calculation, checker);
            this.withNodes = withNodes;
        }

        @Override
        protected boolean supports(P plan, int i, int j) {
            supportsCalls.add(i + "," + j);
            return super.supports(plan, i, j);
        }

        @Override
        protected P twoOptSwap(P plan, int i, int j) {
            built++;
            return withNodes.apply(plan, calculateTwoOptSwap(plan, i, j));
        }
    }

    /**
     * Open 2-opt over any plan type that records its {@code supports} calls and counts the candidates it builds.
     */
    private static final class RecordingOpen<P extends Planable<P, TestNode, ?>>
            extends AbstractOpenTwoOptAlgorithm<P, TestNode> {

        private final List<String> supportsCalls = new ArrayList<>();
        private final BiFunction<P, List<TestNode>, P> withNodes;
        private int built;

        RecordingOpen(PathCostCalculation<P, TestNode, ?> calculation, FeasibilityChecker<P> checker,
                BiFunction<P, List<TestNode>, P> withNodes) {
            super(calculation, checker);
            this.withNodes = withNodes;
        }

        @Override
        protected boolean supports(P plan, int i, int j) {
            supportsCalls.add(i + "," + j);
            return super.supports(plan, i, j);
        }

        @Override
        protected P getPlan(P plan, List<TestNode> nodes) {
            built++;
            return withNodes.apply(plan, nodes);
        }
    }

    /**
     * Manhattan costs that count the whole-plan recosts.
     */
    private static final class CountingCalculation extends MatrixCostCalculation {

        private int planCosts;

        CountingCalculation(boolean edgeAdditive) {
            if (edgeAdditive) {
                declareEdgeAdditive();
            }
        }

        @Override
        public long calculateCost(TestPlan plan) {
            planCosts++;
            return super.calculateCost(plan);
        }
    }

}
