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

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.LongFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Seeded instances on which a route rule is tempting to break, for the route feasibility gate tests, and the shared
 * steps of those tests. The fleet never binds (every unit has {@code n} seats for {@code n} customers, and there are
 * more units than routes), so the resource assignment accepts every move and only the gate can stop one; the rule is
 * derived from the input so that every input route satisfies it and the cost-improving moves of the search would break
 * it.
 */
final class GateInstances {

    static final int SPAN = 200;
    private static final int TARGET_DEMAND = 5;

    private GateInstances() {
    }

    /**
     * {@code n} random customers (demand 1 to 3) around a depot at the origin, open or closed routes.
     */
    static Problems.Problem problem(long seed, int n, boolean closed) {
        return closed ? Problems.randomClosed(seed, n, n, n, SPAN) : Problems.random(seed, n, n, n, SPAN);
    }

    /**
     * The customers of {@link #problem} with two units for every three customers, still more than the input routes of
     * an improvement instance need: a smaller pool keeps the assignment of every candidate cheap.
     */
    private static Problems.Problem improvementProblem(long seed, int n, boolean closed) {
        Problems.Problem problem = problem(seed, n, closed);
        return new Problems.Problem(problem.name(), problem.origin(), problem.destination(), problem.customers(),
                problem.trackables().subList(0, n * 2 / 3));
    }

    /**
     * The rule for the constructions (Clarke-Wright, k-medoids): at most seven units of demand and at most the
     * longest single-customer round trip plus half the span, so every seed route is feasible and long merges are not.
     */
    static RouteRule constructionRule(Problems.Problem problem) {
        long longestSeed = problem.customers().stream()
                .mapToLong(c -> PlanInvariants.referenceCost(problem.plan("seed", c))).max().orElse(0);
        return new RouteRule(longestSeed + SPAN / 2, 7, 0);
    }

    /**
     * An improvement instance: the customers swept by angle around the depot and cut into routes of at least five
     * units of demand (a sweep heuristic, feasible but improvable), assigned; the rule allows exactly the longest
     * route, the heaviest and the lightest load of the input, so every input route is feasible and most moves that
     * shorten the routes overall would lengthen, overload or underload one of them.
     */
    static Instance swept(long seed, int n, boolean closed) {
        Problems.Problem problem = improvementProblem(seed, n, closed);
        List<TestPlan> plans = plans(problem, chunks(byAngle(problem.customers())));
        return instance(problem, plans);
    }

    /**
     * A merge instance: {@link #swept} with a rule loose enough for a light route to absorb another light one (the
     * load limit is the heaviest plus the lightest input load, the length limit half as long again as the longest
     * input route), so some merges are feasible while the cost-optimal ones, which also absorb heavy routes, are not.
     */
    static Instance sweptForMerge(long seed, int n, boolean closed) {
        Instance instance = swept(seed, n, closed);
        RouteRule rule = instance.rule();
        return instance.withRule(new RouteRule(rule.maxLength() * 3 / 2, rule.maxDemand() + rule.minDemand(),
                rule.minDemand()));
    }

    /**
     * An un-merge instance: customers zoned by quadrant (Z1 to Z4); plans pair two customers of Z1 with two of Z2
     * (and of Z3 with Z4) while both zones have two left, so pairs of plans serve the same two zones (the double
     * un-merge's case); the leftovers form single-zone plans of up to two customers (the single un-merge's receivers).
     */
    static Instance zonePaired(long seed, int n, boolean closed) {
        final Problems.Problem plain = improvementProblem(seed, n, closed);
        List<TestNode> zoned = plain.customers().stream()
                .map(c -> TestNode.customer(c.getCode(), quadrant(c), c.getX(), c.getY(), c.getDemand())).toList();
        final Problems.Problem problem = new Problems.Problem(plain.name() + "-zoned", plain.origin(),
                plain.destination(), zoned, plain.trackables());
        Map<String, List<TestNode>> byZone = new TreeMap<>();
        for (TestNode customer : byAngle(zoned)) {
            byZone.computeIfAbsent(customer.getZone(), zone -> new ArrayList<>()).add(customer);
        }
        List<List<TestNode>> groups = new ArrayList<>();
        pair(byZone.getOrDefault("Z1", new ArrayList<>()), byZone.getOrDefault("Z2", new ArrayList<>()), groups);
        pair(byZone.getOrDefault("Z3", new ArrayList<>()), byZone.getOrDefault("Z4", new ArrayList<>()), groups);
        for (List<TestNode> rest : byZone.values()) {
            for (int i = 0; i < rest.size(); i += 2) {
                groups.add(new ArrayList<>(rest.subList(i, Math.min(i + 2, rest.size()))));
            }
        }
        return instance(problem, plans(problem, groups));
    }

