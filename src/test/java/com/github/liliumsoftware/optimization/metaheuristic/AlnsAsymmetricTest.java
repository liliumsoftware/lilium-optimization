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

import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedClarkeWright;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedInsertion;
import com.github.liliumsoftware.optimization.support.CachedTwoOpt;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AbstractAlnsAlgorithm} on random asymmetric, non-metric cost matrices with plans that cache their cost
 * ({@link CachedCostPlan}, {@link ExplicitMatrixCostCalculation}): every cached cost of the result is the cost of its
 * stops by the independent {@link MatrixOracle}, the result is never more expensive than its Clarke-Wright input and
 * never cheaper than the brute-force optimum. A cost that is not edge-additive makes worst removal re-cost copies.
 *
 * <p>Measured with these 20 seeds and 150 iterations (five to seven customers, every customer served in all 20):
 * Clarke-Wright with 2-opt is optimal in 9, ALNS in 16.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AlnsAsymmetricTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);
    private static final int ITERATIONS = 150;

    /**
     * The search over cached plans, with a cheapest and a regret repair limited to {@code capacity} customers, 2-opt,
     * and new routes {@code [O, Z]} that are costed when they are created, as a consumer caching costs must do.
     */
    private static AbstractAlnsAlgorithm<CachedCostPlan, TestNode> alns(
            PathCostCalculation<CachedCostPlan, TestNode, ?> calculation, CachedAssignment assignment, int capacity,
            long seed) {
        CachedFeasibility fits = CachedFeasibility.when(plan -> plan.getCustomerCount() <= capacity);
        List<CachedInsertion> repairs = List.of(new CachedInsertion(calculation, fits, false),
                new CachedInsertion(calculation, fits, true));
        AlnsParameters parameters = AlnsParameters.defaults().withSeed(seed)
                .withIterations(ITERATIONS, Integer.MAX_VALUE).withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING,
                        0.05, AlnsParameters.geometricCoolingRate(0.002, ITERATIONS));
        return new AbstractAlnsAlgorithm<>(calculation, assignment,
                new CachedTwoOpt(calculation, CachedFeasibility.always()), repairs, parameters) {
            @Override
            protected CachedCostPlan newPlan(List<CachedCostPlan> plans) {
                int number = 1;
                while (hasCode(plans, "new-" + number)) {
                    number++;
                }
                CachedCostPlan plan = CachedCostPlan.of("new-" + number, ORIGIN, DEPOT);
                costCalculation.calculateCost(plan);
                return plan;
            }
        };
    }

    private static boolean hasCode(List<CachedCostPlan> plans, String code) {
        return plans.stream().anyMatch(plan -> plan.getCode().equals(code));
    }

    @Test
    void cachedCostsStayTruthfulAndTheResultLiesBetweenTheOptimumAndTheInput() {
        int complete = 0;
        int startOptimal = 0;
        int alnsOptimal = 0;
        for (long seed = 1; seed <= 20; seed++) {
            Random random = new Random(seed);
            int customerCount = 5 + random.nextInt(3);
            int capacity = 2 + random.nextInt(3);
            int vehicles = (customerCount + capacity - 1) / capacity + random.nextInt(2);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                customers.add(TestNode.customer("C" + i, 0, 0, 1));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 100, false);
            ExplicitMatrixCostCalculation calculation = oracle.calculation();
            CachedAssignment assignment = new CachedAssignment(List.of(new TestTrackable("T", capacity, vehicles,
                    false)));
            List<CachedCostPlan> start = new ArrayList<>(new CachedClarkeWright(calculation, assignment,
                    new CachedTwoOpt(calculation, CachedFeasibility.always()), DEPOT).plan(ORIGIN, customers));
            if (PlanInvariants.customersOf(start).size() != customerCount) {
                continue;
            }
            complete++;
            final long startCost = oracle.totalCost(start);

            List<CachedCostPlan> result = alns(calculation, assignment, capacity, seed)
                    .apply(new ArrayList<>(start));

            PlanInvariants.assertValidSolution(result, ORIGIN, DEPOT, customers);
            PlanInvariants.assertEveryPlanHasTrackable(result);
            PlanInvariants.assertNoEmptyPlans(result);
            oracle.assertCachedCostsAreTruthful(result);
            long optimum = oracle.cheapestPartition(ORIGIN, customers, DEPOT, vehicles, capacity);
            long cost = oracle.totalCost(result);
            assertThat(cost).as("seed %d", seed).isLessThanOrEqualTo(startCost).isGreaterThanOrEqualTo(optimum);
            startOptimal += startCost == optimum ? 1 : 0;
            alnsOptimal += cost == optimum ? 1 : 0;
        }
        assertThat(complete).as("instances with every customer served; optimal: start %d, ALNS %d", startOptimal,
                alnsOptimal).isEqualTo(20);
    }

    @Test
    void everyDestroyOperatorRecostsTheCopiesItShortens() {
        Random random = new Random(7);
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            customers.add(TestNode.customer("C" + i, 0, 0, 1));
        }
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
        nodes.addAll(customers);
        MatrixOracle oracle = MatrixOracle.random(random, nodes, 100, false);
        ExplicitMatrixCostCalculation calculation = oracle.calculation();
        CachedAssignment assignment = new CachedAssignment(List.of(new TestTrackable("T", 3, 3, false)));
        List<CachedCostPlan> plans = new ArrayList<>(new CachedClarkeWright(calculation, assignment,
                new CachedTwoOpt(calculation, CachedFeasibility.always()), DEPOT).plan(ORIGIN, customers));
        oracle.assertCachedCostsAreTruthful(plans);
        AbstractAlnsAlgorithm<CachedCostPlan, TestNode> alns = alns(calculation, assignment, 3, 1);

        for (AlnsDestroyOperator operator : AlnsDestroyOperator.values()) {
            List<CachedCostPlan> destroyed = new ArrayList<>(plans);
            List<TestNode> removed = alns.destroy(operator, destroyed, 4, new Random(3));

            assertThat(removed).as("%s", operator).hasSizeGreaterThanOrEqualTo(4);
            oracle.assertCachedCostsAreTruthful(destroyed);
            oracle.assertCachedCostsAreTruthful(plans);
        }
    }

    @Test
    void greedyWorstRemovalRecostsARouteBetweenItsPicks() {
        // Without the edge-additive capability the saving of a stop is the cached cost of its route minus the cost of
        // a copy without it, so a route that lost a stop must be re-costed before the next pick. With a huge
        // randomness exponent worst removal always takes the head of its ranking; the oracle recomputes every saving
        // from the matrix, ties to the earlier route and position.
        for (long seed = 1; seed <= 20; seed++) {
            Random random = new Random(seed);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                customers.add(TestNode.customer("C" + i, 0, 0, 1));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 100, false);
            ExplicitMatrixCostCalculation calculation = oracle.calculation();
            List<List<TestNode>> routes = new ArrayList<>();
            List<CachedCostPlan> plans = new ArrayList<>();
            for (int from = 0; from < customers.size(); from += 3) {
                List<TestNode> route = new ArrayList<>(List.of(ORIGIN));
                route.addAll(customers.subList(from, from + 3));
                route.add(DEPOT);
                routes.add(route);
                CachedCostPlan plan = new CachedCostPlan("r" + plans.size(), new ArrayList<>(route));
                calculation.calculateCost(plan);
                plans.add(plan);
            }
            AbstractAlnsAlgorithm<CachedCostPlan, TestNode> alns = new AbstractAlnsAlgorithm<>(calculation,
                    new CachedAssignment(List.of(new TestTrackable("T", 3, 3, false))), null,
                    List.of(new CachedInsertion(calculation, CachedFeasibility.always(), false)),
                    AlnsParameters.defaults().withRandomness(1e9, 6)) {
            };

            List<String> removed = alns.destroy(AlnsDestroyOperator.WORST, plans, 5, new Random(1)).stream()
                    .map(TestNode::getCode).toList();

            List<String> expected = new ArrayList<>();
            for (int k = 0; k < 5; k++) {
                long best = Long.MIN_VALUE;
                int bestRoute = -1;
                int bestPosition = -1;
                for (int r = 0; r < routes.size(); r++) {
                    List<TestNode> route = routes.get(r);
                    for (int j = 1; j < route.size() - 1; j++) {
                        List<TestNode> without = new ArrayList<>(route);
                        without.remove(j);
                        long saving = oracle.cost(route) - oracle.cost(without);
                        if (saving > best) {
                            best = saving;
                            bestRoute = r;
                            bestPosition = j;
                        }
                    }
                }
                expected.add(routes.get(bestRoute).remove(bestPosition).getCode());
            }
            assertThat(removed).as("seed %d", seed).isEqualTo(expected);
            oracle.assertCachedCostsAreTruthful(plans);
        }
    }

}
