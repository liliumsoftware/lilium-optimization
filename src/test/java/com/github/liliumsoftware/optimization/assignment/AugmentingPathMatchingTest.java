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

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.function.IntFunction;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AugmentingPathMatching} against an independent brute-force matcher (a dynamic programme over the subsets of
 * units) on seeded random compatibility structures: the matching it returns is valid, uses only accepted pairs, keeps
 * every initially matched plan matched, and is maximum. Also pins determinism, the preference order, the memoised
 * probes, the iterative search on a long path and the input checks.
 */
class AugmentingPathMatchingTest {

    private static final int NONE = -1;

    /**
     * Size of a maximum matching by exhaustive search: for each plan in turn, leave it unmatched or give it any
     * accepted unit not used yet; memoised on (plan, used units).
     */
    private static int bruteForceMaximum(boolean[][] accepts, int units) {
        return best(accepts, units, 0, 0, new HashMap<>());
    }

    private static int best(boolean[][] accepts, int units, int plan, int used, Map<Long, Integer> memo) {
        if (plan == accepts.length) {
            return 0;
        }
        long key = ((long) plan << 32) | used;
        Integer known = memo.get(key);
        if (known != null) {
            return known;
        }
        int result = best(accepts, units, plan + 1, used, memo);
        for (int unit = 0; unit < units; unit++) {
            if (accepts[plan][unit] && (used & (1 << unit)) == 0) {
                result = Math.max(result, 1 + best(accepts, units, plan + 1, used | (1 << unit), memo));
            }
        }
        memo.put(key, result);
        return result;
    }

    private static boolean[][] random(Random random, int plans, int units, double density) {
        boolean[][] accepts = new boolean[plans][units];
        for (boolean[] row : accepts) {
            for (int unit = 0; unit < units; unit++) {
                row[unit] = random.nextDouble() < density;
            }
        }
        return accepts;
    }

    private static IntFunction<int[]> shuffledPreferences(Random random, int plans, int units) {
        int[][] orders = new int[plans][];
        for (int plan = 0; plan < plans; plan++) {
            int[] order = IntStream.range(0, units).toArray();
            for (int i = units - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int swap = order[i];
                order[i] = order[j];
                order[j] = swap;
            }
            orders[plan] = order;
        }
        return plan -> orders[plan];
    }

    private static IntFunction<int[]> identityPreferences(int units) {
        return plan -> IntStream.range(0, units).toArray();
    }

    /**
     * A greedy start: plans in order take the first accepted free unit of their preference order, but only when a coin
     * says so, so the start is an arbitrary valid matching rather than always the greedy one.
     */
    private static int[] randomStart(Random random, boolean[][] accepts, int units, IntFunction<int[]> preferences) {
        int[] start = new int[accepts.length];
        Arrays.fill(start, NONE);
        boolean[] taken = new boolean[units];
        for (int plan = 0; plan < accepts.length; plan++) {
            if (!random.nextBoolean()) {
                continue;
            }
            for (int unit : preferences.apply(plan)) {
                if (accepts[plan][unit] && !taken[unit]) {
                    start[plan] = unit;
                    taken[unit] = true;
                    break;
                }
            }
        }
        return start;
    }

    private static void assertValid(int[] matching, boolean[][] accepts, int[] start) {
        boolean[] taken = new boolean[accepts.length == 0 ? 0 : accepts[0].length];
        for (int plan = 0; plan < matching.length; plan++) {
            int unit = matching[plan];
            if (start[plan] != NONE) {
                assertThat(unit).as("an initially matched plan stays matched").isNotEqualTo(NONE);
            }
            if (unit == NONE) {
                continue;
            }
            assertThat(accepts[plan][unit]).as("plan %d accepts unit %d", plan, unit).isTrue();
            assertThat(taken[unit]).as("unit %d booked twice", unit).isFalse();
            taken[unit] = true;
        }
    }

