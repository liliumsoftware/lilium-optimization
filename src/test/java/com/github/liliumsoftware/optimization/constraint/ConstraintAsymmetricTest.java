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

package com.github.liliumsoftware.optimization.constraint;

import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.CachedClarkeWright;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedInsertion;
import com.github.liliumsoftware.optimization.support.CachedOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.CachedOrOpt;
import com.github.liliumsoftware.optimization.support.CachedTwoOpt;
import com.github.liliumsoftware.optimization.support.CachedTwoOptStar;
import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Capacity and time windows on an <em>asymmetric</em> travel matrix (Manhattan plus a random surcharge of up to half
 * the distance, drawn separately for each direction, so {@code a -> b} and {@code b -> a} differ and reversing a
 * stretch changes both its cost and its arrival times). The rules read the same directed cells as the cost
 * ({@link MatrixOracle#edge}); the plans cache their cost ({@link CachedCostPlan}), so the results are also checked for
 * truthful costs.
 *
 * <p>Covered here, because only these algorithms have fixtures over {@link CachedCostPlan}: Clarke-Wright (with a
 * window-checked 2-opt as its local search), cheapest and regret insertion, 2-opt, open 2-opt, Or-opt and 2-opt*.
 * Exchange, relocate, destroy-repair, merge, un-merge, balance, k-medoids and ALNS are covered by the other constraint
 * tests on the symmetric Manhattan cost of {@code TestPlan} only.
 */
@Timeout(30)
class ConstraintAsymmetricTest {

    private static final int SEEDS = 3;
    private static final int CUSTOMERS = 10;
    private static final int[] CAPACITIES = {10, 15, 25};

    @ParameterizedTest(name = "closed={0}, edgeAdditive={1}")
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void everyCachedFixtureRespectsCapacityAndWindowsOnAnAsymmetricMatrix(boolean closed, boolean edgeAdditive) {
        long unwiredViolations = 0;
        Set<String> improvedBy = new HashSet<>();
        for (long seed = 1; seed <= SEEDS; seed++) {
            Scenario scenario = new Scenario(seed, closed, edgeAdditive);
            List<CachedCostPlan> constructed = scenario.clarkeWright(true);
            scenario.validate(constructed, scenario.customers, true);

            List<CachedCostPlan> unwired = scenario.clarkeWright(false);
            unwiredViolations += scenario.model.violatingRoutes(unwired);

            // the improvement operators start from the gated construction with each route in its worst feasible order
            List<CachedCostPlan> input = scenario.worstFeasibleOrders(constructed);
            Map<String, Function<FeasibilityChecker<CachedCostPlan>, LocalSearchAlgorithm<CachedCostPlan>>> searches =
                    Map.of("2-opt", checker -> closed ? new CachedTwoOpt(scenario.calculation, checker)
                                    : new CachedOpenTwoOpt(scenario.calculation, checker),
                            "or-opt", checker -> new CachedOrOpt(scenario.calculation, checker, 3, true));
            for (Map.Entry<String, Function<FeasibilityChecker<CachedCostPlan>,
                    LocalSearchAlgorithm<CachedCostPlan>>> search : searches.entrySet()) {
                List<CachedCostPlan> result = new ArrayList<>(input.stream().map(CachedCostPlan::copy).toList());
                result.replaceAll(search.getValue().apply(scenario.checker())::apply);
                scenario.validate(result, scenario.customers, false);
                if (scenario.oracle.totalCost(result) < scenario.oracle.totalCost(input)) {
                    improvedBy.add(search.getKey());
                }
                List<CachedCostPlan> free = new ArrayList<>(input.stream().map(CachedCostPlan::copy).toList());
                free.replaceAll(search.getValue().apply(CachedFeasibility.always())::apply);
                unwiredViolations += scenario.model.violatingRoutes(free);
            }

            for (boolean regret : new boolean[] {false, true}) {
                scenario.insertion(constructed, regret, scenario.checker());
                unwiredViolations += scenario.model.violatingRoutes(
                        scenario.insertion(constructed, regret, CachedFeasibility.always()));
            }

            List<CachedCostPlan> starInput = new ArrayList<>(input.stream().map(CachedCostPlan::copy).toList());
            List<CachedCostPlan> star = new CachedTwoOptStar(scenario.calculation,
                    scenario.assignment(ConstraintAssignment.Scope.UNIT),
                    closed ? new CachedTwoOpt(scenario.calculation, scenario.checker())
                            : new CachedOpenTwoOpt(scenario.calculation, scenario.checker()),
                    scenario.checker(), 3).apply(starInput);
            scenario.validate(star, scenario.customers, false);
            if (scenario.oracle.totalCost(star) < scenario.oracle.totalCost(input)) {
                improvedBy.add("2-opt*");
            }
            List<CachedCostPlan> freeInput = new ArrayList<>(input.stream().map(CachedCostPlan::copy).toList());
            List<CachedCostPlan> freeStar = new CachedTwoOptStar(scenario.calculation,
                    scenario.assignment(ConstraintAssignment.Scope.NONE), scenario.calculation.recostingLocalSearch(),
                    CachedFeasibility.always(), 3).apply(freeInput);
            unwiredViolations += scenario.model.violatingRoutes(freeStar);
        }
        // on closed routes 2-opt* finds no feasible tail exchange on these seeds (it does on open ones)
        assertThat(improvedBy).as("operators that found a feasible improvement")
                .contains(closed ? new String[] {"2-opt", "or-opt"} : new String[] {"2-opt", "or-opt", "2-opt*"});
        assertThat(unwiredViolations).as("routes the unwired runs break").isPositive();
    }

    /**
     * One seeded asymmetric instance with its rules and collaborators.
     */
    private static final class Scenario {

        private final TestNode origin = TestNode.origin("O", 0, 0);
        private final TestNode destination;
        private final List<TestNode> customers = new ArrayList<>();
        private final List<TestTrackable> fleet = new ArrayList<>();
        private final MatrixOracle oracle;
        private final ExplicitMatrixCostCalculation calculation;
        private final ConstraintModel model;

        Scenario(long seed, boolean closed, boolean edgeAdditive) {
            Random random = new Random(seed);
            destination = closed ? TestNode.destination("D", 0, 0) : null;
            for (int i = 0; i < CUSTOMERS; i++) {
                customers.add(TestNode.customer(String.format("C%02d", i), random.nextInt(201) - 100,
                        random.nextInt(201) - 100, 1 + random.nextInt(9)));
            }
            for (int i = 0; i < CUSTOMERS / 2; i++) {
                fleet.add(new TestTrackable(String.format("T%02d", i), CAPACITIES[i % 3]));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(origin));
            nodes.addAll(customers);
            if (destination != null) {
                nodes.add(destination);
            }
            long[][] costs = new long[nodes.size()][nodes.size()];
            for (int i = 0; i < nodes.size(); i++) {
                for (int j = 0; j < nodes.size(); j++) {
                    long manhattan = PlanInvariants.edgeCost(nodes.get(i), nodes.get(j));
                    costs[i][j] = manhattan + random.nextInt((int) manhattan / 2 + 1);
                }
            }
            oracle = new MatrixOracle(nodes, costs);
            calculation = oracle.calculation(edgeAdditive);
            ConstraintModel timing = new ConstraintModel().withTravel(oracle::edge);
            Map<String, Long> service = new HashMap<>();
            Map<String, long[]> windows = new HashMap<>();
            for (TestNode customer : customers) {
                service.put(customer.getCode(), 5L + random.nextInt(11));
                long earliest = random.nextInt(500);
                long latest = Math.max(earliest + 60 + random.nextInt(141), timing.travel(origin, customer) + 30);
                windows.put(customer.getCode(), new long[] {earliest, latest});
            }
            model = new ConstraintModel().withTravel(oracle::edge).withDemandCapacity(fleet)
                    .withServiceTimes(service).withTimeWindows(windows).withHorizon(1200);
        }

        ConstraintChecker<CachedCostPlan> checker() {
            return ConstraintChecker.forCachedPlans(model);
        }

        ConstraintAssignment<CachedCostPlan> assignment(ConstraintAssignment.Scope scope) {
            return ConstraintAssignment.forCachedPlans(fleet, model, scope);
        }

        List<CachedCostPlan> clarkeWright(boolean wired) {
            CachedClarkeWright clarkeWright = new CachedClarkeWright(calculation,
                    assignment(wired ? ConstraintAssignment.Scope.UNIT : ConstraintAssignment.Scope.NONE),
                    wired ? closedOrOpenTwoOpt() : calculation.recostingLocalSearch(), destination,
                    List.of(1.0, 1.4), List.of());
            return clarkeWright.withRouteFeasibility(wired ? checker() : CachedFeasibility.always())
                    .plan(origin, customers);
        }

        private LocalSearchAlgorithm<CachedCostPlan> closedOrOpenTwoOpt() {
            return destination != null ? new CachedTwoOpt(calculation, checker())
                    : new CachedOpenTwoOpt(calculation, checker());
        }

        /**
         * The last route cancelled and every second customer of the others taken out, then inserted again; validated
         * when {@code checker} is the rule.
         */
        List<CachedCostPlan> insertion(List<CachedCostPlan> constructed, boolean regret,
                FeasibilityChecker<CachedCostPlan> checker) {
            List<CachedCostPlan> plans = new ArrayList<>(constructed.stream().map(CachedCostPlan::copy).toList());
            List<TestNode> removed = new ArrayList<>(plans.removeLast().getCustomers());
            for (CachedCostPlan plan : plans) {
                List<TestNode> planCustomers = plan.getCustomers();
                for (int i = 1; i < planCustomers.size(); i += 2) {
                    removed.add(planCustomers.get(i));
                }
                plan.getNodes().removeAll(removed);
                calculation.calculateCost(plan);
            }
            model.assertSatisfied(plans);
            Set<String> inserted = new HashSet<>(new CachedInsertion(calculation, checker, regret)
                    .insert(plans, removed).stream().map(TestNode::getCode).toList());
            if (checker instanceof ConstraintChecker) {
                List<TestNode> served = PlanInvariants.customersOf(plans);
                assertThat(served.stream().map(TestNode::getCode).toList()).as("served once each")
                        .doesNotHaveDuplicates();
                assertThat(removed.stream().filter(c -> !inserted.contains(c.getCode())).map(TestNode::getCode))
                        .as("exactly the customers not reported inserted are missing")
                        .containsExactlyInAnyOrderElementsOf(customers.stream().map(TestNode::getCode)
                                .filter(code -> served.stream().noneMatch(c -> c.getCode().equals(code))).toList());
                validate(plans, customers, true);
            }
            return plans;
        }

        /**
         * Every route in its most expensive feasible order (routes of up to six customers; longer ones as they are).
         */
        List<CachedCostPlan> worstFeasibleOrders(List<CachedCostPlan> plans) {
            List<CachedCostPlan> result = new ArrayList<>();
            for (CachedCostPlan plan : plans) {
                CachedCostPlan worst = plan.copy();
                if (plan.getCustomerCount() <= 6) {
                    for (List<TestNode> order : MatrixOracle.permutations(plan.getCustomers())) {
                        List<TestNode> nodes = new ArrayList<>(List.of(plan.getOrigin()));
                        nodes.addAll(order);
                        if (plan.getDestination() != null) {
                            nodes.add(plan.getDestination());
                        }
                        CachedCostPlan candidate = plan.withNodes(nodes);
                        calculation.calculateCost(candidate);
                        if (model.isFeasible(candidate) && candidate.getCost() > worst.getCost()) {
                            worst = candidate;
                        }
                    }
                }
                result.add(worst);
            }
            return result;
        }

        /**
         * No rule broken, truthful cached costs, no customer twice, every required customer served unless
         * {@code mayDrop}, every route assigned, no unit twice, the route shape kept.
         */
        void validate(List<CachedCostPlan> plans, List<TestNode> required, boolean mayDrop) {
            model.assertSatisfied(plans);
            oracle.assertCachedCostsAreTruthful(plans);
            PlanInvariants.assertNodeLayout(plans);
            PlanInvariants.assertNoDuplicateCustomers(plans);
            if (!mayDrop) {
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(plans, required);
            }
            PlanInvariants.assertEveryPlanHasTrackable(plans);
            PlanInvariants.assertTrackablesAreDistinct(plans);
            assertThat(plans).allMatch(plan -> (plan.getDestination() != null) == (destination != null));
        }
    }

}
