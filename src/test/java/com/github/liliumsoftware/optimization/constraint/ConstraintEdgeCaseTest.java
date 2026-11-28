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

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Outcome;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Wiring;
import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import com.github.liliumsoftware.optimization.support.ConstraintInstances.Instance;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestCapacityBalance;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestKMedoids;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * What the library does on the edges of a consumer's constraints, pinned algorithm by algorithm: a customer no route
 * can serve (heavier than every vehicle, a time window no route can meet, too far for the distance limit), very large
 * and zero demands, and empty routes in the input.
 */
@Timeout(60)
class ConstraintEdgeCaseTest {

    private static final int CUSTOMERS = 12;
    private static final Set<Algorithm> CONSTRUCTIONS = Set.of(Algorithm.CLARKE_WRIGHT,
            Algorithm.PARTIAL_CLARKE_WRIGHT, Algorithm.INSERTION_CHEAPEST, Algorithm.INSERTION_REGRET,
            Algorithm.K_MEDOIDS);
    private static final Set<Algorithm> INTRA_ROUTE = Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT);

    /**
     * A customer X that no route can serve, and the rule that excludes it.
     */
    enum Unservable {
        /** Demand 30, more than the largest vehicle (25): a rule on the unit. */
        HEAVY(ConstraintInstances.Kind.CAPACITY),
        /** At (90, 90), 180 away, with a window closing at 100: a rule on the route. */
        LATE(ConstraintInstances.Kind.TIME_WINDOWS),
        /** At (400, 400), 800 away, beyond the distance limit: a rule on the route. */
        FAR(ConstraintInstances.Kind.DISTANCE);

        private final ConstraintInstances.Kind kind;

        Unservable(ConstraintInstances.Kind kind) {
            this.kind = kind;
        }

        /**
         * The seeded instance of the rule's kind with X on a route of its own, the last of the input, on an idle unit.
         */
        Instance instance() {
            Instance base = ConstraintInstances.generate(kind, 1, CUSTOMERS, false);
            TestNode x = switch (this) {
                case HEAVY -> TestNode.customer("X", 20, 20, 30);
                case LATE -> TestNode.customer("X", 90, 90, 1);
                case FAR -> TestNode.customer("X", 400, 400, 1);
            };
            if (this == LATE) {
                base.model().withTimeWindows(Map.of("X", new long[] {0, 100}));
            }
            List<TestNode> customers = new ArrayList<>(base.customers());
            customers.add(x);
            List<TestPlan> plans = new ArrayList<>(base.plans());
            TestPlan alone = base.plan("PX", base.origin(), List.of(x));
            alone.setTrackable(idleUnit(base, plans));
            assertThat(base.model().isFeasible(alone)).isFalse();
            plans.add(alone);
            return new Instance(base.name() + "+" + name(), kind, base.origins(), base.destinations(),
                    List.copyOf(customers), base.fleet(), base.model(), List.copyOf(plans));
        }
    }

    private static TestTrackable idleUnit(Instance base, List<TestPlan> plans) {
        return base.fleet().stream().filter(unit -> plans.stream()
                .noneMatch(plan -> plan.getTrackable().getCode().equals(unit.getCode()))).reduce((a, b) -> b)
                .orElseThrow();
    }

    static Stream<Arguments> constructions() {
        return Arrays.stream(Unservable.values()).flatMap(unservable -> CONSTRUCTIONS.stream()
                .flatMap(algorithm -> Stream.of(Wiring.GATE, Wiring.ASSIGNMENT)
                        .map(wiring -> Arguments.of(unservable, algorithm, wiring))));
    }

    static Stream<Arguments> improvements() {
        return Arrays.stream(Unservable.values()).flatMap(unservable -> Arrays.stream(Algorithm.values())
                .filter(algorithm -> !CONSTRUCTIONS.contains(algorithm))
                .filter(algorithm -> algorithm.appliesTo(unservable.instance()))
                .flatMap(algorithm -> Stream.of(Wiring.GATE, Wiring.ASSIGNMENT)
                        .map(wiring -> Arguments.of(unservable, algorithm, wiring))));
    }

    /**
     * The constructions leave X out and serve everything else: Clarke-Wright drops the seed route no unit or gate
     * accepts, partial Clarke-Wright leaves X unplanned, insertion does not report it inserted, k-medoids leaves it out
     * (k-medoids may leave out others too: it is documented to return its best round, which may serve fewer).
     */
    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("constructions")
    void theConstructionsLeaveOutACustomerNoRouteCanServe(Unservable unservable, Algorithm algorithm,
            Wiring wiring) {
        Instance instance = unservable.instance();
        Outcome outcome = ConstraintAlgorithms.runAndValidate(algorithm, instance, wiring, false, 1);
        List<String> missing = outcome.missing().stream().map(TestNode::getCode).toList();
        if (algorithm == Algorithm.K_MEDOIDS) {
            assertThat(missing).contains("X");
        } else {
            assertThat(missing).containsExactly("X");
        }
    }

    /**
     * An input route that already breaks the rule is kept exactly as it came in (stops and unit), no other route
     * breaks the rule, and every customer stays served. It also freezes every inter-route improvement: when the rule
     * is enforced by the assignment (a unit rule such as capacity, or any rule under {@link Wiring#ASSIGNMENT}) no unit
     * fits that route, so every candidate plan set is unassignable; when a route rule is enforced by the gate only, the
     * greedy re-assignment of a candidate hands that route another unit, which makes it a changed route the gate
     * refuses (the documented conservative rule: a unit-only change of an infeasible route is refused). Either way the
     * inter-route algorithms return their input unchanged; only the local searches still act. The exception is 2-opt*
     * under the gate, which re-assigns that route without asking the gate ({@link ConstraintDefectTest}) and so keeps
     * moving. Consumers should take such routes out (or split oversized stops) before improving.
     */
    @ParameterizedTest(name = "{0} {1} {2}")
    @MethodSource("improvements")
    void anInputRouteThatBreaksTheRuleIsKeptAsItIsAndFreezesTheInterRouteSearch(Unservable unservable,
            Algorithm algorithm, Wiring wiring) {
        Instance instance = unservable.instance();
        final TestPlan infeasible = instance.plans().getLast();
        Outcome outcome = ConstraintAlgorithms.run(algorithm, instance, wiring, false, 1);
        List<TestPlan> result = outcome.plans();
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, instance.customers());
        PlanInvariants.assertTrackablesAreDistinct(result);
        List<TestPlan> violating = result.stream().filter(plan -> !instance.model().isFeasible(plan)).toList();
        assertThat(violating).hasSize(1);
        assertThat(codes(violating.getFirst())).isEqualTo(codes(infeasible));
        boolean twoOptStarUnderTheGate = algorithm == Algorithm.TWO_OPT_STAR && wiring == Wiring.GATE
                && unservable != Unservable.HEAVY;
        if (!twoOptStarUnderTheGate) {
            assertThat(violating.getFirst().getTrackable()).isEqualTo(infeasible.getTrackable());
        }
        if (!INTRA_ROUTE.contains(algorithm) && !twoOptStarUnderTheGate) {
            assertThat(result).as("frozen").hasSameSizeAs(instance.plans()).allMatch(plan -> instance.plans()
                    .stream().anyMatch(input -> codes(input).equals(codes(plan))
                            && input.getTrackable().equals(plan.getTrackable())));
        }
    }

    /**
     * Zero-demand customers fit any route: a full vehicle (10 of 10) still takes them, by construction, by insertion
     * and by relocation; the load stays at the capacity.
     */
    @Test
    void zeroDemandCustomersRideAlongOnAFullVehicle() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 0, 10, 5);
        TestNode b = TestNode.customer("B", 0, 20, 5);
        TestNode z = TestNode.customer("Z", 0, 30, 0);
        TestNode y = TestNode.customer("Y", 0, 40, 0);
        List<TestTrackable> fleet = List.of(new TestTrackable("T", 10), new TestTrackable("U", 10));
        ConstraintModel capacity = new ConstraintModel().withDemandCapacity(fleet);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, a, b, z, y));
        ConstraintChecker<TestPlan> checker = ConstraintChecker.forPlans(capacity);

        List<TestPlan> constructed = new TestClarkeWright(calculation,
                ConstraintAssignment.forPlans(fleet, capacity, ConstraintAssignment.Scope.UNIT),
                new TestTwoOpt(calculation, checker), null).withRouteFeasibility(checker)
                .plan(origin, List.of(a, b, z, y));
        assertThat(constructed).hasSize(1);
        assertThat(constructed.getFirst().getCustomers()).extracting(TestNode::getCode)
                .containsExactly("A", "B", "Z", "Y");
        capacity.assertSatisfied(constructed);

        List<TestPlan> full = new ArrayList<>(List.of(plan("P", fleet.getFirst(), origin, a, b)));
        assertThat(new TestInsertion(calculation, checker, false).insert(full, List.of(z, y))).hasSize(2);
        assertThat(ConstraintModel.load(full.getFirst())).isEqualTo(10);

        List<TestPlan> two = new ArrayList<>(List.of(plan("P", fleet.getFirst(), origin, a, b),
                plan("Q", fleet.getLast(), origin, z, y)));
        List<TestPlan> relocated = new TestRelocate(calculation,
                ConstraintAssignment.forPlans(fleet, capacity, ConstraintAssignment.Scope.UNIT),
                new TestTwoOpt(calculation, checker), new TestInsertion(calculation, checker, false),
                ExchangeRelocateType.INSERTION, 3, 2).withRouteFeasibility(checker).apply(two);
        assertThat(relocated).hasSize(1);
        capacity.assertSatisfied(relocated);
    }

    /**
     * Demands of a billion units on vehicles of two billion: a route's load exceeds {@code Integer.MAX_VALUE} as soon
     * as it holds three customers, so any {@code int} summation would wrap around and accept it. Clarke-Wright,
     * insertion and the capacity balance (whose capacity hook sums in {@code long}) keep every route at two customers.
     */
    @Test
    void demandsNearTheIntegerLimitAreSummedWithoutWrappingAround() {
        TestNode origin = TestNode.origin("O", 0, 0);
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            customers.add(TestNode.customer("C" + i, 10 * i, 10, 1_000_000_000));
        }
        List<TestTrackable> fleet = List.of(new TestTrackable("T0", 2_000_000_000),
                new TestTrackable("T1", 2_000_000_000), new TestTrackable("T2", 2_000_000_000),
                new TestTrackable("T3", 2_000_000_000));
        ConstraintModel capacity = new ConstraintModel().withDemandCapacity(fleet);
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(customers);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        ConstraintChecker<TestPlan> checker = ConstraintChecker.forPlans(capacity);
        ConstraintAssignment<TestPlan> assignment = ConstraintAssignment.forPlans(fleet, capacity,
                ConstraintAssignment.Scope.UNIT);

        List<TestPlan> constructed = new TestClarkeWright(calculation, assignment,
                new TestTwoOpt(calculation, checker), null).withRouteFeasibility(checker).plan(origin, customers);
        capacity.assertSatisfied(constructed);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(constructed, customers);
        assertThat(constructed).hasSize(3).allMatch(plan -> ConstraintModel.load(plan) == 2_000_000_000L);

        List<TestPlan> partial = new ArrayList<>(List.of(plan("P", fleet.getFirst(), origin, customers.get(0)),
                plan("Q", fleet.get(1), origin, customers.get(1))));
        new TestInsertion(calculation, checker, true).insert(partial, customers.subList(2, 6));
        capacity.assertSatisfied(partial);
        assertThat(PlanInvariants.customersOf(partial)).hasSize(4);

        List<TestPlan> uneven = new ArrayList<>(List.of(plan("P", fleet.getFirst(), origin, customers.get(0)),
                plan("Q", fleet.get(1), origin, customers.get(1), customers.get(2)),
                plan("R", fleet.get(2), origin, customers.get(3), customers.get(4))));
        List<TestPlan> balanced = new TestCapacityBalance(calculation, assignment,
                new TestInsertion(calculation, checker, false), 1_500_000_000L).withRouteFeasibility(checker)
                .apply(uneven);
        capacity.assertSatisfied(balanced);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(balanced, customers.subList(0, 5));
    }

    /**
     * An empty route {@code [O, D]} holding an idle unit, in the middle of the input: every improvement algorithm
     * accepts it (it may fill it, keep it or drop it) and keeps every rule.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("improvementAlgorithms")
    void anEmptyRouteInTheInputIsHandledByEveryImprovement(Algorithm algorithm) {
        Instance base = ConstraintInstances.generate(ConstraintInstances.Kind.COMBINED, 1, CUSTOMERS, true);
        List<TestPlan> plans = new ArrayList<>(base.plans());
        TestTrackable spare = new TestTrackable("TE", 25);
        List<TestTrackable> fleet = new ArrayList<>(base.fleet());
        fleet.add(spare);
        TestPlan empty = base.plan("E", base.origin(), List.of());
        empty.setTrackable(spare);
        plans.add(1, empty);
        Instance instance = new Instance(base.name() + "+empty", base.kind(), base.origins(), base.destinations(),
                base.customers(), List.copyOf(fleet), base.model(), List.copyOf(plans));
        ConstraintAlgorithms.runAndValidate(algorithm, instance, Wiring.GATE, false, 1);
    }

    static Stream<Algorithm> improvementAlgorithms() {
        Instance closed = ConstraintInstances.generate(ConstraintInstances.Kind.COMBINED, 1, CUSTOMERS, true);
        return Arrays.stream(Algorithm.values()).filter(algorithm -> !CONSTRUCTIONS.contains(algorithm))
                .filter(algorithm -> algorithm.appliesTo(closed));
    }

    @Test
    void kMedoidsRefusesAnEmptyInputRouteAsDocumented() {
        Instance base = ConstraintInstances.generate(ConstraintInstances.Kind.CAPACITY, 1, CUSTOMERS, false);
        List<TestPlan> plans = base.input();
        TestPlan empty = base.plan("E", base.origin(), List.of());
        empty.setTrackable(idleUnit(base, plans));
        plans.add(empty);
        MatrixCostCalculation calculation = base.calculation();
        ConstraintChecker<TestPlan> checker = ConstraintChecker.forPlans(base.model());
        TestKMedoids kMedoids = new TestKMedoids(calculation,
                ConstraintAssignment.forPlans(base.fleet(), base.model(), ConstraintAssignment.Scope.UNIT),
                new TestInsertion(calculation, checker, false)).withRouteFeasibility(checker);
        assertThatThrownBy(() -> kMedoids.apply(base.origin(), List.of(), plans))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static List<String> codes(TestPlan plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    private static TestPlan plan(String code, TestTrackable unit, TestNode... nodes) {
        TestPlan plan = new TestPlan(code, List.of(nodes));
        plan.setTrackable(unit);
        return plan;
    }

}
