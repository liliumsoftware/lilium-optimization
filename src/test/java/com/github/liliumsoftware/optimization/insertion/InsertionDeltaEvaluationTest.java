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
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Delta evaluation of insertion under {@code CostCalculation#isEdgeAdditive()}: with the capability declared every
 * slot is first priced from three matrix cells, and only the slots whose delta beats the best feasible slot of their
 * plan so far are copied, recosted and wrapped. The result must be <em>identical</em> to probing every slot.
 *
 * <p>Each differential case runs a batch twice on equal plan lists, once over a cost model without the declaration and
 * once over an identical model with it, and compares the final plans, the inserted customers in insertion order, and
 * every question asked of the feasibility checker with its answer, in order. The cases cover cheapest and regret
 * insertion, symmetric Manhattan costs over {@link TestPlan}s and asymmetric non-metric explicit matrices over
 * {@link CachedCostPlan}s, plans with and without origin and destination, empty plans, restriction to plan indices,
 * and checkers that refuse slots (by load and by a hash of the stop order).
 */
@Timeout(20)
class InsertionDeltaEvaluationTest {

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

    private static List<String> codes(Planable<?, TestNode, ?> plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    private static List<List<String>> routes(List<? extends Planable<?, TestNode, ?>> plans) {
        return plans.stream().map(InsertionDeltaEvaluationTest::codes).toList();
    }

    private static List<TestNode> customers(Random random, int count) {
        List<TestNode> customers = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            customers.add(TestNode.customer("C" + k, random.nextInt(100) - 50, random.nextInt(100) - 50));
        }
        return customers;
    }

    private static List<TestNode> allNodes(List<TestNode> customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
        nodes.addAll(customers);
        return nodes;
    }

    /**
     * Routes over {@code routed}, in random shapes (origin and destination, origin only, destination only, neither)
     * and lengths; one of them may be empty.
     */
    private static List<List<TestNode>> routesOf(Random random, List<TestNode> routed) {
        List<List<TestNode>> routes = new ArrayList<>();
        int next = 0;
        while (next < routed.size() || routes.size() < 2) {
            int shape = random.nextInt(4);
            List<TestNode> route = new ArrayList<>();
            if (shape < 2) {
                route.add(ORIGIN);
            }
            int stops = Math.min(routed.size() - next, random.nextInt(8));
            route.addAll(routed.subList(next, next + stops));
            next += stops;
            if (shape % 2 == 0) {
                route.add(DEPOT);
            }
            routes.add(route);
        }
        return routes;
    }

    /**
     * The feasibility rules: at most {@code k} customers per plan, and refusing a deterministic third of the routes.
     */
    private static Predicate<List<String>> rule(int kind) {
        return switch (kind) {
            case 0 -> route -> true;
            case 1 -> route -> route.stream().filter(code -> code.startsWith("C")).count() <= 6;
            default -> route -> Math.floorMod(route.hashCode(), 3) != 0;
        };
    }

    private static <P extends Planable<P, TestNode, ?>> Run run(PathCostCalculation<P, TestNode, ?> calculation,
            List<P> plans, List<TestNode> batch, boolean regret, Predicate<List<String>> rule, int... index) {
        RecordingChecker<P> checker = new RecordingChecker<>(rule);
        RecordingInsertion<P> insertion = new RecordingInsertion<>(calculation, checker, regret);
        List<P> target = new ArrayList<>(plans);
        List<TestNode> inserted = insertion.insert(target, batch, index);
        return new Run(routes(target), inserted.stream().map(TestNode::getCode).toList(), checker.asked,
                insertion.probes);
    }

    private static void assertSameInsertion(Run delta, Run full, String what) {
        assertThat(delta.routes()).as("plans after %s", what).isEqualTo(full.routes());
        assertThat(delta.inserted()).as("insertion order of %s", what).isEqualTo(full.inserted());
        assertThat(delta.asked()).as("feasibility questions and answers of %s", what).isEqualTo(full.asked());
        assertThat(delta.probes()).as("slots probed by %s", what).isLessThanOrEqualTo(full.probes());
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6})
    void manhattanBatchesAreIdenticalWithAndWithoutTheCapability(long seed) {
        Random random = new Random(seed);
        int probes = 0;
        int fullProbes = 0;
        for (int trial = 0; trial < 4; trial++) {
            List<TestNode> customers = customers(random, 6 + random.nextInt(20));
            MatrixCostCalculation full = new MatrixCostCalculation();
            full.initializeCostMatrix(allNodes(customers));
            MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
            delta.initializeCostMatrix(allNodes(customers));
            int routed = customers.size() * 2 / 3;
            List<TestPlan> plans = new ArrayList<>();
            for (List<TestNode> route : routesOf(random, customers.subList(0, routed))) {
                plans.add(new TestPlan("P" + plans.size(), route));
            }
            List<TestNode> batch = new ArrayList<>(customers.subList(routed, customers.size()));
            Collections.shuffle(batch, random);
            for (boolean regret : List.of(false, true)) {
                for (int kind = 0; kind < 3; kind++) {
                    String what = "seed " + seed + " regret " + regret + " rule " + kind + " " + routes(plans);
                    Run fullRun = run(full, plans, batch, regret, rule(kind));
                    Run deltaRun = run(delta, plans, batch, regret, rule(kind));
                    assertSameInsertion(deltaRun, fullRun, what);
                    probes += deltaRun.probes();
                    fullProbes += fullRun.probes();
                }
                Run fullRestricted = run(full, plans, batch, regret, rule(1), plans.size() - 1, 0);
                Run deltaRestricted = run(delta, plans, batch, regret, rule(1), plans.size() - 1, 0);
                assertSameInsertion(deltaRestricted, fullRestricted, "restricted to two plans, seed " + seed);
            }
        }
        // short routes: few slots to skip, but still a clear saving
        assertThat(probes).as("slots probed with the capability").isLessThan(fullProbes * 3 / 4);
    }

    @ParameterizedTest
    @ValueSource(longs = {11, 12, 13, 14, 15, 16})
    void asymmetricBatchesAreIdenticalWithAndWithoutTheCapability(long seed) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 4; trial++) {
            List<TestNode> customers = customers(random, 6 + random.nextInt(14));
            MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 60, false);
            ExplicitMatrixCostCalculation full = oracle.calculation();
            ExplicitMatrixCostCalculation delta = oracle.calculation().declareEdgeAdditive();
            int routed = customers.size() * 2 / 3;
            List<CachedCostPlan> plans = new ArrayList<>();
            for (List<TestNode> route : routesOf(random, customers.subList(0, routed))) {
                CachedCostPlan plan = new CachedCostPlan("P" + plans.size(), route);
                full.calculateCost(plan);   // the caller's plans carry their true cost
                plans.add(plan);
            }
            List<TestNode> batch = new ArrayList<>(customers.subList(routed, customers.size()));
            Collections.shuffle(batch, random);
            for (boolean regret : List.of(false, true)) {
                for (int kind = 0; kind < 3; kind++) {
                    String what = "seed " + seed + " regret " + regret + " rule " + kind + " " + routes(plans);
                    Run fullRun = run(full, plans, batch, regret, rule(kind));
                    Run deltaRun = run(delta, plans, batch, regret, rule(kind));
                    assertSameInsertion(deltaRun, fullRun, what);
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {21, 22, 23})
    void theChosenSlotIsTheBruteForceCheapestFeasibleSlot(long seed) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 40; trial++) {
            List<TestNode> customers = customers(random, 4 + random.nextInt(10));
            MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 40, false);
            ExplicitMatrixCostCalculation delta = oracle.calculation().declareEdgeAdditive();
            List<CachedCostPlan> plans = new ArrayList<>();
            for (List<TestNode> route : routesOf(random, customers.subList(0, customers.size() - 1))) {
                CachedCostPlan plan = new CachedCostPlan("P" + plans.size(), route);
                delta.calculateCost(plan);
                plans.add(plan);
            }
            TestNode customer = customers.getLast();
            Predicate<List<String>> rule = rule(2);

            // every slot of every plan, costed by the oracle; the first strict minimum among the feasible ones
            Long best = null;
            List<String> bestRoute = null;
            for (CachedCostPlan plan : plans) {
                List<TestNode> route = plan.getNodes();
                int first = !route.isEmpty() && route.getFirst() == ORIGIN ? 1 : 0;
                int last = !route.isEmpty() && route.getLast() == DEPOT ? route.size() - 1 : route.size();
                for (int slot = first; slot <= last; slot++) {
                    List<TestNode> candidate = new ArrayList<>(route);
                    candidate.add(slot, customer);
                    long cost = oracle.cost(candidate) - oracle.cost(route);
                    List<String> codes = candidate.stream().map(TestNode::getCode).toList();
                    if (rule.test(codes) && (best == null || cost < best)) {
                        best = cost;
                        bestRoute = codes;
                    }
                }
            }

            InsertionCandidate<CachedCostPlan, TestNode> chosen = new RecordingInsertion<>(delta,
                    new RecordingChecker<>(rule), false).getBestInsertionCandidate(plans, customer);
            if (best == null) {
                assertThat(chosen).as("trial %d: no feasible slot", trial).isNull();
            } else {
                assertThat(chosen.getDeltaCost()).as("trial %d: delta", trial).isEqualTo(best);
                assertThat(chosen.getCandidatePlan().route()).as("trial %d: slot", trial).isEqualTo(bestRoute);
                assertThat(chosen.getCandidatePlan().getCost()).as("re-costed")
                        .isEqualTo(oracle.cost(chosen.getCandidatePlan()));
            }
        }
    }

    @Test
    void onlySlotsThatBeatTheBestFeasibleSlotAreProbed() {
        Random random = new Random(31);
        List<TestNode> customers = customers(random, 121);
        MatrixCostCalculation full = new MatrixCostCalculation();
        full.initializeCostMatrix(allNodes(customers));
        MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
        delta.initializeCostMatrix(allNodes(customers));
        List<TestPlan> plans = new ArrayList<>();
        for (int p = 0; p < 4; p++) {
            List<TestNode> route = new ArrayList<>(List.of(ORIGIN));
            route.addAll(customers.subList(p * 30, p * 30 + 30));
            route.add(DEPOT);
            plans.add(new TestPlan("P" + p, route));
        }
        List<TestNode> batch = List.of(customers.getLast());

        Run fullRun = run(full, plans, batch, false, rule(0));
        Run deltaRun = run(delta, plans, batch, false, rule(0));

        assertSameInsertion(deltaRun, fullRun, "one customer into four plans of 30");
        assertThat(fullRun.probes()).as("every slot").isEqualTo(4 * 31);
        // an accepting checker is asked exactly for the probed slots
        assertThat(deltaRun.probes()).isEqualTo(deltaRun.asked().size());
        assertThat(deltaRun.probes() * 5).as("probed %d of %d", deltaRun.probes(), fullRun.probes())
                .isLessThan(fullRun.probes());
    }

    @Test
    void aResourceDependentCostIsDetected() {
        Random random = new Random(41);
        List<TestNode> customers = customers(random, 6);
        MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
        delta.initializeCostMatrix(allNodes(customers));
        TestPlan slow = new TestPlan("P", new ArrayList<>(List.of(ORIGIN, customers.get(0), customers.get(1), DEPOT)));
        slow.setCostMultiplier(2);   // getCost() is twice the edge sum: the capability does not hold

        assertThatThrownBy(() -> run(delta, List.of(slow), List.of(customers.get(2)), false, rule(0)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()")
                .hasMessageContaining("inserting C2");

        MatrixCostCalculation undeclared = new MatrixCostCalculation();
        undeclared.initializeCostMatrix(allNodes(customers));
        assertThat(run(undeclared, List.of(slow), List.of(customers.get(2)), false, rule(0)).inserted())
                .containsExactly("C2");
    }

    @Test
    void aStaleCachedCostIsDetected() {
        Random random = new Random(42);
        List<TestNode> customers = customers(random, 6);
        MatrixOracle oracle = MatrixOracle.random(random, allNodes(customers), 30, false);
        ExplicitMatrixCostCalculation delta = oracle.calculation().declareEdgeAdditive();
        CachedCostPlan stale = new CachedCostPlan("P", List.of(ORIGIN, customers.get(0), customers.get(1), DEPOT));
        stale.setCost(1);   // never refreshed

        assertThatThrownBy(() -> run(delta, List.of(stale), List.of(customers.get(2)), false, rule(0)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
    }

    @Test
    void aCandidateThatRanksByAnotherDeltaIsDetected() {
        Random random = new Random(43);
        List<TestNode> customers = customers(random, 6);
        MatrixCostCalculation delta = new MatrixCostCalculation().declareEdgeAdditive();
        delta.initializeCostMatrix(allNodes(customers));
        AbstractInsertionAlgorithm<TestPlan, TestNode, InsertionCandidate<TestPlan, TestNode>> penalized =
                new RecordingInsertion<>(delta, new RecordingChecker<>(rule(0)), false) {
                    @Override
                    protected InsertionCandidate<TestPlan, TestNode> createInsertionCandidate(TestPlan originalPlan,
                            TestPlan candidatePlan, TestNode node) {
                        return new InsertionCandidate<>(originalPlan, candidatePlan, node) {
                            @Override
                            public long getDeltaCost() {
                                return super.getDeltaCost() + 7;
                            }
                        };
                    }
                };
        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("P", List.of(ORIGIN, customers.get(0), DEPOT))));

        assertThatThrownBy(() -> penalized.insert(plans, customers.get(1)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("isEdgeAdditive()");
    }

    @Test
    void theRouteGateIsTheOnlyFeasibilityQuestion() {
        Random random = new Random(51);
        List<TestNode> customers = customers(random, 8);
        for (boolean declared : List.of(false, true)) {
            MatrixCostCalculation model = declared ? new MatrixCostCalculation().declareEdgeAdditive()
                    : new MatrixCostCalculation();
            model.initializeCostMatrix(allNodes(customers));
            RecordingChecker<TestPlan> checker = new RecordingChecker<>(rule(0));
            List<List<String>> gated = new ArrayList<>();
            RecordingInsertion<TestPlan> insertion = new RecordingInsertion<>(model, checker, false) {
                @Override
                protected boolean isRouteFeasible(TestPlan plan) {
                    gated.add(codes(plan));
                    return plan.getNodes().indexOf(customers.getLast()) != 1;   // never right behind the origin
                }
            };
            List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("P", join(List.of(ORIGIN),
                    customers.subList(0, 7), List.of(DEPOT)))));

            assertThat(insertion.insert(plans, customers.getLast())).isTrue();
            assertThat(plans.getFirst().getNodes().indexOf(customers.getLast())).isNotEqualTo(1);
            assertThat(gated).as("probed slots reach the gate").isNotEmpty();
            assertThat(checker.asked).as("an overriding gate replaces the checker").isEmpty();
            assertThat(PlanInvariants.referenceCost(plans.getFirst().getNodes())).isPositive();
        }
    }

    @SafeVarargs
    private static List<TestNode> join(List<TestNode>... parts) {
        List<TestNode> route = new ArrayList<>();
        for (List<TestNode> part : parts) {
            route.addAll(part);
        }
        return route;
    }

    /**
     * What a batch did: the plans afterwards, the inserted customers in order, the questions asked of the checker
     * with their answers, and the number of slots probed (copied, recosted and wrapped).
     */
    private record Run(List<List<String>> routes, List<String> inserted, List<String> asked, int probes) {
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
     * Insertion over any plan type with the library's own candidate, counting the probed slots.
     */
    private static class RecordingInsertion<P extends Planable<P, TestNode, ?>>
            extends AbstractInsertionAlgorithm<P, TestNode, InsertionCandidate<P, TestNode>> {

        private int probes;

        RecordingInsertion(PathCostCalculation<P, TestNode, ?> calculation, FeasibilityChecker<P> checker,
                boolean regret) {
            super(calculation, checker, regret);
        }

        @Override
        protected InsertionCandidate<P, TestNode> createEmptyInsertionCandidate(P originalPlan, TestNode node) {
            return new InsertionCandidate<>(originalPlan, node);
        }

        @Override
        protected InsertionCandidate<P, TestNode> createInsertionCandidate(P originalPlan, P candidatePlan,
                TestNode node) {
            probes++;
            return new InsertionCandidate<>(originalPlan, candidatePlan, node);
        }
    }

}
