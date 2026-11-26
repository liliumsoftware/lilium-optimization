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
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedOrOpt;
import com.github.liliumsoftware.optimization.support.CachedTwoOptStar;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.SwitchableExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TailExchangeOracle;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The 2-opt* template against the brute-force {@link TailExchangeOracle} on tiny random instances over explicit
 * matrices (asymmetric and symmetric, non-metric), with plans that cache their cost: two to four routes of zero to four
 * customers, every route shape (origin and destination, origin only, destination only, neither) and two depots, a
 * capacity enforced by the resource assignment, optionally a feasibility rule and zones.
 *
 * <p>For every instance the result must: serve the same customers; leave every route with its own depot stops; never
 * cost more; carry truthful cached costs; leave the caller's plan objects untouched; be a <em>local optimum of the
 * 2-opt* neighbourhood</em> as the oracle enumerates it (no improving tail exchange whose routes fit a vehicle, pass
 * the feasibility rule and respect the zones, costed by {@link MatrixOracle}); and be identical, route for route,
 * whether the cost is declared edge-additive (O(1) evaluation) or not (every candidate built and recosted).
 */
@Timeout(20)
class TwoOptStarOracleTest {

    private static final int SEATS = 4;

    private static List<List<TestNode>> nodeLists(List<CachedCostPlan> plans) {
        return plans.stream().map(plan -> List.copyOf(plan.getNodes())).toList();
    }

    private static List<String> depotsOf(CachedCostPlan plan) {
        return plan.getNodes().stream().filter(node -> node.getType() != Nodeable.Type.CUSTOMER)
                .map(TestNode::getCode).toList();
    }

