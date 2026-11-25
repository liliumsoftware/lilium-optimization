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

package com.github.liliumsoftware.optimization.localsearch;

import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;

import java.util.ArrayList;
import java.util.List;

/**
 * Forward and backward prefix sums of the edge costs of one route, the delta evaluation of the 2-opt templates under
 * {@link CostCalculation#isEdgeAdditive()}. A candidate of these searches is the route cut into at most four blocks of
 * consecutive positions, each driven forwards or backwards, and the blocks re-joined in another order; its cost is the
 * internal cost of every block (two prefix sums, the backward sums for a reversed block, so an asymmetric matrix is
 * handled exactly) plus one edge per junction. Costing a candidate is therefore O(1), with at most three edge
 * look-ups, instead of building it and summing all its edges.
 *
 * <p>Sums are formed with exact arithmetic. When one does not fit a {@code long} the cost is reported as
 * {@link #UNKNOWN}, which tells the caller to build and recost the candidate in full, exactly as without the
 * capability; a route whose prefix sums themselves overflow gets no instance ({@link #of} returns {@code null}).
 *
 * <p>An instance belongs to one call of a search (it keeps a scratch accumulator) and to one route: it is rebuilt,
 * in O(n), after every accepted move.
 *
 * @param <P> the plan type
 * @param <N> the node type
 */
final class RouteEdgeSums<P extends Planable<P, N, ?>, N extends Nodeable<N>> {

    /**
     * A candidate cost that could not be formed without overflow: the candidate must be built and recosted in full.
     * The searches also use it for "no sums" (capability not declared), which makes them take the full evaluation for
     * every candidate.
     */
    static final long UNKNOWN = Long.MIN_VALUE;

    private final PathCostCalculation<P, N, ?> costCalculation;
    private final List<N> nodes;
    /**
     * {@code forward[k]}: the cost of driving positions {@code 0 .. k} in route order.
     */
    private final long[] forward;
    /**
     * {@code backward[k]}: the cost of driving positions {@code k .. 0} against route order.
     */
    private final long[] backward;
    private long total;
    private int last;

    private RouteEdgeSums(PathCostCalculation<P, N, ?> costCalculation, List<N> nodes, long[] forward,
            long[] backward) {
        this.costCalculation = costCalculation;
        this.nodes = nodes;
        this.forward = forward;
        this.backward = backward;
    }

    /**
     * The prefix sums of {@code plan}, whose cost was computed as {@code cost} by
     * {@code costCalculation.calculateCost(plan)}.
     *
     * @return the sums, or {@code null} when they cannot serve this route: its {@link Planable#getCount()} differs
     *     from its node count (the hooks build candidates from {@code getCount()} positions) or a prefix sum does not
     *     fit a {@code long}
     * @throws IllegalStateException if the edge costs do not add up to {@code cost}: the capability does not hold
     */
    static <P extends Planable<P, N, ?>, N extends Nodeable<N>> RouteEdgeSums<P, N> of(
            PathCostCalculation<P, N, ?> costCalculation, P plan, long cost) {
        List<N> nodes = new ArrayList<>(plan.getNodes());
        int count = nodes.size();
        if (plan.getCount() != count) {
            return null;
        }
        long[] forward = new long[Math.max(count, 1)];
        long[] backward = new long[forward.length];
        try {
            for (int k = 1; k < count; k++) {
                forward[k] = Math.addExact(forward[k - 1], costCalculation.calculateCost(nodes.get(k - 1),
                        nodes.get(k)));
                backward[k] = Math.addExact(backward[k - 1], costCalculation.calculateCost(nodes.get(k),
                        nodes.get(k - 1)));
            }
        } catch (ArithmeticException e) {
            return null;
        }
        if (forward[forward.length - 1] != cost) {
            throw violation(plan, cost, forward[forward.length - 1]);
        }
        return new RouteEdgeSums<>(costCalculation, nodes, forward, backward);
    }

    /**
     * The exception for a cost model that declares {@link CostCalculation#isEdgeAdditive()} but costs {@code plan}
     * differently from the sum of its edges.
     */
    static IllegalStateException violation(Planable<?, ?, ?> plan, long cost, long edgeSum) {
        return new IllegalStateException("CostCalculation#isEdgeAdditive() is true, but plan " + plan.getCode()
                + " costs " + cost + " while its edge costs add up to " + edgeSum
                + ": the cost model breaks the capability it declares (or the hook that built the plan did not"
                + " produce the documented stop order)");
    }

    /**
     * The cost of the route with the segment {@code [i, j)} reversed.
     */
    long reversal(int i, int j) {
        try {
            begin();
            append(0, i, false);
            append(i, j, true);
            append(j, nodes.size(), false);
            return total;
        } catch (ArithmeticException e) {
            return UNKNOWN;
        }
    }

    /**
     * The cost of the route with the segment {@code [i, j)} moved behind the tail {@code [j, end)}, the tail driven
     * backwards when {@code reverseTail}; the stops from {@code end} on (a destination) stay where they are.
     */
    long relocation(int i, int j, int end, boolean reverseTail) {
        try {
            begin();
            append(0, i, false);
            append(j, end, reverseTail);
            append(i, j, false);
            append(end, nodes.size(), false);
            return total;
        } catch (ArithmeticException e) {
            return UNKNOWN;
        }
    }

    private void begin() {
        total = 0;
        last = -1;
    }

    /**
     * Adds the block of positions {@code [from, to)}, driven backwards when {@code reversed}, behind the blocks added
     * since {@link #begin()}.
     */
    private void append(int from, int to, boolean reversed) {
        if (from >= to) {
            return;
        }
        int first = reversed ? to - 1 : from;
        if (last >= 0) {
            total = Math.addExact(total, edge(last, first));
        }
        long inside = reversed ? Math.subtractExact(backward[to - 1], backward[from])
                : Math.subtractExact(forward[to - 1], forward[from]);
        total = Math.addExact(total, inside);
        last = reversed ? from : to - 1;
    }

    /**
     * The cost of the edge from the stop at position {@code from} to the one at {@code to}: read from the prefix sums
     * when the two are neighbours on the route (the difference of two prefixes is that one edge, so it is exact),
     * otherwise from the cost model.
     */
    private long edge(int from, int to) {
        if (to == from + 1) {
            return forward[to] - forward[from];
        }
        if (to == from - 1) {
            return backward[from] - backward[to];
        }
        return costCalculation.calculateCost(nodes.get(from), nodes.get(to));
    }

}