    private static int size(int[] matching) {
        return (int) Arrays.stream(matching).filter(unit -> unit != NONE).count();
    }

    @Test
    void theMatchingIsMaximumOnRandomStructures() {
        Random random = new Random(20_261_120L);
        for (int trial = 0; trial < 3_000; trial++) {
            int plans = 1 + random.nextInt(7);
            int units = 1 + random.nextInt(7);
            boolean[][] accepts = random(random, plans, units, 0.15 + 0.6 * random.nextDouble());
            IntFunction<int[]> preferences = shuffledPreferences(random, plans, units);
            int[] start = randomStart(random, accepts, units, preferences);

            int[] matching = AugmentingPathMatching.maximumMatching(plans, units, start, preferences,
                    (plan, unit) -> accepts[plan][unit]);

            assertValid(matching, accepts, start);
            assertThat(size(matching)).as("trial %d", trial).isEqualTo(bruteForceMaximum(accepts, units));
            Optional<int[]> perfect = AugmentingPathMatching.perfectMatching(plans, units, start, preferences,
                    (plan, unit) -> accepts[plan][unit]);
            if (bruteForceMaximum(accepts, units) == plans) {
                assertThat(perfect).as("trial %d: a perfect matching exists", trial).isPresent();
                assertThat(perfect.get()).as("trial %d", trial).containsExactly(matching);
            } else {
                assertThat(perfect).as("trial %d: no perfect matching exists", trial).isEmpty();
            }
        }
    }

    @Test
    void theMatchingIsDeterministicAndProbesEachPairAtMostOnce() {
        Random random = new Random(7);
        for (int trial = 0; trial < 300; trial++) {
            int plans = 2 + random.nextInt(8);
            int units = 2 + random.nextInt(8);
            boolean[][] accepts = random(random, plans, units, 0.4);
            IntFunction<int[]> preferences = shuffledPreferences(random, plans, units);
            int[] start = randomStart(random, accepts, units, preferences);
            int[][] probes = new int[plans][units];
            int[] preferenceCalls = new int[plans];

            int[] first = AugmentingPathMatching.maximumMatching(plans, units, start, plan -> {
                preferenceCalls[plan]++;
                return preferences.apply(plan);
            }, (plan, unit) -> {
                probes[plan][unit]++;
                return accepts[plan][unit];
            });
            int[] second = AugmentingPathMatching.maximumMatching(plans, units, start, preferences,
                    (plan, unit) -> accepts[plan][unit]);

            assertThat(second).containsExactly(first);
            for (int plan = 0; plan < plans; plan++) {
                assertThat(preferenceCalls[plan]).isLessThanOrEqualTo(1);
                for (int unit = 0; unit < units; unit++) {
                    assertThat(probes[plan][unit]).as("pair (%d, %d)", plan, unit).isLessThanOrEqualTo(1);
                    if (start[plan] == unit) {
                        assertThat(probes[plan][unit]).as("a starting pair is never probed").isZero();
                    }
                }
            }
        }
    }

    @Test
    void aPlanTakesItsMostPreferredFreeUnitBeforeDisplacingAnyHolder() {
        // Plan 0 holds unit 0; plan 1 prefers unit 0 (held), then unit 2 (free), then unit 1 (free). A free unit ends
        // the search at once, in preference order, so plan 0 is not disturbed and plan 1 takes unit 2.
        boolean[][] accepts = {{true, true, true}, {true, true, true}};
        int[] matching = AugmentingPathMatching.maximumMatching(2, 3, new int[] {0, NONE},
                plan -> plan == 0 ? new int[] {0, 1, 2} : new int[] {0, 2, 1}, (plan, unit) -> accepts[plan][unit]);

        assertThat(matching).containsExactly(0, 2);
    }