    /**
     * The local search every operation is composed with: a 2-opt (open 2-opt for open routes) that consults
     * {@code checker} for its own reversals, the local search's side of the contract.
     */
    static LocalSearchAlgorithm<TestPlan> localSearch(MatrixCostCalculation calculation,
            FeasibilityChecker<TestPlan> checker, boolean closed) {
        return closed ? new TestTwoOpt(calculation, checker) : new TestOpenTwoOpt(calculation, checker);
    }

    /**
     * A cheapest insertion that places customers wherever it likes: a consumer that relies on the route gate rather
     * than on the insertion's own checker.
     */
    static TestInsertion unrestrictedInsertion(MatrixCostCalculation calculation) {
        return new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
    }

    /**
     * The checks every gated result must pass: no route breaks the rule, no customer is duplicated, every customer of
     * {@code required} is served (when given), every plan holds a unit and no unit is booked twice.
     */
    static void assertGated(List<TestPlan> result, RouteRule rule, List<TestNode> required) {
        assertThat(result).as("routes breaking %s", rule).noneMatch(rule::violates);
        PlanInvariants.assertNoDuplicateCustomers(result);
        if (required != null) {
            PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, required);
        }
        PlanInvariants.assertEveryPlanHasTrackable(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertNodeLayout(result);
    }

    /**
     * Runs {@code operation} on {@code seeds} seeded improvement instances twice, with the gate not wired
     * ({@code false}) and wired ({@code true}); asserts the gated results and returns how many routes the ungated runs
     * broke (the ungated results must still conserve the customers).
     */
    static long improvementSweep(boolean closed, int seeds, LongFunction<Instance> instances, Operation operation) {
        long ungatedViolations = 0;
        long changed = 0;
        for (long seed = 1; seed <= seeds; seed++) {
            Instance instance = instances.apply(seed);
            List<TestPlan> ungated = operation.run(instance, false, closed);
            PlanInvariants.assertAllCustomersVisitedExactlyOnce(ungated, instance.customers());
            ungatedViolations += instance.rule().violations(ungated);
            List<TestPlan> gated = operation.run(instance, true, closed);
            assertGated(gated, instance.rule(), instance.customers());
            changed += isUnchanged(instance.plans(), gated) ? 0 : 1;
        }
        // not vacuous: the gate lets the feasible moves through
        assertThat(changed).as("gated results that differ from their input").isPositive();
        return ungatedViolations;
    }

    /**
     * Whether {@code first} and {@code second} are the same route: the same unit and the same stops in the same order.
     */
    static boolean sameRoute(TestPlan first, TestPlan second) {
        return Objects.equals(first.getTrackable(), second.getTrackable())
                && first.getNodes().stream().map(TestNode::getCode).toList()
                .equals(second.getNodes().stream().map(TestNode::getCode).toList());
    }

    /**
     * Whether {@code result} holds exactly the routes of {@code input}.
     */
    static boolean isUnchanged(List<TestPlan> input, List<TestPlan> result) {
        return result.size() == input.size()
                && result.stream().allMatch(route -> input.stream().anyMatch(original -> sameRoute(original, route)));
    }

