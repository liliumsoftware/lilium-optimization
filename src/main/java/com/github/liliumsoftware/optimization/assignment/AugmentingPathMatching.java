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

import java.util.Arrays;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * Kuhn's augmenting-path maximum bipartite matching between plans and units, the engine behind
 * {@link TrackableAssignment#isAugmentingPathRepair()}. Plans and units are indices; an edge (a plan accepts a unit) is
 * asked of a {@link Compatibility} at most once per pair (for preference orders without repeated units) and
 * remembered, only for the pairs the search reaches, and never for a pair of the starting matching. The memory is
 * linear in the units for every plan the search reaches.
 *
 * <p>The search starts from a given matching (the greedy result) and tries every plan it leaves unmatched once, in
 * index order. From each plan it reached, it first looks for a free unit in that plan's preference order and only then
 * displaces the holder of an accepted unit, again in preference order, depth first. Starting from any matching, one
 * search per unmatched plan yields a maximum matching (a plan without an augmenting path never gains one through later
 * augmentations), so the result is maximum; it is fully determined by the indices, the preference orders and the
 * answers of the compatibility. The search is iterative, so a long augmenting path cannot overflow the stack. It costs
 * O(m · e) steps for m plans and e probed edges, and at most m · u probes.
 */
final class AugmentingPathMatching {

    private static final byte UNKNOWN = 0;
    private static final byte ACCEPTED = 1;
    private static final byte REFUSED = 2;
    private static final int NONE = -1;

    private final Compatibility compatibility;
    private final IntFunction<int[]> preferences;
    private final int[] initialUnit;
    private final int[] unitOfPlan;
    private final int[] planOfUnit;
    /**
     * Per plan, the probe answers by position in its preference order; allocated with the order.
     */
    private final byte[][] edges;
    private final int[][] orders;
    private final int[] visited;
    private final int[] stackPlan;
    private final int[] stackCursor;
    private final int[] stackVia;
    private int search;

    private AugmentingPathMatching(int planCount, int unitCount, int[] initial, IntFunction<int[]> preferences,
            Compatibility compatibility) {
        if (initial.length != planCount) {
            throw new IllegalArgumentException("The initial matching has " + initial.length + " entries for "
                    + planCount + " plans");
        }
        this.compatibility = compatibility;
        this.preferences = preferences;
        this.initialUnit = initial.clone();
        this.unitOfPlan = new int[planCount];
        this.planOfUnit = new int[unitCount];
        Arrays.fill(planOfUnit, NONE);
        this.edges = new byte[planCount][];
        this.orders = new int[planCount][];
        this.visited = new int[unitCount];
        this.stackPlan = new int[planCount];
        this.stackCursor = new int[planCount];
        this.stackVia = new int[planCount];
        for (int plan = 0; plan < planCount; plan++) {
            int unit = initial[plan];
            if (unit != NONE && (unit < 0 || unit >= unitCount || planOfUnit[unit] != NONE)) {
                throw new IllegalArgumentException("The initial matching gives plan " + plan + " the unit " + unit
                        + ", which is out of range or already taken");
            }
            unitOfPlan[plan] = unit;
            if (unit != NONE) {
                planOfUnit[unit] = plan;
            }
        }
    }

    /**
     * Extends {@code initial} to a maximum matching.
     *
     * @param planCount     the number of plans
     * @param unitCount     the number of units
     * @param initial       the starting matching: the unit index of every plan, or {@code -1}; every pair in it is
     *                      taken as an edge without asking {@code compatibility}; not modified
     * @param preferences   the units a plan may take, most preferred first; asked at most once per plan
     * @param compatibility whether a plan accepts a unit; asked at most once per pair
     * @return the unit index of every plan in a maximum matching, or {@code -1}; every plan matched in
     *         {@code initial} is matched in the result as well (possibly to another unit)
     * @throws IllegalArgumentException if {@code initial} has the wrong length, an index out of range or a unit twice
     */
    static int[] maximumMatching(int planCount, int unitCount, int[] initial, IntFunction<int[]> preferences,
            Compatibility compatibility) {
        AugmentingPathMatching matching = new AugmentingPathMatching(planCount, unitCount, initial, preferences,
                compatibility);
        for (int plan = 0; plan < planCount; plan++) {
            if (matching.unitOfPlan[plan] == NONE) {
                matching.augment(plan);
            }
        }
        return matching.unitOfPlan.clone();
    }

    /**
     * Like {@link #maximumMatching}, but only a matching of every plan is of interest: the search stops at the first
     * plan that cannot be matched (no later augmentation could match it) and fewer units than plans end it before any
     * probe. Up to that point it asks exactly what {@link #maximumMatching} asks.
     *
     * @param planCount     the number of plans
     * @param unitCount     the number of units
     * @param initial       the starting matching, as for {@link #maximumMatching}; not modified
     * @param preferences   the units a plan may take, most preferred first
     * @param compatibility whether a plan accepts a unit
     * @return the unit index of every plan, or empty if no matching gives every plan a unit
     * @throws IllegalArgumentException if {@code initial} has the wrong length, an index out of range or a unit twice
     */
    static Optional<int[]> perfectMatching(int planCount, int unitCount, int[] initial, IntFunction<int[]> preferences,
            Compatibility compatibility) {
        AugmentingPathMatching matching = new AugmentingPathMatching(planCount, unitCount, initial, preferences,
                compatibility);
        if (planCount > unitCount) {
            return Optional.empty();
        }
        for (int plan = 0; plan < planCount; plan++) {
            if (matching.unitOfPlan[plan] == NONE && !matching.augment(plan)) {
                return Optional.empty();
            }
        }
        return Optional.of(matching.unitOfPlan.clone());
    }

    private int[] order(int plan) {
        int[] order = orders[plan];
        if (order == null) {
            order = preferences.apply(plan);
            orders[plan] = order;
            edges[plan] = new byte[order.length];
        }
        return order;
    }

    /**
     * Whether {@code plan} accepts the unit at {@code position} of its preference order; its starting unit is
     * accepted without a probe.
     */
    private boolean accepts(int plan, int position, int unit) {
        if (unit == initialUnit[plan]) {
            return true;
        }
        byte[] row = edges[plan];
        if (row[position] == UNKNOWN) {
            row[position] = compatibility.accepts(plan, unit) ? ACCEPTED : REFUSED;
        }
        return row[position] == ACCEPTED;
    }

    /**
     * One depth-first search for an augmenting path from the unmatched {@code root}. A frame scans its plan's
     * preference order twice: cursor positions {@code 0 .. len-1} look for a free accepted unit (which ends the
     * search), positions {@code len .. 2·len-1} descend into the holder of an accepted unit not yet visited in this
     * search. {@code stackVia[d]} is the unit through which frame {@code d} was entered, held by that frame's plan.
     *
     * @return whether the path was found and applied
     */
    private boolean augment(int root) {
        search++;
        int depth = 0;
        stackPlan[0] = root;
        stackCursor[0] = 0;
        while (depth >= 0) {
            int plan = stackPlan[depth];
            int[] order = order(plan);
            int length = order.length;
            int cursor = stackCursor[depth];
            boolean descended = false;
            while (cursor < 2 * length) {
                boolean freePass = cursor < length;
                int position = freePass ? cursor : cursor - length;
                int unit = order[position];
                cursor++;
                if (freePass) {
                    if (planOfUnit[unit] == NONE && accepts(plan, position, unit)) {
                        flip(depth, unit);
                        return true;
                    }
                } else if (planOfUnit[unit] != NONE && visited[unit] != search && accepts(plan, position, unit)) {
                    visited[unit] = search;
                    stackCursor[depth] = cursor;
                    depth++;
                    stackPlan[depth] = planOfUnit[unit];
                    stackCursor[depth] = 0;
                    stackVia[depth] = unit;
                    descended = true;
                    break;
                }
            }
            if (!descended) {
                depth--;
            }
        }
        return false;
    }

    /**
     * Applies the augmenting path on the stack: the top plan takes {@code free}, every other plan on the path takes
     * the unit the plan above it held.
     */
    private void flip(int top, int free) {
        int unit = free;
        for (int depth = top; depth >= 0; depth--) {
            int plan = stackPlan[depth];
            unitOfPlan[plan] = unit;
            planOfUnit[unit] = plan;
            if (depth > 0) {
                unit = stackVia[depth];
            }
        }
    }

    /**
     * Whether a plan accepts a unit, by index.
     */
    @FunctionalInterface
    interface Compatibility {

        /**
         * Whether {@code plan} accepts {@code unit}.
         *
         * @param plan the plan index
         * @param unit the unit index
         * @return {@code true} if the plan may take the unit
         */
        boolean accepts(int plan, int unit);
    }

}