    @Test
    void anUnmatchedPlanDisplacesHoldersAlongAPathOfAnyLength() {
        // Plan k holds unit k and also accepts unit k+1; the newcomer accepts only unit 0, and only the last unit is
        // free, so the newcomer is matched only if every plan moves one unit up at once.
        int length = 5;
        int[] start = new int[length + 1];
        for (int plan = 0; plan < length; plan++) {
            start[plan] = plan;
        }
        start[length] = NONE;

        int[] matching = AugmentingPathMatching.maximumMatching(length + 1, length + 1, start,
                identityPreferences(length + 1),
                (plan, unit) -> plan == length ? unit == 0 : unit == plan || unit == plan + 1);

        assertThat(matching).containsExactly(1, 2, 3, 4, 5, 0);
    }

    @Test
    void aLongAugmentingPathDoesNotOverflowTheStack() {
        // Plan k holds unit k and accepts unit k+1 too; a newcomer accepts only unit 0, so the only augmenting path
        // runs through every plan to the free last unit.
        int length = 200_000;
        int[] start = new int[length + 1];
        for (int plan = 0; plan < length; plan++) {
            start[plan] = plan;
        }
        start[length] = NONE;

        int[] matching = AugmentingPathMatching.maximumMatching(length + 1, length + 1, start,
                plan -> plan == length ? new int[] {0} : new int[] {plan, plan + 1},
                (plan, unit) -> plan == length ? unit == 0 : unit == plan || unit == plan + 1);

        assertThat(matching[length]).isZero();
        assertThat(matching[0]).isEqualTo(1);
        assertThat(matching[length - 1]).isEqualTo(length);
    }

    @Test
    void perfectMatchingStopsAtTheFirstPlanThatCannotBeMatched() {
        // Plan 0 accepts nothing; nothing is probed for plan 1, since no later augmentation could match plan 0.
        int[][] probes = new int[2][2];
        Optional<int[]> matching = AugmentingPathMatching.perfectMatching(2, 2, new int[] {NONE, NONE},
                identityPreferences(2), (plan, unit) -> {
                    probes[plan][unit]++;
                    return plan == 1;
                });

        assertThat(matching).isEmpty();
        assertThat(probes[1]).containsOnly(0);
    }

    @Test
    void perfectMatchingWithMorePlansThanUnitsProbesNothing() {
        int[] probes = new int[1];
        Optional<int[]> matching = AugmentingPathMatching.perfectMatching(3, 2, new int[] {NONE, NONE, NONE},
                identityPreferences(2), (plan, unit) -> {
                    probes[0]++;
                    return true;
                });

        assertThat(matching).isEmpty();
        assertThat(probes[0]).isZero();
    }

    @Test
    void anEmptyProblemHasAnEmptyMatching() {
        assertThat(AugmentingPathMatching.maximumMatching(0, 0, new int[0], identityPreferences(0), (p, u) -> true))
                .isEmpty();
        assertThat(AugmentingPathMatching.perfectMatching(0, 3, new int[0], identityPreferences(3), (p, u) -> true))
                .hasValueSatisfying(matching -> assertThat(matching).isEmpty());
        assertThat(AugmentingPathMatching.maximumMatching(2, 0, new int[] {NONE, NONE}, identityPreferences(0),
                (p, u) -> true)).containsExactly(NONE, NONE);
    }

    @Test
    void anInvalidStartIsRejected() {
        assertThatThrownBy(() -> AugmentingPathMatching.maximumMatching(2, 2, new int[] {0},
                identityPreferences(2), (p, u) -> true)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1 entries for 2 plans");
        assertThatThrownBy(() -> AugmentingPathMatching.maximumMatching(2, 2, new int[] {1, 1},
                identityPreferences(2), (p, u) -> true)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("plan 1 the unit 1");
        assertThatThrownBy(() -> AugmentingPathMatching.maximumMatching(1, 2, new int[] {2},
                identityPreferences(2), (p, u) -> true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AugmentingPathMatching.maximumMatching(1, 2, new int[] {-2},
                identityPreferences(2), (p, u) -> true)).isInstanceOf(IllegalArgumentException.class);
    }

}
