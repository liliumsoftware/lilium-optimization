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

import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedInsertion;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Insertion against an independent oracle, on explicit matrices (symmetric and asymmetric) and plans that cache their
 * cost.
 *
 * <p>The expected insertion is found here slot by slot from the node lists alone, each candidate route costed by
 * {@link MatrixOracle}: for every plan the cheapest slot between its movable stops (the earliest on ties), then the
 * plan with the smallest such delta (the first on ties). On an asymmetric matrix the delta of putting {@code x}
 * between {@code a} and {@code b} is {@code c(a, x) + c(x, b) − c(a, b)} with every edge in its own direction, and
 * with a cached cost the delta is only right if the probed copy was re-costed before {@code getCost()} was read.
 *
 * <p>The rows that declare {@code isEdgeAdditive()} run the same expectations against the delta evaluation.
 *
 * <p>The regret test pins that the regret of a customer is the <em>sum</em> of its gaps over all plans, on three plans
 * where the largest single gap would order the batch the other way round.
 */
class InsertionOracleTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);

    /**
     * The independent expectation: where {@code customer} goes and what it costs.
     */
    private record Expected(int plan, List<TestNode> route, long delta) {
    }

    private static Expected cheapestSlot(MatrixOracle oracle, List<CachedCostPlan> plans, TestNode customer) {
        Expected best = null;
        for (int p = 0; p < plans.size(); p++) {
            List<TestNode> route = plans.get(p).getNodes();
            int first = !route.isEmpty() && route.getFirst().getType() == Nodeable.Type.ORIGIN ? 1 : 0;
            int last = !route.isEmpty() && route.getLast().getType() == Nodeable.Type.DESTINATION ? route.size() - 1
                    : route.size();
            for (int slot = first; slot <= last; slot++) {
                List<TestNode> candidate = new ArrayList<>(route);
                candidate.add(slot, customer);
                long delta = oracle.cost(candidate) - oracle.cost(route);
                if (best == null || delta < best.delta()) {
                    best = new Expected(p, candidate, delta);
                }
            }
        }
        return best;
    }

    private static List<String> codes(List<TestNode> route) {
        return route.stream().map(TestNode::getCode).toList();
    }

    /**
     * Two or three plans of the three shapes over {@code pool}, each costed as a consumer's plans are.
     */
    private static List<CachedCostPlan> plans(Random random, List<TestNode> pool,
            ExplicitMatrixCostCalculation calculation) {
        List<CachedCostPlan> plans = new ArrayList<>();
        int next = 0;
        int planCount = 2 + random.nextInt(2);
        for (int p = 0; p < planCount; p++) {
            List<TestNode> route = new ArrayList<>();
            int shape = random.nextInt(3);
            if (shape != 2) {
                route.add(ORIGIN);
            }
            int stops = 1 + random.nextInt(3);
            for (int i = 0; i < stops; i++) {
                route.add(pool.get(next++));
            }
            if (shape != 1) {
                route.add(DEPOT);
            }
            CachedCostPlan plan = new CachedCostPlan("p" + p, route);
            calculation.calculateCost(plan);
            plans.add(plan);
        }
        return plans;
    }

    private static List<TestNode> customers(int count) {
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            customers.add(TestNode.customer("C" + i, i, 0));
        }
        return customers;
    }

    @ParameterizedTest
    @CsvSource({"21, true, false", "22, false, false", "23, false, false", "24, true, true", "25, false, true"})
    void theChosenSlotIsTheIndependentSlotBySlotMinimum(long seed, boolean symmetric, boolean edgeAdditive) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 80; trial++) {
            List<TestNode> pool = customers(10);
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(pool);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 30, symmetric);
            // with the capability declared the slots are priced from matrix cells first (delta evaluation)
            ExplicitMatrixCostCalculation calculation = edgeAdditive ? oracle.calculation().declareEdgeAdditive()
                    : oracle.calculation();
            List<CachedCostPlan> plans = plans(random, pool, calculation);
            TestNode customer = pool.get(9);
            Expected expected = cheapestSlot(oracle, plans, customer);
            CachedInsertion insertion = new CachedInsertion(calculation, CachedFeasibility.always(), false);

            InsertionCandidate<CachedCostPlan, TestNode> candidate = insertion.getBestInsertionCandidate(plans,
                    customer);

            assertThat(candidate.getOriginalPlan()).as("trial %d: plan chosen for %s", trial, plans)
                    .isSameAs(plans.get(expected.plan()));
            assertThat(candidate.getCandidatePlan().route()).as("trial %d: slot in %s", trial, plans)
                    .isEqualTo(codes(expected.route()));
            assertThat(candidate.getDeltaCost()).as("trial %d: delta", trial).isEqualTo(expected.delta());
            assertThat(candidate.getCandidatePlan().getCost()).as("the candidate was re-costed")
                    .isEqualTo(oracle.cost(expected.route()));

            assertThat(insertion.insert(plans, customer)).isTrue();
            assertThat(plans.get(expected.plan()).route()).isEqualTo(codes(expected.route()));
            oracle.assertCachedCostsAreTruthful(plans);
        }
    }

    @ParameterizedTest
    @CsvSource({"31, true, false", "32, false, false", "33, false, true"})
    void aCheapestBatchIsTheSequenceOfIndependentMinimaAndKeepsEveryCachedCostTruthful(long seed,
            boolean symmetric, boolean edgeAdditive) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 40; trial++) {
            List<TestNode> pool = customers(13);
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(pool);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 30, symmetric);
            // with the capability declared the slots are priced from matrix cells first (delta evaluation)
            ExplicitMatrixCostCalculation calculation = edgeAdditive ? oracle.calculation().declareEdgeAdditive()
                    : oracle.calculation();
            List<CachedCostPlan> plans = plans(random, pool, calculation);
            List<TestNode> batch = new ArrayList<>(pool.subList(9, 13));
            Collections.shuffle(batch, random);
            // the expectation: every customer of the batch, in batch order, at the independent minimum of that moment
            List<List<TestNode>> expectedRoutes = new ArrayList<>();
            plans.forEach(plan -> expectedRoutes.add(new ArrayList<>(plan.getNodes())));
            List<CachedCostPlan> simulated = new ArrayList<>(plans);
            for (TestNode customer : batch) {
                Expected expected = cheapestSlot(oracle, simulated, customer);
                expectedRoutes.set(expected.plan(), expected.route());
                simulated.set(expected.plan(), new CachedCostPlan("p" + expected.plan(), expected.route()));
            }

            List<TestNode> inserted = new CachedInsertion(calculation, CachedFeasibility.always(), false)
                    .insert(plans, batch);

            assertThat(inserted).as("trial %d", trial).containsExactlyElementsOf(batch);
            assertThat(plans).extracting(CachedCostPlan::route).as("trial %d", trial)
                    .containsExactlyElementsOf(expectedRoutes.stream().map(InsertionOracleTest::codes).toList());
            oracle.assertCachedCostsAreTruthful(plans);
            PlanInvariants.assertNoDuplicateCustomers(plans);
        }
    }

    @Test
    void theRegretOfACustomerIsTheSumOfItsGapsOverEveryPlanNotTheLargestGap() {
        // Three open plans O-P1, O-P2, O-P3 (c(O, Pk) = 10) and two customers. Every edge not listed costs 100, so
        // the cheapest slot of a plan is always behind its last stop and the delta is the edge from that stop:
        //             behind P1   behind P2   behind P3      gaps to the best      sum   largest
        //   X             5          15          15            0, 10, 10           20      10
        //   Y             5           5          20            0,  0, 15           15      15
        // By the sum X has more to lose and goes first, to P1. Y then has P1 at 100 (behind X, or between P1 and X:
        // 5 + 100 − 5), P2 at 5 and P3 at 20, and goes to P2. By the largest gap Y would go first and take P1, and X
        // would end up on P2.
        TestNode p1 = TestNode.customer("P1", 0, 0);
        TestNode p2 = TestNode.customer("P2", 0, 0);
        TestNode p3 = TestNode.customer("P3", 0, 0);
        TestNode x = TestNode.customer("X", 0, 0);
        TestNode y = TestNode.customer("Y", 0, 0);
        long[][] costs = {
                //  O   P1   P2   P3    X    Y
                {100, 10, 10, 10, 100, 100},
                {100, 100, 100, 100, 5, 5},
                {100, 100, 100, 100, 15, 5},
                {100, 100, 100, 100, 15, 20},
                {100, 100, 100, 100, 100, 100},
                {100, 100, 100, 100, 100, 100}};
        MatrixOracle oracle = new MatrixOracle(List.of(ORIGIN, p1, p2, p3, x, y), costs);
        ExplicitMatrixCostCalculation calculation = oracle.calculation();
        List<CachedCostPlan> plans = new ArrayList<>(List.of(CachedCostPlan.of("one", ORIGIN, p1),
                CachedCostPlan.of("two", ORIGIN, p2), CachedCostPlan.of("three", ORIGIN, p3)));
        plans.forEach(calculation::calculateCost);

        // Y is listed first, so the order of the result is the regret's, not the batch's
        List<TestNode> inserted = new CachedInsertion(calculation, CachedFeasibility.always(), true)
                .insert(plans, List.of(y, x));

        assertThat(inserted).extracting(TestNode::getCode).containsExactly("X", "Y");
        assertThat(plans).extracting(CachedCostPlan::route)
                .containsExactly(List.of("O", "P1", "X"), List.of("O", "P2", "Y"), List.of("O", "P3"));
        assertThat(oracle.totalCost(plans)).isEqualTo(15 + 15 + 10);
        oracle.assertCachedCostsAreTruthful(plans);
    }

}
