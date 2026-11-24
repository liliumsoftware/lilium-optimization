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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestCapacityBalance;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestDoubleUnMerge;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestNodeBalance;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestSingleUnMerge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.github.liliumsoftware.optimization.feasibility.GateInstances.localSearch;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.unrestrictedInsertion;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the route gate guarantees when the input already holds routes that break the rule: <em>no new violation</em>.
 * Precisely, with the rule wired into the gate, every route an operation returns either satisfies the rule or is a
 * route of its input unchanged (the same stops in the same order and the same unit), so the number of violating routes
 * never grows; an infeasible input route is only ever replaced by routes the gate accepted (when a move removes
 * enough of its load or its stops go elsewhere), never changed into another infeasible route, not even by a mere
 * re-assignment of its unit. The local search is given the same rule, as the contract asks of it.
 *
 * <p>The instances are those of {@link GateInstances} with the load limit lowered below the heaviest input route (for
 * merge, whose rule has room for the load of two routes, the length limit below the longest), so those routes are
 * infeasible from the start.
 */
@Timeout(20)
class RouteFeasibilityGatePreExistingTest {

    private static final int SEEDS = 3;
    private static final int CUSTOMERS = 16;

    private static Stream<Arguments> operations() {
        List<Arguments> arguments = new ArrayList<>();
        for (ExchangeRelocateType type : ExchangeRelocateType.values()) {
            // cost first (valid for TestPlan) keeps the many candidates cheap; the gate still follows the assignment
            arguments.add(Arguments.of("exchange " + type, swept(), operation((instance, closed) -> new TestExchange(
                    instance.calculation(), instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                    closed), unrestrictedInsertion(instance.calculation()), type, 5, 2, false).costFirst()
                    .withRouteFeasibility(instance.rule()).apply(instance.input()))));
            arguments.add(Arguments.of("relocate " + type, swept(), operation((instance, closed) -> new TestRelocate(
                    instance.calculation(), instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                    closed), unrestrictedInsertion(instance.calculation()), type, 5, 2).costFirst()
                    .withRouteFeasibility(instance.rule()).apply(instance.input()))));
        }
        arguments.add(Arguments.of("merge", (Generator) (seed, closed) -> overlong(GateInstances.sweptForMerge(seed,
                CUSTOMERS, closed)), operation((instance, closed) -> new TestMerge(
                instance.calculation(), instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                closed)).withRouteFeasibility(instance.rule()).apply(instance.input()))));
        arguments.add(Arguments.of("destroy-repair", swept(), operation((instance, closed) -> new TestDestroyRepair(
                instance.calculation(), instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                closed), unrestrictedInsertion(instance.calculation()), 2, 0)
                .withRouteFeasibility(instance.rule()).apply(instance.input()))));
        arguments.add(Arguments.of("node balance", swept(), operation((instance, closed) -> new TestNodeBalance(
                instance.calculation(), instance.assignment(), unrestrictedInsertion(instance.calculation()), 2)
                .withRouteFeasibility(instance.rule()).apply(instance.input()))));
        arguments.add(Arguments.of("capacity balance", swept(), operation((instance, closed) -> new TestCapacityBalance(
                instance.calculation(), instance.assignment(), unrestrictedInsertion(instance.calculation()),
                instance.rule().maxDemand()).withRouteFeasibility(instance.rule()).apply(instance.input()))));
        arguments.add(Arguments.of("single un-merge", zonePaired(), operation((instance, closed) ->
                new TestSingleUnMerge(instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                        closed)).withRouteFeasibility(instance.rule()).apply(instance.input()))));
        arguments.add(Arguments.of("double un-merge", zonePaired(), operation((instance, closed) ->
                new TestDoubleUnMerge(instance.assignment(), localSearch(instance.calculation(), instance.rule(),
                        closed)).withRouteFeasibility(instance.rule()).apply(instance.input()))));
        return arguments.stream();
    }

    private static Generator swept() {
        return (seed, closed) -> withInfeasibleRoutes(GateInstances.swept(seed, CUSTOMERS, closed));
    }

    private static Generator zonePaired() {
        return (seed, closed) -> withInfeasibleRoutes(GateInstances.zonePaired(seed, CUSTOMERS, closed));
    }

    private static GateInstances.Operation operation(GatedRun run) {
        return (instance, gate, closed) -> run.run(instance, closed);
    }

    /**
     * The instance with the load limit lowered to the second-heaviest input load, so the heaviest routes break it.
     */
    private static GateInstances.Instance withInfeasibleRoutes(GateInstances.Instance instance) {
        long secondHeaviest = instance.plans().stream().mapToLong(RouteRule::demand)
                .filter(demand -> demand < instance.rule().maxDemand()).max().orElseThrow();
        return instance.withRule(instance.rule().withMaxDemand(secondHeaviest));
    }

    /**
     * The instance with the length limit lowered to the second-longest input route, so the longest routes break it.
     */
    private static GateInstances.Instance overlong(GateInstances.Instance instance) {
        long longest = instance.plans().stream().mapToLong(PlanInvariants::referenceCost).max().orElseThrow();
        long secondLongest = instance.plans().stream().mapToLong(PlanInvariants::referenceCost)
                .filter(length -> length < longest).max().orElseThrow();
        return instance.withRule(instance.rule().withMaxLength(secondLongest));
    }

    /**
     * The guarantee: every returned route satisfies the rule or is an infeasible input route unchanged, and the number
     * of violating routes does not grow.
     */
    private static void assertNoNewViolation(List<TestPlan> input, List<TestPlan> result, RouteRule rule) {
        for (TestPlan route : result) {
            if (rule.violates(route)) {
                assertThat(input).as("violating route %s is an input route unchanged", route)
                        .anyMatch(original -> rule.violates(original) && GateInstances.sameRoute(original, route));
            }
        }
        assertThat(rule.violations(result)).isLessThanOrEqualTo(rule.violations(input));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void anOperationNeverCreatesANewViolationNextToAnInfeasibleInputRoute(String name, Generator generator,
            GateInstances.Operation operation) {
        long infeasibleOnInput = 0;
        long changedResults = 0;
        for (boolean closed : new boolean[] {false, true}) {
            for (long seed = 1; seed <= SEEDS; seed++) {
                GateInstances.Instance instance = generator.generate(seed, closed);
                infeasibleOnInput += instance.rule().violations(instance.plans());

                List<TestPlan> result = operation.run(instance, true, closed);

                assertNoNewViolation(instance.plans(), result, instance.rule());
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, instance.customers());
                PlanInvariants.assertTrackablesAreDistinct(result);
                changedResults += GateInstances.isUnchanged(instance.plans(), result) ? 0 : 1;
            }
        }
        assertThat(infeasibleOnInput).as("infeasible input routes").isPositive();
        // the infeasible routes do not freeze the search: the operation still changes the other routes
        assertThat(changedResults).as("results that differ from their input").isPositive();
    }

    @Test
    void clarkeWrightKeepsAnInfeasiblePreviousPlanAsItIsAndBuildsOnlyFeasibleRoutes() {
        for (boolean closed : new boolean[] {false, true}) {
            for (long seed = 1; seed <= SEEDS; seed++) {
                Problems.Problem problem = GateInstances.problem(seed, CUSTOMERS, closed);
                MatrixCostCalculation calculation = problem.calculation();
                RouteRule rule = GateInstances.constructionRule(problem);
                // a previous plan carrying the first four customers, assigned, which the rule rejects
                List<TestNode> heavy = problem.customers().subList(0, 4);
                heavy.forEach(customer -> assertThat(customer.getDemand()).isPositive());
                TestPlan previous = problem.plan("previous", heavy);
                assertThat(problem.assignment().assign(List.of(previous))).isTrue();
                RouteRule strict = rule.withMaxDemand(RouteRule.demand(previous) - 1);
                List<TestPlan> input = List.of(previous);

                List<TestPlan> result = new TestClarkeWright(calculation, problem.assignment(),
                        localSearch(calculation, strict, closed), problem.destination()).withRouteFeasibility(strict)
                        .plan(problem.origin(), problem.customers(), previous.copy());

                assertNoNewViolation(input, result, strict);
                assertThat(result).anyMatch(route -> GateInstances.sameRoute(previous, route));
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, problem.customers());
                PlanInvariants.assertTrackablesAreDistinct(result);
            }
        }
    }

    /**
     * An instance generator by seed and route shape.
     */
    @FunctionalInterface
    private interface Generator {

        GateInstances.Instance generate(long seed, boolean closed);
    }

    /**
     * An operation that always runs with the gate wired.
     */
    @FunctionalInterface
    private interface GatedRun {

        List<TestPlan> run(GateInstances.Instance instance, boolean closed);
    }

}
