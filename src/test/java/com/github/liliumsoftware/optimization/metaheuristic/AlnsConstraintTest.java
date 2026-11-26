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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.PARAMETERS;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.alns;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.chunked;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.clarkeWright;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.problem;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.routes;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The constraints every candidate of {@link AbstractAlnsAlgorithm} must pass: the resource assignment, the route
 * feasibility gate (asked for exactly the changed routes, including routes that only lost customers) and the zone
 * rules of grouped runs.
 */
@Timeout(30)
class AlnsConstraintTest {

    @Test
    void theResourceAssignmentIsRespected() {
        // Mixed fleet: two vehicles of capacity 4 and two of capacity 8 for 16 customers, starting from four routes of
        // four; the insertion allows up to 8 customers per route, so only the assignment keeps routes of five or more
        // customers off the small vehicles.
        Problems.Problem random = Problems.randomClosed(9, 16, 0, 8, 200);
        List<TestTrackable> fleet = List.of(new TestTrackable("S1", 4), new TestTrackable("S2", 4),
                new TestTrackable("L1", 8), new TestTrackable("L2", 8));
        Problems.Problem problem = new Problems.Problem("mixed", random.origin(), random.destination(),
                random.customers(), fleet);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 4);
        final long before = PlanInvariants.referenceTotalCost(plans);

