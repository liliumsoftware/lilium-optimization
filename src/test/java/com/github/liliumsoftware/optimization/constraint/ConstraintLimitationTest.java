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

import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Stats;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Wiring;
import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the library cannot respect a consumer's rule by design, demonstrated. Each case is documented: the README and
 * {@code FeasibilityChecker} name the two hand-offs that stay outside the route gate (the nested local search, and
 * Clarke-Wright's previous plans without customers), and insertion is documented never to touch resources.
 */
@Timeout(30)
class ConstraintLimitationTest {

    private static Stats uncheckedLocalSearch(Algorithm algorithm) {
        Stats total = new Stats(0, 0, 0, 0);
        for (boolean closed : new boolean[] {false, true}) {
            for (long seed = 1; seed <= 3; seed++) {
                ConstraintInstances.Instance instance = ConstraintInstances.generate(
                        ConstraintInstances.Kind.TIME_WINDOWS, seed, 12, closed);
                if (algorithm.appliesTo(instance)) {
                    total = new Stats(total.runs() + 1, total.violations() + instance.model().violatingRoutes(
                            ConstraintAlgorithms.run(algorithm, instance, Wiring.GATE_UNCHECKED_LOCAL_SEARCH, false,
                                    seed).plans()), 0, 0);
                }
            }
        }
        assertThat(total.runs()).isPositive();
        return total;
    }

    /**
     * The nested local search is its own gate: these algorithms run it on routes they have already accepted (merged,
     * spliced, repaired or exchanged), so a local search that is not given the same checker reorders them into
     * violations the route gate never sees. The time windows make every reordering matter. Wire the same checker into
     * the local search (the sweeps do) and none of this happens.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Algorithm.class, names = {"CLARKE_WRIGHT", "PARTIAL_CLARKE_WRIGHT", "EXCHANGE_SIMPLE",
            "EXCHANGE_TWO_OPT", "EXCHANGE_INSERTION", "RELOCATE_SIMPLE", "RELOCATE_TWO_OPT", "RELOCATE_INSERTION",
            "TWO_OPT_STAR", "DESTROY_REPAIR"})
    void documentedLimitationANestedLocalSearchWithoutTheCheckerReordersAcceptedRoutesIntoViolations(
            Algorithm algorithm) {
        assertThat(uncheckedLocalSearch(algorithm).violations()).isPositive();
    }

    /**
     * The counterpart: merge and ALNS put a route to the gate after their local search has reordered it, so even an
     * unchecked local search cannot slip a violation past them; balance and k-medoids run no local search.
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(value = Algorithm.class, names = {"MERGE", "ALNS", "NODE_BALANCE", "CAPACITY_BALANCE", "K_MEDOIDS"})
    void theseAlgorithmsGateTheRouteTheLocalSearchReturnedOrRunNone(Algorithm algorithm) {
        assertThat(uncheckedLocalSearch(algorithm).violations()).isZero();
    }

    /**
     * Clarke-Wright appends the previous plans without customers last, each keeping its unit if no other plan took it,
     * otherwise taking a unit no plan uses through the assignment hook alone; the route gate is not asked. Here the
     * depot binding lives only in the gate: the new route at depot O2 takes O2's only unit (the only one carrying A's
     * demand of 6), and the empty O2 route is handed O1's unit. With the binding in the assignment as well, the empty
     * route is left without a unit instead.
     */
    @Test
    void documentedLimitationClarkeWrightHandsAnEmptyPreviousPlanAUnitWithoutAskingTheGate() {
        TestNode o2 = TestNode.origin("O2", 100, 0);
        TestNode d2 = TestNode.destination("D2", 100, 0);
        TestNode a = TestNode.customer("A", 100, 10, 6);
        TestTrackable u1 = new TestTrackable("U1", 5);
        TestTrackable u2 = new TestTrackable("U2", 6);
        List<TestTrackable> fleet = List.of(u1, u2);
        ConstraintModel rules = new ConstraintModel().withDemandCapacity(fleet)
                .withDepots(Map.of("U1", "O1", "U2", "O2"), Map.of("O1", "D1", "O2", "D2"));
        ConstraintModel capacityOnly = new ConstraintModel().withDemandCapacity(fleet);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(o2, a, d2));
        TestPlan emptyAtO2 = new TestPlan("E2", List.of(o2, d2));
        emptyAtO2.setTrackable(u2);
        ConstraintChecker<TestPlan> gate = ConstraintChecker.forPlans(rules);

        List<TestPlan> result = new TestClarkeWright(calculation,
                ConstraintAssignment.forPlans(fleet, capacityOnly, ConstraintAssignment.Scope.UNIT),
                new TestTwoOpt(calculation, gate), d2).withRouteFeasibility(gate).plan(o2, List.of(a), emptyAtO2);
        assertThat(result).hasSize(2);
        assertThat(result.getFirst().getTrackable()).isEqualTo(u2);
        assertThat(result.getLast().getCode()).isEqualTo("E2");
        assertThat(result.getLast().getTrackable()).isEqualTo(u1);
        assertThat(rules.violations(result.getLast())).singleElement().asString().startsWith("depot unit U1");

        List<TestPlan> bound = new TestClarkeWright(calculation,
                ConstraintAssignment.forPlans(fleet, rules, ConstraintAssignment.Scope.UNIT),
                new TestTwoOpt(calculation, gate), d2).withRouteFeasibility(gate).plan(o2, List.of(a), emptyAtO2);
        rules.assertSatisfied(bound);
        assertThat(bound.getLast().getTrackable()).isNull();
    }

    /**
     * Insertion never changes a route's unit: its checker judges the unit the route already holds, so a customer that
     * would fit only if the route moved to an idle larger vehicle is not inserted. Judging any unit instead
     * ({@link ConstraintChecker#ofAnyUnit}) inserts it, but the route then outgrows its unit until the consumer
     * re-assigns the resources, which the templates that nest an insertion and re-assign afterwards (k-medoids,
     * destroy-repair, ALNS, exchange and relocate {@code INSERTION}) do, followed by their gate.
     */
    @Test
    void documentedLimitationInsertionJudgesTheUnitTheRouteAlreadyHolds() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode a = TestNode.customer("A", 0, 10, 8);
        TestNode b = TestNode.customer("B", 0, 20, 5);
        TestTrackable small = new TestTrackable("S", 10);
        TestTrackable large = new TestTrackable("L", 25);
        List<TestTrackable> fleet = List.of(small, large);
        ConstraintModel capacity = new ConstraintModel().withDemandCapacity(fleet);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(origin, a, b));

        List<TestPlan> plans = new ArrayList<>(List.of(new TestPlan("P", List.of(origin, a))));
        plans.getFirst().setTrackable(small);
        TestInsertion exact = new TestInsertion(calculation, ConstraintChecker.forPlans(capacity), false);
        assertThat(exact.insert(plans, List.of(b))).isEmpty();

        assertThat(new TestInsertion(calculation, ConstraintChecker.ofAnyUnit(capacity), false).insert(plans,
                List.of(b))).hasSize(1);
        assertThat(capacity.firstViolation(plans.getFirst())).isEqualTo("capacity 13 > 10");
        assertThat(ConstraintAssignment.forPlans(fleet, capacity, ConstraintAssignment.Scope.UNIT).assign(plans))
                .isTrue();
        assertThat(plans.getFirst().getTrackable()).isEqualTo(large);
        capacity.assertSatisfied(plans);
    }

}