    @ParameterizedTest
    @CsvSource({"1, false, false, false", "2, true, false, false", "3, false, true, false", "4, false, false, true",
                "5, false, true, true", "6, true, true, true"})
    void theResultIsALocalOptimumOfTheTailExchangeNeighbourhood(long seed, boolean symmetric, boolean rule,
            boolean zones) {
        Random random = new Random(seed);
        int improved = 0;
        for (int trial = 0; trial < 40; trial++) {
            Instance instance = Instance.random(random, symmetric, zones);
            Predicate<List<TestNode>> feasible = route -> TailExchangeOracle.customers(route).size() <= SEATS
                    && (!rule || !instance.forbidden(route));
            FeasibilityChecker<CachedCostPlan> checker = rule
                    ? CachedFeasibility.when(plan -> !instance.forbidden(plan.getNodes()))
                    : CachedFeasibility.always();

            List<List<CachedCostPlan>> results = new ArrayList<>();
            for (boolean additive : new boolean[] {false, true}) {
                SwitchableExplicitMatrixCostCalculation calculation = instance.calculation(additive);
                List<CachedCostPlan> input = instance.plans(calculation);
                List<CachedCostPlan> snapshot = input.stream().map(CachedCostPlan::copy).toList();
                List<Long> cachedCosts = input.stream().map(CachedCostPlan::getCost).toList();
                List<CachedCostPlan> plans = new ArrayList<>(input);

                List<CachedCostPlan> result = new CachedTwoOptStar(calculation, instance.assignment(),
                        TwoOptStarTest.recosting(calculation), checker, 0).apply(plans);

                assertThat(input).as("caller's plans").isEqualTo(snapshot);
                assertThat(input.stream().map(CachedCostPlan::getCost).toList()).as("caller's cached costs")
                        .isEqualTo(cachedCosts);
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, instance.customers);
                for (CachedCostPlan plan : result) {
                    CachedCostPlan source = input.stream().filter(p -> p.getCode().equals(plan.getCode()))
                            .findFirst().orElseThrow();
                    assertThat(depotsOf(plan)).as("depots of %s", plan).isEqualTo(depotsOf(source));
                    assertThat(plan.getTrackable()).as("resource of %s", plan).isNotNull();
                }
                instance.oracle.assertCachedCostsAreTruthful(result);
                assertThat(instance.oracle.totalCost(result)).as("never worse")
                        .isLessThanOrEqualTo(instance.oracle.totalCost(input));
                List<List<TestNode>> routes = nodeLists(result);
                assertThat(TailExchangeOracle.improvingMove(routes, instance.oracle::cost, feasible,
                        (index, stop) -> calculation.isNeighbor(result.get(index).getZone(), stop.getZone()),
                        (first, second, i, j) -> true)).as("improving tail exchange of %s", result).isNull();
                improved += instance.oracle.totalCost(result) < instance.oracle.totalCost(input) ? 1 : 0;
                results.add(result);
            }
            assertThat(results.get(1)).as("edge-additive and recosting paths agree").isEqualTo(results.getFirst());
        }
        // random instances leave plenty to improve: a search that returned its input would not get here
        assertThat(improved).as("instances improved").isGreaterThan(25);
    }

    /**
     * With an Or-opt local search on the changed routes the result is still a local optimum of 2-opt* (the last pass
     * accepted nothing), and both evaluation paths still agree.
     */
    @ParameterizedTest
    @CsvSource({"21, false", "22, true"})
    void aRouteChangingLocalSearchKeepsTheGuarantees(long seed, boolean symmetric) {
        Random random = new Random(seed);
        for (int trial = 0; trial < 25; trial++) {
            Instance instance = Instance.random(random, symmetric, false);
            List<List<CachedCostPlan>> results = new ArrayList<>();
            for (boolean additive : new boolean[] {false, true}) {
                SwitchableExplicitMatrixCostCalculation calculation = instance.calculation(additive);
                List<CachedCostPlan> input = instance.plans(calculation);
                List<CachedCostPlan> result = new CachedTwoOptStar(calculation, instance.assignment(),
                        new CachedOrOpt(calculation, CachedFeasibility.always(), 2, true),
                        CachedFeasibility.always(), 0).apply(new ArrayList<>(input));
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, instance.customers);
                instance.oracle.assertCachedCostsAreTruthful(result);
                assertThat(TailExchangeOracle.improvingMove(nodeLists(result), instance.oracle::cost,
                        route -> TailExchangeOracle.customers(route).size() <= SEATS, (index, stop) -> true,
                        (first, second, i, j) -> true)).as("improving tail exchange of %s", result).isNull();
                results.add(result);
            }
            assertThat(results.get(1)).isEqualTo(results.getFirst());
        }
    }

    /**
     * One random tiny instance: two depots, two to four routes, at most {@link #SEATS} customers each.
     */
    private record Instance(MatrixOracle oracle, List<TestNode> customers, List<List<TestNode>> routes,
                            List<String> zones, boolean zoned, TestNode forbiddenA, TestNode forbiddenB) {

        private static final List<TestNode> DEPOTS = List.of(TestNode.origin("O1", 0, 0),
                TestNode.destination("D1", 0, 0), TestNode.origin("O2", 0, 0), TestNode.destination("D2", 0, 0));

        static Instance random(Random random, boolean symmetric, boolean zoned) {
            int routeCount = 2 + random.nextInt(3);
            List<TestNode> customers = new ArrayList<>();
            int customerCount = random.nextInt(routeCount * 3 + 1);
            for (int i = 0; i < customerCount; i++) {
                String zone = zoned ? (random.nextBoolean() ? "Z1" : "Z2") : "NoZone";
                customers.add(TestNode.customer("c" + i, zone, 0, 0, 1));
            }
            List<TestNode> nodes = new ArrayList<>(DEPOTS);
            nodes.addAll(customers);
            final MatrixOracle oracle = MatrixOracle.random(random, nodes, 50, symmetric);
            List<List<TestNode>> buckets = new ArrayList<>();
            for (int r = 0; r < routeCount; r++) {
                buckets.add(new ArrayList<>());
            }
            List<TestNode> shuffled = new ArrayList<>(customers);
            Collections.shuffle(shuffled, random);
            for (TestNode customer : shuffled) {
                int bucket = random.nextInt(routeCount);
                while (buckets.get(bucket).size() >= SEATS) {
                    bucket = (bucket + 1) % routeCount;
                }
                buckets.get(bucket).add(customer);
            }
            List<List<TestNode>> routes = new ArrayList<>();
            List<String> zones = new ArrayList<>();
            for (List<TestNode> bucket : buckets) {
                int depot = random.nextInt(2) * 2;
                int shape = random.nextInt(4);
                List<TestNode> route = new ArrayList<>();
                if (shape != 2 && shape != 3) {
                    route.add(DEPOTS.get(depot));
                }
                route.addAll(bucket);
                if (shape != 1 && shape != 3) {
                    route.add(DEPOTS.get(depot + 1));
                }
                routes.add(route);
                zones.add(zoned ? (random.nextBoolean() ? "Z1" : "Z2") : "NoZone");
            }
            TestNode forbiddenA = customers.size() < 2 ? null : customers.get(0);
            TestNode forbiddenB = customers.size() < 2 ? null : customers.get(1);
            return new Instance(oracle, customers, routes, zones, zoned, forbiddenA, forbiddenB);
        }

        /**
         * The feasibility rule of the instance: {@code c0} and {@code c1} must not share a route.
         */
        boolean forbidden(List<TestNode> route) {
            return forbiddenA != null && route.contains(forbiddenA) && route.contains(forbiddenB);
        }

        SwitchableExplicitMatrixCostCalculation calculation(boolean additive) {
            return zoned
                    ? SwitchableExplicitMatrixCostCalculation.of(oracle, additive, OptimizationType.LOCATION_ZONE,
                            Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2", "Z1")))
                    : SwitchableExplicitMatrixCostCalculation.of(oracle, additive);
        }

        CachedAssignment assignment() {
            return new CachedAssignment(List.of(new TestTrackable("T", SEATS, routes.size(), false)));
        }

        List<CachedCostPlan> plans(SwitchableExplicitMatrixCostCalculation calculation) {
            List<CachedCostPlan> plans = new ArrayList<>();
            for (int r = 0; r < routes.size(); r++) {
                CachedCostPlan plan = new CachedCostPlan("P" + r, routes.get(r), zones.get(r));
                calculation.calculateCost(plan);
                plans.add(plan);
            }
            assertThat(assignment().assign(plans)).isTrue();
            return plans;
        }
    }

}
