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
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The zone rule of the splice moves covers the <em>whole</em> moved segment. Under
 * {@link OptimizationType#LOCATION_ZONE} a plan may only hold customers whose zone its own zone lists
 * ({@code isNeighbor(plan zone, customer zone)}, the rule insertion applies to every customer it places).
 * {@link ExchangeRelocateType#SIMPLE} and {@link ExchangeRelocateType#TWO_OPT} splice segments in themselves, and they
 * used to look at the plans' zones and at the first stop of the first segment only: a chain could carry a customer
 * into a plan that does not list it, a plan without customers took anything, and an exchange never checked what the
 * first plan received.
 *
 * <p>All instances use directed (asymmetric) neighbour lists, because with symmetric lists the direction of the test
 * cannot be told apart.
 */
class ExchangeRelocateZoneSegmentTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static TestAssignment fleet(int units) {
        List<TestTrackable> fleet = new ArrayList<>();
        for (int i = 0; i < units; i++) {
            fleet.add(new TestTrackable("T" + i, 20));
        }
        return new TestAssignment(fleet);
    }

    private static TestPlan plan(String code, String zone, TestNode... customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        nodes.addAll(List.of(customers));
        return new TestPlan(code, nodes, zone);
    }

    private static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode()));
            plan.getCustomers().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

    private static TestInsertion insertion(MatrixCostCalculation calculation) {
        return new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
    }

    // ---------------------------------------------------------------- relocate: the tail of a chain

    /**
     * A random instance with three or four zones whose neighbour lists are drawn independently per direction (each
     * zone lists itself), customers dealt out to plans whose zone lists them, so the start has no violation. A plan
     * may be left without customers, which is the target the splice relocation treats specially.
     */
    private static Zoned zoned(long seed) {
        Random random = new Random(seed);
        int zoneCount = 3 + random.nextInt(2);
        Map<String, List<String>> neighbours = new LinkedHashMap<>();
        for (int zone = 0; zone < zoneCount; zone++) {
            List<String> listed = new ArrayList<>(List.of("Z" + zone));
            for (int other = 0; other < zoneCount; other++) {
                if (other != zone && random.nextBoolean()) {
                    listed.add("Z" + other);
                }
            }
            neighbours.put("Z" + zone, listed);
        }
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE, neighbours);
        int planCount = zoneCount + random.nextInt(2);
        List<List<TestNode>> buckets = new ArrayList<>();
        for (int i = 0; i < planCount; i++) {
            buckets.add(new ArrayList<>(List.of(ORIGIN)));
        }
        List<TestNode> customers = new ArrayList<>();
        int customerCount = 8 + random.nextInt(5);
        for (int i = 0; i < customerCount; i++) {
            TestNode customer = TestNode.customer("C" + i, "Z" + random.nextInt(zoneCount), random.nextInt(101) - 50,
                    random.nextInt(101) - 50);
            customers.add(customer);
            List<Integer> admitting = new ArrayList<>();
            for (int plan = 0; plan < planCount; plan++) {
                if (calculation.isNeighbor("Z" + plan % zoneCount, customer.getZone())) {
                    admitting.add(plan);
                }
            }
            buckets.get(admitting.get(random.nextInt(admitting.size()))).add(customer);
        }
        List<TestNode> allNodes = new ArrayList<>(List.of(ORIGIN));
        allNodes.addAll(customers);
        calculation.initializeCostMatrix(allNodes);
        List<TestPlan> plans = new ArrayList<>();
        for (int plan = 0; plan < planCount; plan++) {
            plans.add(new TestPlan("P" + plan, buckets.get(plan), "Z" + plan % zoneCount));
        }
        assertThat(InterRoutePlans.zoneViolations(calculation, plans)).as("seed %d starts clean", seed).isEmpty();
        return new Zoned(calculation, customers, plans, PlanInvariants.referenceTotalCost(plans));
    }

    // ---------------------------------------------------------------- relocate: a target without customers

    @ParameterizedTest
    @CsvSource({"SIMPLE, 150, 'PA,b,a,c'", "TWO_OPT, 150, 'PA,b,a,c'", "INSERTION, 120, 'PA,a,c,b'"})
    void aRelocatedChainNeverCarriesACustomerIntoAPlanWhoseZoneDoesNotListIt(ExchangeRelocateType type, long expected,
            String expectedRoute) {
        // O(0,0); a:Z1 (0,100), c:Z3 (0,110), b:Z2 (0,120). Z2 lists Z1 but not Z3.
        // PA(Z1) [O, a, c] = 110 and PB(Z2) [O, b] = 120: 230 before.
        //
        // The chain [a, c] placed in front of b gives PB [O, a, c, b] = 120 and empties PA: the cheapest move, and the
        // one SIMPLE / TWO_OPT used to take, although it parks c (Z3) in a Z2 plan. It is refused now. What is left:
        //  - a alone into PB: [O, c] (110) + [O, a, b] (120) = 230, no improvement;
        //  - b into PA (Z1 lists Z2). SIMPLE / TWO_OPT try the slot in front of a first: [O, b, a, c]
        //    = 120 + 20 + 10 = 150 < 230, accepted, PB is emptied and dropped, and a single plan has no further move
        //    (the local search is a no-op here). INSERTION picks the cheapest slot, behind c: [O, a, c, b] = 120.
        TestNode a = TestNode.customer("a", "Z1", 0, 100);
        TestNode c = TestNode.customer("c", "Z3", 0, 110);
        TestNode b = TestNode.customer("b", "Z2", 0, 120);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1", "Z2", "Z3"), "Z2", List.of("Z2", "Z1"), "Z3", List.of("Z3", "Z1")));
        calculation.initializeCostMatrix(List.of(ORIGIN, a, c, b));
        TestAssignment assignment = fleet(2);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("PA", "Z1", a, c), plan("PB", "Z2", b)));
        assertThat(assignment.assign(plans)).isTrue();
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(230);

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                insertion(calculation), type, 10, 2).apply(plans);

        assertThat(InterRoutePlans.zoneViolations(calculation, result)).isEmpty();
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(expected);
        assertThat(routes(result)).containsExactly(List.of(expectedRoute.split(",")));
        PlanInvariants.assertValidSolution(result, ORIGIN, null, List.of(a, c, b));
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void aPlanWithoutCustomersDoesNotReceiveACustomerItsZoneDoesNotList(ExchangeRelocateType type) {
        // Z1 lists Z2, but Z2 does not list Z1. PA(Z1) [O, a, x] = 10 + 110 = 120, PB(Z2) [O] has no customer.
        // Opening PB for a would pay off ([O, x] (100) + [O, a] (10) = 110), and a target without customers skips the
        // nearest-neighbour test, so nothing but the zone rule stands in the way: the plans must stay as they are.
        TestNode a = TestNode.customer("a", "Z1", 0, 10);
        TestNode x = TestNode.customer("x", "Z1", 100, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1", "Z2"), "Z2", List.of("Z2")));
        calculation.initializeCostMatrix(List.of(ORIGIN, a, x));
        TestAssignment assignment = fleet(2);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("PA", "Z1", a, x), plan("PB", "Z2")));
        assertThat(assignment.assign(plans)).isTrue();
        List<TestPlan> snapshot = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                insertion(calculation), type, 10, 1).apply(plans);

        assertThat(InterRoutePlans.zoneViolations(calculation, result)).isEmpty();
        assertThat(result).isEqualTo(snapshot);
    }

    // ---------------------------------------------------------------- exchange: both segments

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void aPlanWithoutCustomersStillReceivesACustomerItsZoneLists(ExchangeRelocateType type) {
        // The control for the test above, with the lists the other way round: Z2 lists Z1 now, so PB(Z2) may open for
        // a: [O, x] (100) + [O, a] (10) = 110 < 120. Without it the refusal above could be a plain "never opens".
        TestNode a = TestNode.customer("a", "Z1", 0, 10);
        TestNode x = TestNode.customer("x", "Z1", 100, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1", "Z2"), "Z2", List.of("Z2", "Z1")));
        calculation.initializeCostMatrix(List.of(ORIGIN, a, x));
        TestAssignment assignment = fleet(2);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("PA", "Z1", a, x), plan("PB", "Z2")));
        assertThat(assignment.assign(plans)).isTrue();

        List<TestPlan> result = new TestRelocate(calculation, assignment, new NoOpLocalSearch(),
                insertion(calculation), type, 10, 1).apply(plans);

        assertThat(InterRoutePlans.zoneViolations(calculation, result)).isEmpty();
        assertThat(routes(result)).containsExactly(List.of("PA", "x"), List.of("PB", "a"));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(110);
    }

    // ---------------------------------------------------------------- seeded sweep

    @ParameterizedTest
    @CsvSource({"SIMPLE, true", "SIMPLE, false", "TWO_OPT, true", "TWO_OPT, false", "INSERTION, true",
            "INSERTION, false"})
    void anExchangeChecksBothSegmentsAgainstThePlanThatReceivesThem(ExchangeRelocateType type, boolean offenderFirst) {
        // a:Z1 (0,100), c:Z3 (0,110), f:Z2 (0,120) lie up the y axis, b:Z2 (100,0), e:Z1 (110,0) along the x axis.
        // PA(Z1) [O, a, c, e] = 100 + 10 + 220 = 330, PB(Z2) [O, b, f] = 100 + 220 = 320: 650 before.
        // Z1 lists every zone, Z2 lists Z1 but not Z3.
        //
        // Swapping [a, c] against b sorts the axes out (PA [O, b, e] = 110, PB [O, a, c, f] = 120: 230) but parks c
        // (Z3) in the Z2 plan. It is the first improving swap the scan meets: with PA first it is the first plan's
        // segment whose second stop offends, with PB first it is the *second* plan's segment (reached through cross),
        // which the search used not to check at all. The legal way to the same total is e against f:
        // PA [O, a, c, f] = 120, PB [O, b, e] = 110, where PA(Z1) may hold f (Z2) and PB(Z2) may hold e (Z1).
        // INSERTION always applied the rule to every customer it places; it is the control here, and as it chooses
        // the slots itself only the improvement is asserted for it, not the route.
        TestNode a = TestNode.customer("a", "Z1", 0, 100);
        TestNode c = TestNode.customer("c", "Z3", 0, 110);
        TestNode e = TestNode.customer("e", "Z1", 110, 0);
        TestNode b = TestNode.customer("b", "Z2", 100, 0);
        TestNode f = TestNode.customer("f", "Z2", 0, 120);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1", "Z2", "Z3"), "Z2", List.of("Z2", "Z1"), "Z3", List.of("Z3", "Z1")));
        calculation.initializeCostMatrix(List.of(ORIGIN, a, c, e, b, f));
        TestAssignment assignment = fleet(2);
        TestPlan first = plan("PA", "Z1", a, c, e);
        TestPlan second = plan("PB", "Z2", b, f);
        List<TestPlan> plans = new ArrayList<>(offenderFirst ? List.of(first, second) : List.of(second, first));
        assertThat(assignment.assign(plans)).isTrue();
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(650);

        List<TestPlan> result = new TestExchange(calculation, assignment, new NoOpLocalSearch(),
                insertion(calculation), type, 10, 2, true).apply(plans);

        assertThat(InterRoutePlans.zoneViolations(calculation, result)).isEmpty();
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(650);
        if (type != ExchangeRelocateType.INSERTION) {
            assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(230);
            assertThat(routes(result)).containsExactlyInAnyOrder(List.of("PA", "a", "c", "f"),
                    List.of("PB", "b", "e"));
        }
        PlanInvariants.assertValidSolution(result, ORIGIN, null, List.of(a, c, e, b, f));
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void noMoveOfASeededZonedInstanceBreaksTheZoneRule(ExchangeRelocateType type) {
        int improved = 0;
        int runs = 0;
        for (long seed = 1; seed <= 12; seed++) {
            Zoned zoned = zoned(seed);
            int chain = 1 + (int) (seed % 3);
            for (int variant = 0; variant < 3; variant++) {
                List<TestPlan> plans = PlanInvariants.deepCopyMutable(zoned.plans);
                TestAssignment assignment = fleet(plans.size());
                assertThat(assignment.assign(plans)).isTrue();
                TestOpenTwoOpt twoOpt = new TestOpenTwoOpt(zoned.calculation, new AlwaysFeasibleChecker());

                List<TestPlan> result = variant == 0
                        ? new TestRelocate(zoned.calculation, assignment, twoOpt, insertion(zoned.calculation), type,
                        zoned.customers.size(), chain).apply(plans)
                        : new TestExchange(zoned.calculation, assignment, twoOpt, insertion(zoned.calculation), type,
                                zoned.customers.size(), chain, variant == 2).apply(plans);

                assertThat(InterRoutePlans.zoneViolations(zoned.calculation, result))
                        .as("seed %d, %s, variant %d", seed, type, variant).isEmpty();
                PlanInvariants.assertAllCustomersVisitedExactlyOnce(result, zoned.customers);
                PlanInvariants.assertTrackablesAreDistinct(result);
                assertThat(PlanInvariants.referenceTotalCost(result)).as("seed %d, %s, variant %d", seed, type, variant)
                        .isLessThanOrEqualTo(zoned.before);
                improved += PlanInvariants.referenceTotalCost(result) < zoned.before ? 1 : 0;
                runs++;
            }
        }
        // The sweep only means something if moves are actually made: random plans leave plenty to improve.
        assertThat(improved).as("runs that accepted a move, of %d", runs).isGreaterThan(runs * 3 / 4);
    }

    private record Zoned(MatrixCostCalculation calculation, List<TestNode> customers, List<TestPlan> plans,
                         long before) {
    }

}
