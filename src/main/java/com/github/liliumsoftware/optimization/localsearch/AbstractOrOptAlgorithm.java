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
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Intra-route <em>Or-opt</em> (Or 1976): moves a segment of {@code 1 … maxSegmentLength} consecutive customers to
 * another position of the same route, optionally also in reversed order, and keeps the result whenever it is strictly
 * cheaper and feasible.
 *
 * <p><strong>Moves.</strong> The customers of a route are the stops between its leading
 * {@link Nodeable.Type#ORIGIN} and its trailing {@link Nodeable.Type#DESTINATION}, whichever are present; the depot
 * stops never move, so an open route stays open and a route without an origin keeps starting at a customer. A segment
 * {@code [x, x + L)} of customers is taken out and put back in front of the stop at position {@code t} of the original
 * route, for every customer position {@code t} outside {@code [x, x + L]} and for the slot behind the last customer
 * ({@code t} = the position of the destination, or the end of an open route). Putting the segment back where it was
 * is not a move, in either orientation. With {@code reverse} the segment is also tried reversed (for {@code L >= 2});
 * on asymmetric costs that changes the cost of the edges inside it as well, which the evaluation takes into account.
 *
 * <p><strong>Search order.</strong> First improvement, deterministic: segment start {@code x} ascending; for each,
 * the length {@code L} from {@code min(maxSegmentLength, customers behind x)} down to {@code 1} (longest first, Or's
 * order); for each, the target {@code t} ascending; for each, the forward orientation before the reversed one. The
 * first candidate that is strictly cheaper and passes {@link #isRouteFeasible} is accepted and the scan restarts from
 * the first segment; the search ends when a full scan accepts nothing. {@link #supports(Planable, int, int)} is asked
 * for every segment {@code [x, x + L)} (positions in the current route) before its moves are tried.
 *
 * <p><strong>Cost evaluation.</strong> When {@link CostCalculation#isEdgeAdditive()} is {@code true}, the cost change
 * of a candidate is computed in O(1) from the (at most six) edges the move removes and adds, plus, for a reversed
 * segment, the difference between its backward and forward inner cost (prefix sums over the route, kept in both
 * directions); nothing is copied for a candidate that does not improve. Otherwise every candidate is built on a
 * {@link Planable#copy() copy} through {@link #getPlan} and costed with
 * {@link PathCostCalculation#calculateCost(Planable)} (O(n) per candidate), which is also correct for costs that
 * depend on the plan. Both paths visit the same candidates in the same order and accept the same moves. An accepted
 * route is costed once through {@code calculateCost} before the feasibility gate, so a plan that caches its cost holds
 * the cost of its new stops; the plan passed to {@link #apply(Planable)} is never modified (the starting cost is taken
 * from a copy or from the edges).
 *
 * <p><strong>Signals and thread-safety.</strong> {@link #cancel()} aborts with a {@link CancelException} (checked for
 * every candidate); {@link #interrupt()} is polled before every segment start and returns the best route found so
 * far (at worst the input). No mutable state beyond the signal flags, so one instance may improve independent plans
 * concurrently.
 *
 * <p><strong>Complexity.</strong> One pass has O(n&middot;L&middot;n) candidates for n customers and
 * {@code L = maxSegmentLength} (twice that with {@code reverse}), each evaluated in O(1) with edge-additive costs and
 * in O(n) otherwise. Every accepted move strictly lowers an integral cost, so the search terminates. The result is a
 * local optimum of the Or-opt neighbourhood under the feasibility gate (no single segment move lowers the cost), not
 * a global optimum; Or-opt complements 2-opt rather than replacing it (2-opt reverses long stretches, Or-opt moves
 * short ones without reversing the rest).
 *
 * @param <P> the plan type
 * @param <N> the node type
 * @since 3.2.0
 */
@Slf4j
public abstract class AbstractOrOptAlgorithm<P extends Planable<P, N, ?>, N extends Nodeable<N>>
        extends LocalSearchAlgorithm<P> {

    /**
     * The segment length of the convenience constructor: segments of one to three customers, as in Or's original
     * procedure.
     */
    public static final int DEFAULT_MAX_SEGMENT_LENGTH = 3;

    /**
     * Costs the edges (edge-additive costs) or the candidate routes; its matrix must contain every stop of the plans
     * to improve.
     */
    protected final PathCostCalculation<P, N, ?> costCalculation;
    /**
     * Judges every cheaper candidate in the default {@link #isRouteFeasible}.
     */
    protected final FeasibilityChecker<P> feasibilityChecker;
    /**
     * The longest segment moved, in customers; at least {@code 1}.
     */
    protected final int maxSegmentLength;
    /**
     * Whether segments of two or more customers are also tried in reversed order.
     */
    protected final boolean reverse;

    /**
     * Creates an Or-opt search over segments of up to {@value #DEFAULT_MAX_SEGMENT_LENGTH} customers, forward only.
     *
     * @param costCalculation    costs the candidates; must be initialized with every stop of the plans
     * @param feasibilityChecker judges every cheaper candidate (see {@link #isRouteFeasible})
     * @throws NullPointerException if a collaborator is {@code null}
     */
    public AbstractOrOptAlgorithm(PathCostCalculation<P, N, ?> costCalculation,
            FeasibilityChecker<P> feasibilityChecker) {
        this(costCalculation, feasibilityChecker, DEFAULT_MAX_SEGMENT_LENGTH, false);
    }

    /**
     * Creates an Or-opt search.
     *
     * @param costCalculation    costs the candidates; must be initialized with every stop of the plans
     * @param feasibilityChecker judges every cheaper candidate (see {@link #isRouteFeasible})
     * @param maxSegmentLength   the longest segment moved, in customers; at least {@code 1}
     * @param reverse            whether segments of two or more customers are also tried reversed
     * @throws NullPointerException     if a collaborator is {@code null}
     * @throws IllegalArgumentException if {@code maxSegmentLength < 1}
     */
    public AbstractOrOptAlgorithm(PathCostCalculation<P, N, ?> costCalculation,
            FeasibilityChecker<P> feasibilityChecker, int maxSegmentLength, boolean reverse) {
        if (maxSegmentLength < 1) {
            throw new IllegalArgumentException("maxSegmentLength must be at least 1: " + maxSegmentLength);
        }
        this.costCalculation = Objects.requireNonNull(costCalculation, "costCalculation");
        this.feasibilityChecker = Objects.requireNonNull(feasibilityChecker, "feasibilityChecker");
        this.maxSegmentLength = maxSegmentLength;
        this.reverse = reverse;
    }

    /**
     * Improves {@code plan} by segment moves (see the class description) until a full scan accepts nothing, or until
     * {@link #interrupt()} is observed.
     *
     * @param plan the plan to improve; not modified
     * @return the best plan found: {@code plan} itself when {@link #supports(Planable)} rejects it or no move improves
     *         it, otherwise a plan returned by {@link #getPlan}
     * @throws CancelException       if the search was cancelled or the running thread interrupted
     * @throws ArithmeticException   if a cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a stop of the plan
     */
    @Override
    public P apply(P plan) {
        if (!this.supports(plan)) {
            return plan;
        }
        Search search = new Search(plan);
        for (int x = search.head; x < search.end; x++) {
            // Improvement, not construction: an interrupt keeps the best plan found so far (at worst the input).
            if (isInterrupted()) {
                break;
            }
            if (search.moveFrom(x)) {
                x = search.head - 1;
            }
        }
        return search.best;
    }

    /**
     * The route feasibility gate: whether a candidate that is strictly cheaper than the current route may be accepted.
     * Asked only for such candidates. The default asks the {@link #feasibilityChecker}.
     *
     * @param plan the candidate route; must not be modified
     * @return {@code true} if the route may be accepted
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return feasibilityChecker.getResult(plan).isFeasible();
    }

    /**
     * Builds the candidate route whose stops are {@code nodes}, in that order. The result is costed and, when
     * accepted, becomes the current route, so it must keep the plan's identity, resource, zone and any other state the
     * domain relies on.
     *
     * @param plan  a fresh copy of the current route, owned by this call: the implementation may rebuild and return it
     *              in place
     * @param nodes the candidate stop order, a new list of the copy's nodes (its depot stops where they were)
     * @return the candidate route
     * @since 3.2.0
     */
    protected abstract P getPlan(P plan, List<N> nodes);

    /**
     * The state of one call of {@link #apply(Planable)}: the current route and, with edge-additive costs, its prefix
     * sums. Local to the call, so concurrent calls never share it.
     */
    private final class Search {

        private final boolean additive = costCalculation.isEdgeAdditive();
        private final int head;
        private final int end;
        private P best;
        private List<N> nodes;
        private long cost;
        // forward[k]: cost of nodes[0..k] in route order; backward[k]: the same edges driven the other way
        private long[] forward;
        private long[] backward;

        Search(P plan) {
            best = plan;
            nodes = plan.getNodes();
            int size = nodes.size();
            head = size > 0 && nodes.getFirst().getType() == Nodeable.Type.ORIGIN ? 1 : 0;
            int tail = size > head && nodes.getLast().getType() == Nodeable.Type.DESTINATION ? 1 : 0;
            end = size - tail;
            if (additive) {
                summarize();
            } else {
                // A copy is costed, so not even a cached cost of the caller's plan changes.
                cost = costCalculation.calculateCost(plan.copy());
            }
        }

        private void summarize() {
            int size = nodes.size();
            forward = new long[size];
            backward = reverse ? new long[size] : null;
            for (int k = 1; k < size; k++) {
                forward[k] = Math.addExact(forward[k - 1], edge(nodes.get(k - 1), nodes.get(k)));
                if (backward != null) {
                    backward[k] = Math.addExact(backward[k - 1], edge(nodes.get(k), nodes.get(k - 1)));
                }
            }
            cost = size == 0 ? 0 : forward[size - 1];
        }

        private long edge(N from, N to) {
            return from == null || to == null ? 0 : costCalculation.calculateCost(from, to);
        }

        private N at(int position) {
            return position >= 0 && position < nodes.size() ? nodes.get(position) : null;
        }

        /**
         * Tries every move of a segment starting at {@code x}, in the documented order, and accepts the first
         * improving feasible one.
         */
        boolean moveFrom(int x) {
            for (int length = Math.min(maxSegmentLength, end - x); length >= 1; length--) {
                if (!supports(best, x, x + length)) {
                    continue;
                }
                for (int t = head; t <= end; t++) {
                    if (t >= x && t <= x + length) {
                        continue;
                    }
                    if (tryMove(x, length, t, false) || (reverse && length >= 2 && tryMove(x, length, t, true))) {
                        return true;
                    }
                }
            }
            return false;
        }

        private boolean tryMove(int x, int length, int t, boolean reversed) {
            checkCancel();
            P candidate = null;
            long newCost;
            if (additive) {
                newCost = Math.addExact(cost, delta(x, length, t, reversed));
            } else {
                candidate = build(x, length, t, reversed);
                newCost = costCalculation.calculateCost(candidate);
            }
            if (newCost >= cost) {
                return false;
            }
            if (candidate == null) {
                candidate = build(x, length, t, reversed);
                // Cost it once, so that a plan caching its cost holds the cost of its new stops.
                costCalculation.calculateCost(candidate);
            }
            if (!isRouteFeasible(candidate)) {
                return false;
            }
            best = candidate;
            nodes = candidate.getNodes();
            if (additive) {
                summarize();
            } else {
                cost = newCost;
            }
            log.trace("OrOpt plan: {}", best);
            return true;
        }

        /**
         * The cost change of moving {@code [x, x + length)} in front of position {@code t}, from the edges alone.
         */
        private long delta(int x, int length, int t, boolean reversed) {
            int last = x + length - 1;
            N prev = at(x - 1);
            N next = at(x + length);
            N first = nodes.get(x);
            N lastNode = nodes.get(last);
            long removed = Math.addExact(edge(prev, first), edge(lastNode, next));
            long closed = edge(prev, next);
            N left = at(t - 1);
            N right = at(t);
            N entry = reversed ? lastNode : first;
            N exit = reversed ? first : lastNode;
            long opened = edge(left, right);
            long added = Math.addExact(edge(left, entry), edge(exit, right));
            long inner = reversed ? (backward[last] - backward[x]) - (forward[last] - forward[x]) : 0;
            return Math.addExact(Math.addExact(added - opened, closed - removed), inner);
        }

        private P build(int x, int length, int t, boolean reversed) {
            P copy = best.copy();
            List<N> copied = copy.getNodes();
            List<N> segment = new ArrayList<>(copied.subList(x, x + length));
            if (reversed) {
                Collections.reverse(segment);
            }
            List<N> moved = new ArrayList<>(copied.size());
            moved.addAll(copied.subList(0, x));
            moved.addAll(copied.subList(x + length, copied.size()));
            moved.addAll(t < x ? t : t - length, segment);
            return getPlan(copy, moved);
        }

    }

}