    private static void pair(List<TestNode> first, List<TestNode> second, List<List<TestNode>> groups) {
        while (first.size() >= 2 && second.size() >= 2) {
            List<TestNode> group = new ArrayList<>(first.subList(0, 2));
            group.addAll(second.subList(0, 2));
            first.subList(0, 2).clear();
            second.subList(0, 2).clear();
            groups.add(group);
        }
    }

    private static String quadrant(TestNode customer) {
        if (customer.getX() >= 0) {
            return customer.getY() >= 0 ? "Z1" : "Z4";
        }
        return customer.getY() >= 0 ? "Z2" : "Z3";
    }

    private static List<TestNode> byAngle(List<TestNode> customers) {
        return customers.stream().sorted(Comparator.comparingDouble((TestNode c) -> Math.atan2(c.getY(), c.getX()))
                .thenComparing(TestNode::getCode)).toList();
    }

    private static List<List<TestNode>> chunks(List<TestNode> customers) {
        List<List<TestNode>> chunks = new ArrayList<>();
        List<TestNode> current = new ArrayList<>();
        long demand = 0;
        for (TestNode customer : customers) {
            current.add(customer);
            demand += customer.getDemand();
            if (demand >= TARGET_DEMAND) {
                chunks.add(current);
                current = new ArrayList<>();
                demand = 0;
            }
        }
        if (!current.isEmpty()) {
            if (chunks.isEmpty()) {
                chunks.add(current);
            } else {
                chunks.getLast().addAll(current);
            }
        }
        return chunks;
    }

    private static List<TestPlan> plans(Problems.Problem problem, List<List<TestNode>> groups) {
        List<TestPlan> plans = new ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            plans.add(problem.plan("P" + i, groups.get(i)));
        }
        assertThat(problem.assignment().assign(plans)).as("the input is assignable").isTrue();
        return plans;
    }

    private static Instance instance(Problems.Problem problem, List<TestPlan> plans) {
        long maxLength = plans.stream().mapToLong(PlanInvariants::referenceCost).max().orElseThrow();
        long maxDemand = plans.stream().mapToLong(RouteRule::demand).max().orElseThrow();
        long minDemand = plans.stream().mapToLong(RouteRule::demand).min().orElseThrow();
        RouteRule rule = new RouteRule(maxLength, maxDemand, minDemand);
        assertThat(rule.violations(plans)).as("every input route is feasible").isZero();
        return new Instance(problem, problem.calculation(), List.copyOf(plans), rule);
    }

    /**
     * One improvement instance: the problem, its cost model, the assigned input plans and the rule they satisfy.
     *
     * @param problem     the customers, depot and fleet
     * @param calculation the initialized cost model
     * @param plans       the input, assigned; never handed to an algorithm (use {@link #input()})
     * @param rule        the rule every input route satisfies
     */
    record Instance(Problems.Problem problem, MatrixCostCalculation calculation, List<TestPlan> plans,
                    RouteRule rule) {

        /**
         * A fresh deep copy of the input in a mutable list, as the inter-route algorithms need.
         */
        List<TestPlan> input() {
            return PlanInvariants.deepCopyMutable(plans);
        }

        /**
         * A fresh assignment over the fleet whose pool matches the input's units.
         */
        TestAssignment assignment() {
            return problem.assignment();
        }

        List<TestNode> customers() {
            return PlanInvariants.customersOf(plans);
        }

        /**
         * The same instance judged by {@code newRule}.
         */
        Instance withRule(RouteRule newRule) {
            return new Instance(problem, calculation, plans, newRule);
        }
    }

    /**
     * One operation under test, run with or without the gate.
     */
    @FunctionalInterface
    interface Operation {

        /**
         * Runs the operation on a fresh copy of the instance's input.
         *
         * @param instance the instance
         * @param gate     whether the rule is wired into the route gate
         * @param closed   whether the routes are closed (selects the 2-opt variant)
         * @return the result
         */
        List<TestPlan> run(Instance instance, boolean gate, boolean closed);
    }

}