        List<TestPlan> result = alns(calculation, assignment, 8, PARAMETERS).apply(plans);

        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        PlanInvariants.assertEveryPlanHasTrackable(result);
        assertThat(result).hasSizeLessThanOrEqualTo(fleet.size());
        assertThat(result).as("a large vehicle carries more than a small one could")
                .anyMatch(plan -> plan.getCustomerCount() > 4);
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(before);
    }

    @Test
    void noRouteViolatesTheFeasibilityGate() {
        // A rule only the gate knows: a route-length limit that no input route exceeds; without the gate the search
        // builds a longer route on this instance.
        Problems.Problem problem = problem(11);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> start = clarkeWright(problem, calculation, assignment);
        long limit = start.stream().mapToLong(PlanInvariants::referenceCost).max().orElseThrow();

        List<TestPlan> ungated = alns(calculation, assignment, 6, PARAMETERS)
                .apply(PlanInvariants.deepCopyMutable(start));
        TestAlns gated = alns(calculation, assignment, 6, PARAMETERS)
                .gate(plan -> PlanInvariants.referenceCost(plan) <= limit);
        List<TestPlan> result = gated.apply(PlanInvariants.deepCopyMutable(start));

        assertThat(ungated).as("the gate matters on this instance")
                .anyMatch(plan -> PlanInvariants.referenceCost(plan) > limit);
        assertThat(gated.gated()).as("the gate refused routes")
                .anyMatch(plan -> PlanInvariants.referenceCost(plan) > limit);
        assertThat(result).allMatch(plan -> PlanInvariants.referenceCost(plan) <= limit);
        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(),
                PlanInvariants.customersOf(start));
        assertThat(PlanInvariants.referenceTotalCost(result))
                .isLessThan(PlanInvariants.referenceTotalCost(start));
    }

    @Test
    void theGateIsAskedExactlyForTheChangedRoutesIncludingRoutesThatOnlyLostCustomers() {
        // One improvement-only iteration per seed, with a gate that accepts everything: a run whose result differs from
        // its input accepted exactly one candidate, and the gate must have been asked about exactly the routes whose
        // stops or resource changed (and about no route when the result is the input).
        int removalOnly = 0;
        int accepted = 0;
        for (long seed = 1; seed <= 30; seed++) {
            Problems.Problem problem = problem(seed % 5 + 1);
            MatrixCostCalculation calculation = problem.calculation();
            TestAssignment assignment = problem.assignment();
            List<TestPlan> start = chunked(problem, assignment, 5);
            Map<String, TestPlan> before = start.stream().collect(Collectors.toMap(TestPlan::getCode,
                    Function.identity()));
            TestAlns alns = alns(calculation, assignment, 6, new NoOpLocalSearch(), PARAMETERS.withSeed(seed)
                    .withIterations(1, 1).withAcceptance(AlnsAcceptance.IMPROVEMENT, 0, 1));

            List<TestPlan> result = alns.apply(PlanInvariants.deepCopyMutable(start));

            List<String> changed = result.stream().filter(plan -> !before.containsKey(plan.getCode())
                            || !before.get(plan.getCode()).getNodes().equals(plan.getNodes())
                            || !Objects.equals(before.get(plan.getCode()).getTrackable(), plan.getTrackable()))
                    .map(TestPlan::getCode).toList();
            assertThat(alns.gated()).extracting(TestPlan::getCode).as("seed %d", seed)
                    .containsExactlyInAnyOrderElementsOf(changed);
            if (!changed.isEmpty()) {
                accepted++;
            }
            for (TestPlan plan : result) {
                TestPlan old = before.get(plan.getCode());
                if (old != null && old.getCustomerCount() > plan.getCustomerCount()
                        && old.getCustomers().containsAll(plan.getCustomers())) {
                    removalOnly++;
                }
            }
        }
        assertThat(accepted).as("runs that accepted their candidate").isGreaterThan(10);
        assertThat(removalOnly).as("routes that only lost customers").isPositive();
    }

    @Test
    void aRefusingGateKeepsTheInput() {
        Problems.Problem problem = problem(3);
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        List<TestPlan> originals = List.copyOf(plans);
        TestAlns alns = alns(problem.calculation(), assignment, 6, PARAMETERS.withIterations(10, Integer.MAX_VALUE))
                .gate(plan -> false);

        assertThat(alns.apply(plans)).containsExactlyElementsOf(originals);
        assertThat(alns.gated()).isNotEmpty();
    }

    @Test
    void zoneGroupsAreImprovedDeterministicallyWithinTheirZones() {
        Problems.Problem random = Problems.randomClosed(11, 16, 0, 6, 200);
        List<TestNode> zoned = new ArrayList<>();
        for (TestNode customer : random.customers()) {
            zoned.add(TestNode.customer(customer.getCode(), customer.getX() < 0 ? "W" : "E", customer.getX(),
                    customer.getY(), 1));
        }
        List<TestTrackable> fleet = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            fleet.add(new TestTrackable("T" + i, 6));
        }
        Problems.Problem problem = new Problems.Problem("zoned", random.origin(), random.destination(), zoned,
                fleet);
        Map<String, List<String>> neighbours = Map.of("W", List.of("W"), "E", List.of("E"));
        MatrixCostCalculation calculation = problem.calculation(OptimizationType.LOCATION_ZONE, neighbours);
        TestAssignment assignment = problem.assignment();
        List<TestPlan> start = new ArrayList<>(new TestClarkeWright(calculation, assignment,
                new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination(),
                OptimizationType.LOCATION_ZONE).plan(problem.origin(), problem.customers()));
        final long before = PlanInvariants.referenceTotalCost(start);

        List<TestPlan> first = alns(calculation, assignment, 6, PARAMETERS).apply(start, 2);
        List<TestPlan> second = alns(calculation, assignment, 6, PARAMETERS).apply(start, 2);

        assertThat(routes(second)).isEqualTo(routes(first));
        PlanInvariants.assertValidSolution(first, problem.origin(), problem.destination(),
                PlanInvariants.customersOf(start));
        PlanInvariants.assertEveryPlanHasTrackable(first);
        assertThat(PlanInvariants.referenceTotalCost(first)).isLessThanOrEqualTo(before);
        for (TestPlan plan : first) {
            assertThat(plan.getCustomers()).extracting(TestNode::getZone).as("plan %s", plan.getCode())
                    .containsOnly(plan.getZone());
        }
    }

}
