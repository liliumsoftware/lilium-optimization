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

package com.github.liliumsoftware.optimization.assignment;

import com.github.liliumsoftware.optimization.support.CompatibilityAssignment;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestSecondDispatchAssignment;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link TrackableAssignment#isAugmentingPathRepair()}: the auditor's instance where the one-hand-over relocate pass
 * fails although every plan can be assigned, every entry point against a brute-force perfect-matching oracle on seeded
 * random compatibility structures, exact equality with the default whenever the greedy step succeeds (result and hook
 * calls), and the withheld units (other plans, idle units of a zone-group list, the second-dispatch pool).
 */
class TrackableAssignmentAugmentingPathTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static TestPlan plan(String code, int customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN));
        for (int i = 0; i < customers; i++) {
            nodes.add(TestNode.customer(code + "-c" + i, 10 * (i + 1), 0, 1));
        }
        return new TestPlan(code, nodes);
    }

    private static List<String> units(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getCode() + "=" + p.getTrackable()).toList();
    }

    // ---------------------------------------------------------------- the auditor's instance

    /**
     * Units are offered by code: U1 (capacity 2), U2 (3), U3 (1). Greedy gives pX (1 customer) U1 and pY (2) U2, so pZ
     * (3) fits nothing free. Relocate fails: pZ cannot take U1, and taking U2 leaves pY only U3, too small. The
     * assignment pX=U3, pY=U1, pZ=U2 needs two simultaneous hand-overs.
     */
    private static TestAssignment auditorsFleet(boolean augmentingPaths) {
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("U1", 2), new TestTrackable("U2", 3),
                new TestTrackable("U3", 1)), Comparator.comparing(TestTrackable::getCode));
        return augmentingPaths ? assignment.withAugmentingPaths() : assignment;
    }

    private static List<TestPlan> auditorsPlans() {
        return new ArrayList<>(List.of(plan("pX", 1), plan("pY", 2), plan("pZ", 3)));
    }

    /**
     * Whether every plan of {@code plans} can get its own unit of {@code pool}, by exhaustive search.
     */
    private static boolean perfectMatchingExists(CompatibilityAssignment assignment, List<TestPlan> plans,
            List<TestTrackable> pool) {
        return extend(assignment, plans, pool, 0, new boolean[pool.size()]);
    }

    private static boolean extend(CompatibilityAssignment assignment, List<TestPlan> plans, List<TestTrackable> pool,
            int plan, boolean[] used) {
        if (plan == plans.size()) {
            return true;
        }
        for (int u = 0; u < pool.size(); u++) {
            if (!used[u] && assignment.fits(plans.get(plan), pool.get(u))) {
                used[u] = true;
                boolean found = extend(assignment, plans, pool, plan + 1, used);
                used[u] = false;
                if (found) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void assertCompleteAndValid(CompatibilityAssignment assignment, List<TestPlan> plans,
            List<TestTrackable> pool, String what) {
        Set<TestTrackable> taken = Collections.newSetFromMap(new IdentityHashMap<>());
        List<TestTrackable> seen = new ArrayList<>();
        for (TestPlan plan : plans) {
            TestTrackable unit = plan.getTrackable();
            assertThat(unit).as("%s: %s holds a unit", what, plan.getCode()).isNotNull();
            assertThat(pool).as("%s: %s holds a unit of the pool", what, plan.getCode()).contains(unit);
            assertThat(assignment.fits(plan, unit)).as("%s: %s accepts %s", what, plan.getCode(), unit).isTrue();
            assertThat(seen).as("%s: %s booked twice", what, unit).doesNotContain(unit);
            seen.add(unit);
            taken.add(unit);
        }
    }

    private static boolean run(int entry, CompatibilityAssignment assignment, List<TestPlan> plans) {
        return switch (entry) {
            case 0 -> assignment.assign(plans);
            case 1 -> assignment.assign(new ArrayList<>(), plans);
            case 2 -> assignment.assignAndExchange(plans);
            default -> assignment.assignWithTrackables(plans, assignment.getTrackables());
        };
    }

    // ---------------------------------------------------------------- random structures against an oracle

    @Test
    void theAuditorsInstanceDefeatsRelocateButNotTheMatching() {
        List<TestPlan> byDefault = auditorsPlans();
        assertThat(auditorsFleet(false).assign(new ArrayList<>(), byDefault)).isFalse();
        assertThat(units(byDefault)).containsExactly("pX=U1#0", "pY=U2#0", "pZ=null");

        List<TestPlan> matched = auditorsPlans();
        assertThat(auditorsFleet(true).assign(new ArrayList<>(), matched)).isTrue();
        assertThat(units(matched)).containsExactly("pX=U3#0", "pY=U1#0", "pZ=U2#0");
    }

    @Test
    void everyEntryPointThatCanFailIsCompletedOnTheAuditorsInstance() {
        Map<String, Function<TrackableAssignment<TestPlan, TestTrackable>, Function<List<TestPlan>, Boolean>>> entries =
                Map.of(
                        "assign(List)", a -> a::assign,
                        "assignGreedy", a -> plans -> a.assignGreedy(List.of(), plans),
                        "assignWithTrackables", a -> plans -> a.assignWithTrackables(plans, a.getTrackables()),
                        "assign(List, List)", a -> plans -> a.assign(new ArrayList<>(), plans),
                        "assignAndExchange", a -> a::assignAndExchange);
        for (var entry : entries.entrySet()) {
            List<TestPlan> byDefault = auditorsPlans();
            assertThat(entry.getValue().apply(auditorsFleet(false)).apply(byDefault)).as(entry.getKey()).isFalse();

            List<TestPlan> matched = auditorsPlans();
            assertThat(entry.getValue().apply(auditorsFleet(true)).apply(matched)).as(entry.getKey()).isTrue();
            assertThat(units(matched)).as(entry.getKey()).containsExactly("pX=U3#0", "pY=U1#0", "pZ=U2#0");
        }
    }

    @Test
    void theSinglePlanEntryPointsAreUnaffected() {
        // Two plans hold U1 and U2; the third fits only U2. The single-plan overloads never move the other plans.
        TestAssignment assignment = auditorsFleet(true);
        List<TestPlan> holders = auditorsPlans().subList(0, 2);
        holders.get(0).setTrackable(assignment.getTrackables().get(0));
        holders.get(1).setTrackable(assignment.getTrackables().get(1));

        assertThat(assignment.assign(holders, plan("pZ", 3))).isFalse();
        assertThat(assignment.assignWithTrackables(holders, plan("pZ", 3), assignment.getTrackables())).isFalse();
        assertThat(units(holders)).containsExactly("pX=U1#0", "pY=U2#0");
    }

    @Test
    void whenNoCompleteAssignmentExistsThePlansStayAsTheGreedyStepLeftThem() {
        // Four plans, three units: no matching can help, so nothing is probed beyond the greedy step and the plans
        // keep exactly the default outcome.
        List<TestPlan> byDefault = auditorsPlans();
        byDefault.add(plan("pW", 1));
        List<TestPlan> matched = auditorsPlans();
        matched.add(plan("pW", 1));
        TestAssignment plain = auditorsFleet(false);
        TestAssignment augmenting = auditorsFleet(true);

        assertThat(plain.assign(byDefault)).isFalse();
        assertThat(augmenting.assign(matched)).isFalse();

        assertThat(units(matched)).containsExactlyElementsOf(units(byDefault));
        assertThat(augmenting.hookCalls()).isEqualTo(plain.hookCalls());
    }

    @Test
    void everyEntryPointSucceedsExactlyWhenTheOracleFindsACompleteAssignment() {
        Random random = new Random(42);
        int completedBeyondTheDefault = 0;
        for (int trial = 0; trial < 400; trial++) {
            Instance instance = Instance.random(random);
            CompatibilityAssignment assignment = instance.assignment(true);
            CompatibilityAssignment plain = instance.assignment(false);
            List<TestTrackable> fleet = assignment.getTrackables();

            // whole pool
            List<TestPlan> plans = instance.plans(assignment);
            boolean exists = perfectMatchingExists(assignment, plans, fleet);
            assertThat(assignment.assign(plans)).as("trial %d assign(List)", trial).isEqualTo(exists);
            if (exists) {
                assertCompleteAndValid(assignment, plans, fleet, "assign(List)");
                completedBeyondTheDefault += plain.assign(instance.plans(plain)) ? 0 : 1;
            }
            plans = instance.plans(assignment);
            assertThat(assignment.assignAndExchange(plans)).as("trial %d assignAndExchange", trial).isEqualTo(exists);
            if (exists) {
                assertCompleteAndValid(assignment, plans, fleet, "assignAndExchange");
            }

            // a random sub-pool
            List<TestTrackable> subPool = fleet.stream().filter(unit -> random.nextBoolean()).toList();
            plans = instance.plans(assignment);
            exists = perfectMatchingExists(assignment, plans, subPool);
            assertThat(assignment.assignWithTrackables(plans, subPool)).as("trial %d sub-pool", trial)
                    .isEqualTo(exists);
            if (exists) {
                assertCompleteAndValid(assignment, plans, subPool, "assignWithTrackables");
            }

            // units held by other plans are out of reach
            List<TestPlan> others = new ArrayList<>();
            for (TestTrackable unit : fleet) {
                if (random.nextInt(3) == 0) {
                    TestPlan other = plan("O" + others.size(), 0);
                    other.setTrackable(unit);
                    others.add(other);
                }
            }
            List<TestTrackable> free = fleet.stream()
                    .filter(unit -> others.stream().noneMatch(o -> unit.equals(o.getTrackable()))).toList();
            plans = instance.plans(assignment);
            exists = perfectMatchingExists(assignment, plans, free);
            assertThat(assignment.assignGreedy(others, plans)).as("trial %d assignGreedy", trial).isEqualTo(exists);
            if (exists) {
                assertCompleteAndValid(assignment, plans, free, "assignGreedy");
            }
            plans = instance.plans(assignment);
            assertThat(assignment.assign(others, plans)).as("trial %d assign(List, List)", trial).isEqualTo(exists);
            if (exists) {
                assertCompleteAndValid(assignment, plans, free, "assign(List, List)");
            }
        }
        assertThat(completedBeyondTheDefault).as("instances the default greedy step could not assign").isPositive();
    }

    @Test
    void whenTheGreedyStepSucceedsResultAndHookCallsAreExactlyTheDefault() {
        Random random = new Random(1_234);
        int compared = 0;
        for (int trial = 0; trial < 400; trial++) {
            Instance instance = Instance.random(random);
            for (int entry = 0; entry < 4; entry++) {
                CompatibilityAssignment plain = instance.assignment(false);
                CompatibilityAssignment augmenting = instance.assignment(true);
                List<TestPlan> byDefault = instance.plans(plain);
                List<TestPlan> matched = instance.plans(augmenting);
                boolean defaultResult = run(entry, plain, byDefault);
                final boolean result = run(entry, augmenting, matched);
                // the greedy step is the same in every entry point here: it succeeds when the plain greedy call does
                CompatibilityAssignment greedyOnly = instance.assignment(false);
                if (!greedyOnly.assign(instance.plans(greedyOnly))) {
                    continue;
                }
                assertThat(defaultResult).isTrue();
                compared++;
                assertThat(result).as("trial %d entry %d", trial, entry).isTrue();
                assertThat(units(matched)).as("trial %d entry %d", trial, entry)
                        .containsExactlyElementsOf(units(byDefault));
                assertThat(augmenting.hookCalls()).as("trial %d entry %d", trial, entry)
                        .isEqualTo(plain.hookCalls());
            }
        }
        assertThat(compared).isGreaterThan(200);
    }

    @Test
    void probesRunOnCopiesOncePerPairAndOnlyChangedPlansAreReassigned() {
        // pX keeps nothing it had: it starts on U1 and moves to U3; pY moves U2 -> U1; pZ is new. Every probe is on a
        // copy; the plans themselves get exactly one call each, with their final unit.
        Map<String, List<String>> fits = Map.of("pX", List.of("U1", "U3"), "pY", List.of("U1", "U2"),
                "pZ", List.of("U2"));
        CompatibilityAssignment assignment = new CompatibilityAssignment(
                List.of(new TestTrackable("U1", 0), new TestTrackable("U2", 0), new TestTrackable("U3", 0)),
                (plan, unit) -> fits.get(plan.getCode()).contains(unit.getCode()),
                Comparator.comparing(TestTrackable::getCode), true);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("pX", 0), plan("pY", 0), plan("pZ", 0)));
        Set<TestPlan> originals = Collections.newSetFromMap(new IdentityHashMap<>());
        originals.addAll(plans);

        assertThat(assignment.assign(plans)).isTrue();

        assertThat(units(plans)).containsExactly("pX=U3#0", "pY=U1#0", "pZ=U2#0");
        List<CompatibilityAssignment.Call> calls = assignment.unitCalls();
        List<String> onPlans = calls.stream().filter(c -> originals.contains(c.plan()))
                .map(c -> c.plan().getCode() + "=" + c.unit()).toList();
        assertThat(onPlans).as("one assignment per changed plan, in list order")
                .containsExactly("pX=U3#0", "pY=U1#0", "pZ=U2#0");
        List<String> probes = calls.stream().filter(c -> !originals.contains(c.plan()))
                .map(c -> c.plan().getCode() + "=" + c.unit()).toList();
        assertThat(probes).doesNotHaveDuplicates();
        assertThat(probes).as("the greedy pairs of pX and pY are never probed").doesNotContain("pX=U1#0", "pY=U2#0");
    }

    @Test
    void aPlanWhoseUnitSurvivesTheMatchingIsLeftUntouched() {
        // pA takes U1 greedily and keeps it; pB took U2 but must hand it to pC and move to U3.
        Map<String, List<String>> fits = Map.of("pA", List.of("U1"), "pB", List.of("U2", "U3"), "pC", List.of("U2"));
        CompatibilityAssignment assignment = new CompatibilityAssignment(
                List.of(new TestTrackable("U1", 0), new TestTrackable("U2", 0), new TestTrackable("U3", 0)),
                (plan, unit) -> fits.get(plan.getCode()).contains(unit.getCode()),
                Comparator.comparing(TestTrackable::getCode), true);
        List<TestPlan> plans = new ArrayList<>(List.of(plan("pA", 0), plan("pB", 0), plan("pC", 0)));
        TestPlan holder = plans.getFirst();

        assertThat(assignment.assign(plans)).isTrue();

        assertThat(units(plans)).containsExactly("pA=U1#0", "pB=U3#0", "pC=U2#0");
        assertThat(assignment.unitCalls()).noneMatch(call -> call.plan() == holder);
    }

    @Test
    void unitsHeldByOtherPlansStayOutOfReachEvenWhenTheyWouldCompleteTheAssignment() {
        // Without the other plan's U1 the auditor's plans cannot all be assigned (pZ needs U2, pY then needs U1).
        TestAssignment assignment = auditorsFleet(true);
        TestPlan other = plan("other", 0);
        other.setTrackable(assignment.getTrackables().getFirst());
        List<TestPlan> plans = auditorsPlans();

        assertThat(assignment.assign(new ArrayList<>(List.of(other)), plans)).isFalse();
        assertThat(assignment.assignGreedy(List.of(other), auditorsPlans())).isFalse();
        assertThat(plans).noneMatch(p -> assignment.getTrackables().getFirst().equals(p.getTrackable()));
    }

    // ---------------------------------------------------------------- withheld units

    @Test
    void idleUnitsWithheldByAZoneGroupListStayOutOfReach() {
        // The group holds U1 and U2; U3 is idle and withheld. pZ needs U2, so pY needs U1 and pX needs U3: the
        // matching over the group's own units cannot do it, and it must not reach for U3.
        TestAssignment assignment = auditorsFleet(true);
        List<TestPlan> group = auditorsPlans();
        group.get(0).setTrackable(assignment.getTrackables().get(0));
        group.get(1).setTrackable(assignment.getTrackables().get(1));
        List<TestPlan> heldUnitsOnly = assignment.withoutIdleUnits(List.of(), group);

        assertThat(assignment.assign(heldUnitsOnly, group)).isFalse();
        assertThat(group).noneMatch(p -> assignment.getTrackables().get(2).equals(p.getTrackable()));

        List<TestPlan> again = auditorsPlans();
        again.get(0).setTrackable(assignment.getTrackables().get(0));
        again.get(1).setTrackable(assignment.getTrackables().get(1));
        assertThat(assignment.assignGreedy(assignment.withoutIdleUnits(List.of(), again), again)).isFalse();
        assertThat(again).noneMatch(p -> assignment.getTrackables().get(2).equals(p.getTrackable()));
    }

    @Test
    void theSecondDispatchPoolBoundsTheMatching() {
        // Largest unit first. After the narrowing only the returning units R2 (capacity 2) and R3 (capacity 3) are
        // left; the one-way U1 (capacity 1) is dropped.
        TestSecondDispatchAssignment assignment = new TestSecondDispatchAssignment(List.of(
                new TestTrackable("U1", 1), new TestTrackable("R2", 2, 1, true),
                new TestTrackable("R3", 3, 1, true))).preferringLargest().withAugmentingPaths();
        List<TestPlan> firstRuns = new ArrayList<>(List.of(plan("a", 3), plan("b", 2), plan("c", 1)));
        assertThat(assignment.assign(firstRuns)).isTrue();
        assignment.secondDispatchOnly(firstRuns);
        assertThat(assignment.currentTrackables()).extracting(TestTrackable::getCode)
                .containsExactlyInAnyOrder("R2", "R3");

        // pX (1 customer) grabs R3 and pY (3) is refused; the matching moves pX to R2, inside the narrowed pool.
        List<TestPlan> pair = new ArrayList<>(List.of(plan("pX", 1), plan("pY", 3)));
        assertThat(assignment.assign(pair)).isTrue();
        assertThat(units(pair)).containsExactly("pX=R2#0", "pY=R3#0");

        // Three plans need U1, which the narrowed pool no longer offers: no matching, and U1 is never handed out.
        List<TestPlan> three = new ArrayList<>(List.of(plan("pX", 1), plan("pY", 2), plan("pZ", 3)));
        assertThat(assignment.assign(three)).isFalse();
        assertThat(three).noneMatch(p -> p.getTrackable() != null && p.getTrackable().getCode().equals("U1"));

        // The same three plans against the whole fleet do get a unit each.
        TestSecondDispatchAssignment whole = new TestSecondDispatchAssignment(List.of(
                new TestTrackable("U1", 1), new TestTrackable("R2", 2, 1, true),
                new TestTrackable("R3", 3, 1, true))).preferringLargest().withAugmentingPaths();
        List<TestPlan> same = new ArrayList<>(List.of(plan("pX", 1), plan("pY", 2), plan("pZ", 3)));
        assertThat(whole.assign(same)).isTrue();
        assertThat(units(same)).containsExactly("pX=U1#0", "pY=R2#0", "pZ=R3#0");
    }

    /**
     * A seeded random instance: plans P0.., units U0.. (capacity 1, unused), a random relation and a random preference
     * order over the units.
     */
    private record Instance(int plans, List<TestTrackable> fleet, boolean[][] accepts, int[] rank) {

        static Instance random(Random random) {
            int plans = 1 + random.nextInt(6);
            int units = 1 + random.nextInt(7);
            List<TestTrackable> fleet = new ArrayList<>();
            for (int u = 0; u < units; u++) {
                fleet.add(new TestTrackable("U" + u, 1));
            }
            double density = 0.2 + 0.6 * random.nextDouble();
            boolean[][] accepts = new boolean[plans][units];
            for (boolean[] row : accepts) {
                for (int u = 0; u < units; u++) {
                    row[u] = random.nextDouble() < density;
                }
            }
            int[] rank = new int[units];
            List<Integer> order = new ArrayList<>();
            for (int u = 0; u < units; u++) {
                order.add(u);
            }
            Collections.shuffle(order, random);
            for (int position = 0; position < units; position++) {
                rank[order.get(position)] = position;
            }
            return new Instance(plans, fleet, accepts, rank);
        }

        private static int index(String code) {
            return Integer.parseInt(code.substring(1));
        }

        CompatibilityAssignment assignment(boolean augmentingPaths) {
            return new CompatibilityAssignment(fleet, (plan, unit) -> accepts[index(plan.getCode())][index(
                    unit.getCode())], Comparator.comparingInt(unit -> rank[index(unit.getCode())]), augmentingPaths);
        }

        /**
         * Fresh plans; every plan holds a stale unit from before the call, which the entry points must ignore.
         */
        List<TestPlan> plans(CompatibilityAssignment assignment) {
            List<TestPlan> result = new ArrayList<>();
            for (int p = 0; p < plans; p++) {
                TestPlan plan = plan("P" + p, 0);
                plan.setTrackable(assignment.getTrackables().get(p % fleet.size()));
                result.add(plan);
            }
            return result;
        }
    }

}
