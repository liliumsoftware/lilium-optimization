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

import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Differential test of the reassign repair pass of {@link TrackableAssignment}: on seeded fleets and plan sets it must
 * end in exactly the assignment the loop of version 3.1.0 ended in, while asking the {@code assign(plan, unit)} hook
 * less often.
 *
 * <p>The 3.1.0 loop is embedded below as {@link CountingAssignment#reassignAsIn310}. It listed the idle units again for
 * every plan and, after a pass that had accepted a move, scanned every plan once more only to find nothing; the
 * current loop lists them once per accepted move and stops after the scan that follows the last move. The accepted
 * moves are the same, so the outcome is too; what the extra scan cost is one probe per (assigned plan, idle unit of
 * another category) pair.
 *
 * <p>The cost depends on the unit (route length times the unit's capacity, as in {@code SpeedAwareAssignment}):
 * with a cost that ignores the unit the pass never accepts a move and the comparison would be vacuous.
 */
class TrackableAssignmentReassignDifferentialTest {

    private static final int SEEDS = 200;

    private final TestNode origin = TestNode.origin("O", 0, 0);

    private static List<String> state(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getCode() + "=" + p.getTrackable() + " cost " + p.getCost()).toList();
    }

    /**
     * A plan with {@code customers} stops on a line, the last one {@code length} away from the depot.
     */
    private TestPlan plan(String code, int customers, int length) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        for (int i = 1; i <= customers; i++) {
            nodes.add(TestNode.customer(code + "-c" + i, 0, length * i / customers, 1));
        }
        return new TestPlan(code, nodes);
    }

    /**
     * Two to six plans of one to four customers on the fleet of {@link #fleet}. Every plan is first put on a random
     * free unit that carries it, or left without one when none does, so that cheaper idle units of other categories
     * are usually around.
     */
    private List<TestPlan> instance(Random random, CountingAssignment assignment) {
        List<TestTrackable> free = new ArrayList<>(assignment.getTrackables());
        Collections.shuffle(free, random);
        List<TestPlan> plans = new ArrayList<>();
        int planCount = 2 + random.nextInt(5);
        for (int p = 0; p < planCount; p++) {
            TestPlan plan = plan("p" + p, 1 + random.nextInt(4), 10 + random.nextInt(90));
            for (TestTrackable unit : free) {
                if (CapacityRules.fits(plan, unit)) {
                    plan.setTrackable(unit);
                    plan.setCostMultiplier(unit.getCapacity());
                    free.remove(unit);
                    break;
                }
            }
            plans.add(plan);
        }
        return plans;
    }

    /**
     * The probes one scan over {@code plans} makes when it accepts nothing: every assigned plan against every unit of
     * {@code pool} that no plan holds and that is of another category than the plan's own unit.
     */
    private static int probesOfOneScan(CountingAssignment assignment, List<TestPlan> plans, List<TestTrackable> pool) {
        List<TestTrackable> idle = pool.stream()
                .filter(unit -> plans.stream().noneMatch(p -> unit.equals(p.getTrackable()))).toList();
        int probes = 0;
        for (TestPlan plan : plans) {
            if (plan.getTrackable() == null) {
                continue;
            }
            TrackableCategory own = assignment.getCategory(plan.getTrackable());
            probes += (int) idle.stream().filter(unit -> !own.equals(assignment.getCategory(unit))).count();
        }
        return probes;
    }

    /**
     * Three to six resources of one or two units each, with capacities 1 to 6: the capacity is both the category and
     * the slowness of a unit.
     */
    private static CountingAssignment fleet(Random random) {
        List<TestTrackable> fleet = new ArrayList<>();
        int resources = 3 + random.nextInt(4);
        for (int t = 0; t < resources; t++) {
            fleet.add(new TestTrackable("T" + t, 1 + random.nextInt(6), 1 + random.nextInt(2), false));
        }
        return new CountingAssignment(fleet);
    }

    @Test
    void reassignEndsWhereTheLoopOf310EndedWithFewerAssignHookCalls() {
        long currentCalls = 0;
        long referenceCalls = 0;
        int seedsWithAMove = 0;
        int seedsWithAnUnassignedPlan = 0;
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            CountingAssignment assignment = fleet(random);
            List<TestPlan> input = instance(random, assignment);
            // Every third seed the pass may only draw from the first half of the pool.
            List<TestTrackable> pool = seed % 3 == 0
                    ? assignment.getTrackables().subList(0, assignment.getTrackables().size() / 2)
                    : assignment.getTrackables();

            List<TestPlan> current = PlanInvariants.deepCopyMutable(input);
            assignment.assignCalls = 0;
            assignment.reassign(current, pool);
            final int callsNow = assignment.assignCalls;

            List<TestPlan> reference = PlanInvariants.deepCopyMutable(input);
            assignment.assignCalls = 0;
            assignment.reassignAsIn310(reference, pool);
            final int calls310 = assignment.assignCalls;

            assertThat(state(current)).as("seed %d", seed).isEqualTo(state(reference));
            PlanInvariants.assertTrackablesAreDistinct(current);
            PlanInvariants.assertCustomerCountWithinCapacity(current);
            boolean moved = !state(current).equals(state(input));
            // After a pass that accepted a move the 3.1.0 loop scanned the final assignment once more: one probe for
            // every idle unit of another category of every assigned plan. Without a move the two loops are the same.
            assertThat(calls310 - callsNow).as("seed %d: hook calls saved (%d now, %d in 3.1.0)", seed, callsNow,
                    calls310).isEqualTo(moved ? probesOfOneScan(assignment, current, pool) : 0);
            if (moved) {
                seedsWithAMove++;
            }
            if (input.stream().anyMatch(p -> p.getTrackable() == null)) {
                seedsWithAnUnassignedPlan++;
            }
            currentCalls += callsNow;
            referenceCalls += calls310;
        }
        assertThat(seedsWithAMove).as("seeds on which reassign accepted a move").isGreaterThan(SEEDS / 2);
        assertThat(seedsWithAnUnassignedPlan).as("seeds with a plan the pass must leave alone").isPositive();
        // Measured over the 200 seeds: 2 639 hook calls now against 3 801 in 3.1.0; 127 seeds accept a move.
        assertThat(currentCalls).as("assign(plan, unit) calls: %d now, %d in 3.1.0", currentCalls, referenceCalls)
                .isLessThan(referenceCalls * 3 / 4);
    }

    /**
     * Capacity-rule assignment with a resource-dependent cost that counts the single-unit hook and carries the
     * reassign loop of version 3.1.0 next to the inherited one.
     */
    private static final class CountingAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private static final int MAX_MOVES = 100_000;

        private int assignCalls;

        private CountingAssignment(List<TestTrackable> trackables) {
            super(trackables);
        }

        /**
         * {@code TrackableAssignment#reassign(List, List)} as released in 3.1.0, verbatim but for the trace logging
         * and the WARN of the move cap.
         */
        private void reassignAsIn310(List<TestPlan> plans, List<TestTrackable> trackables) {
            boolean moved;
            int moves = 0;
            do {
                moved = false;
                for (int i = 0; i < plans.size(); i++) {
                    if (moves >= MAX_MOVES) {
                        return;
                    }
                    TestPlan plan = plans.get(i);
                    if (plan.getTrackable() == null) {
                        continue;
                    }
                    TrackableCategory category = getCategory(plan.getTrackable());
                    List<TestTrackable> idle = trackables.stream().filter(t -> plans.stream()
                            .noneMatch(p -> t.equals(p.getTrackable()))).toList();
                    for (TestTrackable trackable : idle) {
                        if (category.equals(getCategory(trackable))) {
                            continue;
                        }
                        TestPlan newPlan = plan.copy();
                        if (assign(newPlan, trackable) && compareReassign(plan, newPlan)) {
                            plans.set(i, newPlan);
                            moved = true;
                            moves++;
                            i = -1;
                            break;
                        }
                    }
                }
            } while (moved);
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            assignCalls++;
            if (!CapacityRules.assign(plan, trackable)) {
                return false;
            }
            plan.setCostMultiplier(trackable.getCapacity());
            return true;
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
            for (TestTrackable trackable : trackables) {
                if (CapacityRules.fits(plan, trackable)) {
                    return assign(plan, trackable);
                }
            }
            plan.setTrackable(null);
            return false;
        }

        @Override
        protected Comparator<TestTrackable> comparator(TestPlan plan) {
            return CapacityRules.comparator();
        }

        @Override
        protected TrackableCategory getCategory(TestTrackable trackable) {
            return CapacityRules.category(trackable);
        }

    }

}
