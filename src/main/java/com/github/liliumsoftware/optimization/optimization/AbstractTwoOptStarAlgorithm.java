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

import com.github.liliumsoftware.optimization.BaseAlgorithm;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.split.ZoneGroups;
import com.github.liliumsoftware.optimization.split.ZoneSplitAlgorithm;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Inter-route <em>2-opt*</em> (Potvin and Rousseau 1995): exchanges the tails of two routes. For two routes
 * {@code A = (originA) a1 … ap (destinationA)} and {@code B = (originB) b1 … bq (destinationB)} and cut positions
 * {@code 0 <= i <= p}, {@code 0 <= j <= q}, the move builds
 * <pre>
 *   A' = (originA) a1 … ai b(j+1) … bq (destinationA)
 *   B' = (originB) b1 … bj a(i+1) … ap (destinationB)
 * </pre>
 * It removes the edges {@code ai -> a(i+1)} and {@code bj -> b(j+1)} and reconnects each head to the other route's
 * tail. This is not the intra-route 2-opt of
 * {@link com.github.liliumsoftware.optimization.localsearch.AbstractTwoOptAlgorithm}, nor
 * {@link ExchangeRelocateType#TWO_OPT}.
 *
 * <p><strong>Representation.</strong>
 * <ul>
 *   <li>Each route keeps its own origin and destination stop, whichever are present: the depot stops belong to the
 *       vehicle, only the customers change hands. The operator is therefore correct for several depots (each route
 *       still starts and ends where its vehicle does), for open routes (a route without a destination stays open) and
 *       for routes without an origin stop. With different destinations the edges into the destinations change as
 *       well ({@code ap -> destinationB} replaces {@code ap -> destinationA}).</li>
 *   <li>No stretch of stops is reversed, so every edge inside a tail keeps its direction: the move is correct for
 *       directed, asymmetric costs.</li>
 *   <li>The customers of a route are the stops between its leading {@link Nodeable.Type#ORIGIN} and its trailing
 *       {@link Nodeable.Type#DESTINATION} (the layout {@link Planable} prescribes). A route without customers (also
 *       one without any stop) takes part with the single cut {@code i = 0}.</li>
 *   <li>The cut pair {@code (p, q)} changes nothing and is skipped. The cuts {@code (0, q)} and {@code (p, 0)} move
 *       all customers of one route behind the customers of the other: a route left without customers is dropped
 *       from the list (as relocate drops an emptied donor), its depot-to-depot cost no longer counts and its resource
 *       is released, so 2-opt* also merges routes. {@code (0, 0)} swaps the complete customer sequences of the two
 *       routes, which pays off when their depots or vehicles differ.</li>
 * </ul>
 *
 * <p><strong>Search.</strong> Plan pairs are visited in list order as (earlier plan, later plan); the move is
 * symmetric, so every unordered pair is visited once per pass. For a pair every admissible cut pair is evaluated in
 * index order ({@code i} ascending, then {@code j} ascending) and every one that {@link #compare} accepts is
 * collected; they are then tried in order of increasing resulting total cost (index order on ties):
 * best improvement within the pair, falling back to the next best when a candidate is refused by the resource
 * assignment, the second cost test or the feasibility gate. After an accepted move the same pair is searched again
 * until it yields nothing, then the scan moves on to the next pair; passes repeat until a full pass accepts nothing.
 * A cut is admissible when
 * <ul>
 *   <li>every stop that moves into a route is admitted by that route's zone,
 *       {@code costCalculation.isNeighbor(plan.getZone(), stop.getZone())} (the rule insertion applies to each
 *       customer it places; always true under {@code NO_RESTRICTION});</li>
 *   <li>with {@link #neighbors} {@code > 0}, one of the two new customer-to-customer edges {@code ai -> b(j+1)} and
 *       {@code bj -> a(i+1)} joins a customer to one of its {@code neighbors} nearest nodes: the first
 *       {@code neighbors} entries of {@link PathCostCalculation#getClosestNodes(String)} for the edge's first stop,
 *       leaving out that stop itself (depots and other nodes of the matrix count toward the limit). A cut that creates
 *       no customer-to-customer edge is always admissible: the full swap {@code (0, 0)} and every cut with a route
 *       without customers (a merge {@code (0, q)} creates {@code bq -> a1} and is tested like any other cut). With
 *       {@code neighbors == 0} every cut is.</li>
 * </ul>
 *
 * <p><strong>Cost evaluation.</strong> When {@link CostCalculation#isEdgeAdditive()} is {@code true}, the cost of a
 * candidate is computed in O(1) from prefix sums of the two routes' edge costs and the edges the move changes (at
 * most six: the two cut edges, the two edges into the destinations and their replacements), without copying or
 * building anything. Otherwise both candidate routes are built on {@link Planable#copy() copies} through
 * {@link #getPlan} and costed with {@link PathCostCalculation#calculateCost(Planable)} (O(n) per candidate). A route
 * that a move empties counts {@code 0}. The current routes are costed the same way: from their edges, or through
 * {@code calculateCost} of a copy (so the caller's plan objects are never modified, not even a cached cost).
 *
 * <p><strong>Acceptance.</strong> A candidate passes, in this order:
 * <ol>
 *   <li>{@link #compare} of the resulting total cost of the plan list against the current total (default: strictly
 *       lower);</li>
 *   <li>{@link #supports(Planable, Planable, int, int)}, a cheap veto the consumer may override (default: every
 *       cut), asked before anything is built, copied or assigned;</li>
 *   <li>the resource assignment
 *       {@link TrackableAssignment#assign(List, List) trackableAssignment.assign(otherPlans, candidate)} on copies of
 *       every plan of the list with the two new routes in place of the old ones (the emptied one left out);</li>
 *   <li>without edge-additive costs, {@link #compare} once more on the total recosted after the assignment (the
 *       resources may have changed). Candidates are thus judged first with the resources the routes held before the
 *       move: a move that only pays off after a change of resources is not found;</li>
 *   <li>{@link #isRouteFeasible} for every route the move changed, as assigned: the (at most two) new routes and
 *       every other route the re-assignment moved to a different resource (see
 *       {@link BaseAlgorithm#areChangedRoutesFeasible}).</li>
 * </ol>
 * The accepted candidate replaces the contents of the list (routes keep their positions; an emptied route is
 * removed) and the local search is applied to the two new routes (to the remaining one when a route was dropped).
 * The new routes are costed once through {@code calculateCost} before the feasibility gate, so a plan that caches its
 * cost holds the cost of its new stops. Every accepted move strictly lowers the integral total cost under the default
 * {@link #compare}, so the search terminates; an override that is not a strict improvement could accept moves
 * forever, so one call of {@link #apply(List, List)} stops after 100&nbsp;000 accepted moves (logged once at WARN) and
 * returns the plans as they are.
 *
 * <p><strong>Mutation, signals, thread-safety.</strong> The list passed in is mutated by replacing its elements; the
 * plan objects the caller put in it are never modified. {@link #cancel()} aborts with a {@link CancelException}
 * (checked for every cut and every tried candidate); {@link #interrupt()} is polled before every plan pair and returns
 * the list with the moves accepted so far. Both are forwarded to the local search. No mutable state beyond the signal
 * flags: one instance may run on independent lists concurrently, and {@link #apply(List, int)} runs zone groups in
 * parallel, so the collaborators must be thread-safe as well.
 *
 * <p><strong>Algorithm and complexity.</strong> A deterministic local search (no randomness; the result depends only
 * on the input and the configuration). With m routes of n&#772; customers on average one pass visits O(m&sup2;) pairs
 * and O(m&sup2;&middot;n&#772;&sup2;) cut pairs, each evaluated in O(1) with edge-additive costs and in O(n&#772;)
 * otherwise; every tried candidate also copies the plan list (O(n)) and runs one resource assignment. The result is
 * a local optimum of the 2-opt* neighbourhood under the gates above (after the last pass no admissible, assignable,
 * feasible tail exchange improves the total cost), not a global optimum; it is typically combined with intra-route
 * moves and the other inter-route operators.
 *
 * @param <P> the plan type
 * @param <N> the node type
 * @since 3.2.0
 */
@Slf4j
public abstract class AbstractTwoOptStarAlgorithm<P extends Planable<P, N, ?>, N extends Nodeable<N>>
        extends BaseAlgorithm {

    /**
     * Upper bound on the moves one call of {@link #apply(List, List)} accepts; only reached when {@link #compare}
     * keeps accepting moves that do not converge (for example by accepting ties).
     */
    private static final int MAX_MOVES = 100_000;

    /**
     * Costs the routes (edge by edge, or whole candidate routes) and supplies the zone predicate and the
     * nearest-node ranking; must be initialized with every node of the plans.
     */
    protected final PathCostCalculation<P, N, ?> costCalculation;
    /**
     * Re-assigns the resources of every candidate plan set; a move whose plans cannot all be assigned is refused.
     */
    protected final TrackableAssignment<P, ?> trackableAssignment;
    /**
     * Improves the two routes of every accepted move; must not modify its argument.
     */
    protected final LocalSearchAlgorithm<P> localSearchAlgorithm;
    /**
     * Judges the new routes of a candidate in the default {@link #isRouteFeasible}.
     */
    protected final FeasibilityChecker<P> feasibilityChecker;
    /**
     * How many nearest nodes of a stop qualify as the other end of a new edge (see the class description);
     * {@code 0} admits every cut.
     */
    protected final int neighbors;

    /**
     * Creates a 2-opt* search.
     *
     * @param costCalculation      costs the routes and supplies zones and the nearest-node ranking; must be initialized
     *                             with every node of the plans
     * @param trackableAssignment  re-assigns the resources of every candidate plan set
     * @param localSearchAlgorithm improves the two routes of every accepted move; must not modify its argument
     *                             (an identity local search is valid)
     * @param feasibilityChecker   judges the new routes of a candidate (see {@link #isRouteFeasible})
     * @param neighbors            how many nearest nodes of a stop qualify as the other end of a new edge;
     *                             {@code 0} considers every cut
     * @throws NullPointerException     if a collaborator is {@code null}
     * @throws IllegalArgumentException if {@code neighbors < 0}
     */
    public AbstractTwoOptStarAlgorithm(PathCostCalculation<P, N, ?> costCalculation,
            TrackableAssignment<P, ?> trackableAssignment, LocalSearchAlgorithm<P> localSearchAlgorithm,
            FeasibilityChecker<P> feasibilityChecker, int neighbors) {
        if (neighbors < 0) {
            throw new IllegalArgumentException("neighbors must not be negative: " + neighbors);
        }
        this.costCalculation = Objects.requireNonNull(costCalculation, "costCalculation");
        this.trackableAssignment = Objects.requireNonNull(trackableAssignment, "trackableAssignment");
        this.localSearchAlgorithm = Objects.requireNonNull(localSearchAlgorithm, "localSearchAlgorithm");
        this.feasibilityChecker = Objects.requireNonNull(feasibilityChecker, "feasibilityChecker");
        this.neighbors = neighbors;
    }

    /**
     * Partitions {@code plans} into at most {@code maxSplitCount} independent zone groups (see
     * {@link ZoneSplitAlgorithm}) and optimizes them through {@link ZoneGroups}: first in parallel, each group limited
     * to the resources its own plans hold, then, for the groups that wanted an idle resource, once more one after the
     * other in input order against the current plans of the other groups. No resource is booked twice and the result
     * does not depend on thread timing.
     *
     * @param plans         the plans to improve; not modified, nor are the plan objects in it
     * @param maxSplitCount the maximum number of zone groups; at least {@code 1}
     * @return a new list holding every group's result, groups in the order of their first plan in {@code plans}
     * @throws CancelException          if the search was cancelled
     * @throws IllegalArgumentException if {@code maxSplitCount < 1}
     * @throws ArithmeticException      if a summed cost does not fit a {@code long}
     */
    public List<P> apply(List<P> plans, int maxSplitCount) {
        return ZoneGroups.apply(costCalculation, trackableAssignment, maxSplitCount, plans, this::apply,
                this::cancel);
    }

    /**
     * Optimizes the whole list as one group, without zone partitioning and with no plans of other groups to honour.
     *
     * @param plans the plans to improve; a mutable list owned by the caller, whose elements are replaced by improved
     *              copies (an emptied route is removed; the plan objects themselves are not modified)
     * @return {@code plans}
     * @throws CancelException       if the search was cancelled
     * @throws ArithmeticException   if a summed cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a stop of the plans
     */
    public List<P> apply(List<P> plans) {
        return apply(new ArrayList<>(), plans);
    }

    /**
     * The search described in the class description, against the resources {@code otherPlans} hold. Plans rejected
     * by {@link #supports(Planable)} take no part in a move (their resources may still be re-assigned by the
     * assignment of a candidate).
     *
     * @param otherPlans the plans of the other zone groups, whose resources the assignment must leave alone; not
     *                   optimized and not modified here
     * @param plans      the plans to improve; its elements are replaced by improved copies
     * @return {@code plans}
     * @throws CancelException       if the search was cancelled
     * @throws ArithmeticException   if a summed cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a stop of the plans
     */
    protected List<P> apply(List<P> otherPlans, List<P> plans) {
        Search search = new Search(otherPlans, plans);
        int moves = 0;
        boolean improved = true;
        while (improved) {
            improved = false;
            for (int a = 0; a < plans.size(); a++) {
                for (int b = a + 1; b < plans.size(); b++) {
                    // Retry the pair after every accepted move: both of its routes just changed. A dropped route
                    // shifts the later ones down, so the indexes are re-checked on every round.
                    while (true) {
                        // Improvement, not construction: an interrupt keeps the moves accepted so far.
                        if (isInterrupted()) {
                            return plans;
                        }
                        if (b >= plans.size() || !supports(plans.get(a)) || !supports(plans.get(b))
                                || !search.improve(a, b)) {
                            break;
                        }
                        improved = true;
                        if (++moves >= MAX_MOVES) {
                            log.warn("2-opt* stopped after {} accepted moves without converging; check that"
                                    + " compare() is a strict improvement", MAX_MOVES);
                            return plans;
                        }
                    }
                }
            }
        }
        return plans;
    }

    /**
     * Whether {@code plan} may take part in a move at all. The default implementation returns {@code true}.
     *
     * @param plan an element of the list being improved
     * @return {@code true} if tails may be exchanged with {@code plan}
     * @since 3.2.0
     */
    protected boolean supports(P plan) {
        return true;
    }

    /**
     * A cheap veto on the cut pair {@code (i, j)} between {@code first} and {@code second}: asked only for candidates
     * that {@link #compare} accepted, before the candidate is built, the plan list copied and the resources assigned
     * (the expensive steps of a candidate). The default implementation returns {@code true}. Override it with a
     * necessary condition of feasibility that is cheaper than the assignment, for example a load limit checked from
     * the customer counts or loads of the two heads and tails: on capacity-bound routes most improving tail exchanges
     * overload a vehicle, and each one the assignment refuses costs a copy of every plan and an assignment run. The
     * veto must not reject a move the gates after it would accept unless that is intended, since the result is a
     * local optimum only of the moves it lets through.
     *
     * @param first  the earlier plan of the pair, as it is in the list; must not be modified
     * @param second the later plan of the pair, as it is in the list; must not be modified
     * @param i      the cut in {@code first}: its first {@code i} customers stay, the others move to {@code second}
     * @param j      the cut in {@code second}: its first {@code j} customers stay, the others move to {@code first}
     * @return {@code true} if the candidate may be built and judged
     * @since 3.2.0
     */
    protected boolean supports(P first, P second, int i, int j) {
        return true;
    }

    /**
     * Whether a candidate is accepted over the current state, judged by the total cost of the plan list: the summed
     * cost of every plan after the move (an emptied route left out) against the summed cost before it. Asked first
     * for every admissible cut, with the cost computed from the edges or from candidate copies still holding the
     * resources of the routes they came from, and, without edge-additive costs, once more after the resource
     * assignment. The default accepts a strictly lower total. An override must also be a strict improvement
     * (irreflexive and transitive over the states the search visits): accepting moves that are not better only stops
     * at the cap of 100&nbsp;000 accepted moves per call of {@link #apply(List, List)}.
     *
     * @param newCost the total cost of the plan list after the candidate move
     * @param oldCost the total cost of the plan list as it is
     * @return {@code true} to accept the candidate
     * @since 3.2.0
     */
    protected boolean compare(long newCost, long oldCost) {
        return newCost < oldCost;
    }

    /**
     * The route feasibility gate: whether a route the move creates may be accepted. Asked for each new route of a
     * candidate that passed the cost test and the resource assignment (so it holds the resource it would run with),
     * never for unchanged routes. The default asks the {@link #feasibilityChecker}.
     *
     * @param plan a new route of a candidate, as assigned; must not be modified
     * @return {@code true} if the route may be accepted
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return feasibilityChecker.getResult(plan).isFeasible();
    }

    /**
     * Builds the route whose stops are {@code nodes}, in that order, keeping the identity, resource, zone and any
     * other state of {@code plan}: the new route replaces {@code plan} in the list.
     *
     * @param plan  a fresh copy of the route the result replaces, owned by this call: the implementation may rebuild
     *              and return it in place
     * @param nodes the new stop order, a new list: the route's own origin (if any), customers of both routes, the
     *              route's own destination (if any); the nodes are copies owned by this call
     * @return the new route
     * @since 3.2.0
     */
    protected abstract P getPlan(P plan, List<N> nodes);

    /**
     * Requests an abort of this algorithm and of its local search; see {@link BaseAlgorithm#cancel()}.
     */
    @Override
    public void cancel() {
        localSearchAlgorithm.cancel();
        super.cancel();
    }

    /**
     * Requests a graceful stop of this algorithm and of its local search; see {@link BaseAlgorithm#interrupt()}.
     */
    @Override
    public void interrupt() {
        localSearchAlgorithm.interrupt();
        super.interrupt();
    }

    /**
     * The customers of a route and its cost: the customers are the stops at {@code [head, head + count)}, the stops
     * before them the origin (if any), the stops after them the destination (if any). With edge-additive costs
     * {@code prefix[k]} is the cost of the path through the first {@code k + 1} stops.
     */
    private record Route<N>(List<N> nodes, int head, int count, long cost, long[] prefix) {

        N customer(int k) {
            return nodes.get(head + k - 1);
        }

        /**
         * The cost of the edges inside {@code [from, to)}.
         */
        long inner(int from, int to) {
            return to - from < 2 ? 0 : prefix[to - 1] - prefix[from];
        }
    }

    /**
     * A collected improving cut pair and the total cost it leads to.
     */
    private record Cut(int i, int j, long total) {
    }

    /**
     * The state of one call of {@link #apply(List, List)}: the route summaries, the total cost and the nearest-node
     * sets read so far. Local to the call, so concurrent calls never share it.
     */
    private final class Search {

        private final List<P> otherPlans;
        private final List<P> plans;
        private final boolean additive = costCalculation.isEdgeAdditive();
        private final Map<String, Set<String>> nearest = new HashMap<>();
        private final List<Route<N>> routes = new ArrayList<>();
        private long total;

        Search(List<P> otherPlans, List<P> plans) {
            this.otherPlans = otherPlans;
            this.plans = plans;
            // The caller's plan objects are costed through copies, so not even a cached cost of theirs changes.
            summarize(true);
        }

        private void summarize(boolean callersPlans) {
            routes.clear();
            long sum = 0;
            for (P plan : plans) {
                Route<N> route = route(plan, callersPlans);
                routes.add(route);
                sum = Math.addExact(sum, route.cost());
            }
            total = sum;
        }

        private Route<N> route(P plan, boolean callersPlan) {
            List<N> nodes = plan.getNodes();
            int size = nodes.size();
            int head = size > 0 && nodes.getFirst().getType() == Nodeable.Type.ORIGIN ? 1 : 0;
            int tail = size > head && nodes.getLast().getType() == Nodeable.Type.DESTINATION ? 1 : 0;
            if (!additive) {
                long cost = costCalculation.calculateCost(callersPlan ? plan.copy() : plan);
                return new Route<>(nodes, head, size - head - tail, cost, null);
            }
            long[] prefix = new long[size];
            for (int k = 1; k < size; k++) {
                prefix[k] = Math.addExact(prefix[k - 1], costCalculation.calculateCost(nodes.get(k - 1), nodes.get(k)));
            }
            return new Route<>(nodes, head, size - head - tail, size == 0 ? 0 : prefix[size - 1], prefix);
        }

        /**
         * Searches the pair {@code (a, b)} and commits the best acceptable candidate.
         */
        boolean improve(int a, int b) {
            P first = plans.get(a);
            P second = plans.get(b);
            Route<N> ra = routes.get(a);
            Route<N> rb = routes.get(b);
            int p = ra.count();
            int q = rb.count();
            boolean[] intoFirst = admitted(first, rb);
            boolean[] intoSecond = admitted(second, ra);
            long pairCost = Math.addExact(ra.cost(), rb.cost());
            List<Cut> cuts = new ArrayList<>();
            for (int i = 0; i <= p; i++) {
                for (int j = 0; j <= q; j++) {
                    checkCancel();
                    if ((i == p && j == q) || !intoFirst[j] || !intoSecond[i] || !isNearEnough(ra, rb, i, j)) {
                        continue;
                    }
                    long newPair = additive ? edgeCost(ra, rb, i, j) : builtCost(first, second, ra, rb, i, j);
                    long newTotal = Math.addExact(total - pairCost, newPair);
                    if (compare(newTotal, total)) {
                        cuts.add(new Cut(i, j, newTotal));
                    }
                }
            }
            // A stable sort: candidates with equal totals stay in index order.
            cuts.sort(Comparator.comparingLong(Cut::total));
            for (Cut cut : cuts) {
                checkCancel();
                if (supports(first, second, cut.i(), cut.j()) && commit(a, b, cut)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * {@code admitted[k]}: whether every customer behind cut {@code k} of {@code source} may move into
         * {@code target}, by the zone rule.
         */
        private boolean[] admitted(P target, Route<N> source) {
            boolean[] admitted = new boolean[source.count() + 1];
            admitted[source.count()] = true;
            for (int k = source.count() - 1; k >= 0; k--) {
                admitted[k] = admitted[k + 1]
                        && costCalculation.isNeighbor(target.getZone(), source.customer(k + 1).getZone());
            }
            return admitted;
        }

        private boolean isNearEnough(Route<N> ra, Route<N> rb, int i, int j) {
            if (neighbors == 0) {
                return true;
            }
            boolean firstEdge = i >= 1 && j < rb.count();
            boolean secondEdge = j >= 1 && i < ra.count();
            if (!firstEdge && !secondEdge) {
                return true;
            }
            return (firstEdge && isNear(ra.customer(i), rb.customer(j + 1)))
                    || (secondEdge && isNear(rb.customer(j), ra.customer(i + 1)));
        }

        private boolean isNear(N from, N to) {
            return nearest.computeIfAbsent(from.getCode(), this::nearestCodes).contains(to.getCode());
        }

        private Set<String> nearestCodes(String code) {
            Set<String> codes = new HashSet<>();
            for (N node : costCalculation.getClosestNodes(code)) {
                if (codes.size() == neighbors) {
                    break;
                }
                if (!node.getCode().equals(code)) {
                    codes.add(node.getCode());
                }
            }
            return codes;
        }

        /**
         * The summed cost of the two new routes from the prefix sums (an emptied route counts {@code 0}).
         */
        private long edgeCost(Route<N> ra, Route<N> rb, int i, int j) {
            return Math.addExact(joined(ra, rb, i, j), joined(rb, ra, j, i));
        }

        /**
         * The cost of {@code own[0, head + i) + other[head + j, head + count) + own's destination}, or {@code 0} if it
         * holds no customer.
         */
        private long joined(Route<N> own, Route<N> other, int i, int j) {
            if (i == 0 && j == other.count()) {
                return 0;
            }
            int headEnd = own.head() + i;
            int tailFrom = other.head() + j;
            int tailEnd = other.head() + other.count();
            int destinationFrom = own.head() + own.count();
            int size = own.nodes().size();
            long cost = Math.addExact(own.inner(0, headEnd), other.inner(tailFrom, tailEnd));
            cost = Math.addExact(cost, own.inner(destinationFrom, size));
            // the joints between the non-empty parts: head -> tail -> destination
            N last = headEnd > 0 ? own.nodes().get(headEnd - 1) : null;
            if (tailEnd > tailFrom) {
                if (last != null) {
                    cost = Math.addExact(cost, costCalculation.calculateCost(last, other.nodes().get(tailFrom)));
                }
                last = other.nodes().get(tailEnd - 1);
            }
            if (size > destinationFrom && last != null) {
                cost = Math.addExact(cost, costCalculation.calculateCost(last, own.nodes().get(destinationFrom)));
            }
            return cost;
        }

        /**
         * The summed cost of the two new routes, built on copies and costed in full.
         */
        private long builtCost(P first, P second, Route<N> ra, Route<N> rb, int i, int j) {
            List<P> built = build(first, second, ra, rb, i, j);
            long cost = 0;
            for (P plan : built) {
                if (plan != null) {
                    cost = Math.addExact(cost, costCalculation.calculateCost(plan));
                }
            }
            return cost;
        }

        /**
         * The two new routes {@code [A', B']} built on copies; an element is {@code null} when the route holds no
         * customer.
         */
        private List<P> build(P first, P second, Route<N> ra, Route<N> rb, int i, int j) {
            P firstCopy = first.copy();
            P secondCopy = second.copy();
            // Both stop lists are taken before either route is built: getPlan may rebuild its copy in place.
            List<N> firstNodes = i == 0 && j == rb.count() ? null : joinedNodes(firstCopy, ra, secondCopy, rb, i, j);
            List<N> secondNodes = j == 0 && i == ra.count() ? null : joinedNodes(secondCopy, rb, firstCopy, ra, j, i);
            List<P> built = new ArrayList<>(2);
            built.add(firstNodes == null ? null : getPlan(firstCopy, firstNodes));
            built.add(secondNodes == null ? null : getPlan(secondCopy, secondNodes));
            return built;
        }

        private List<N> joinedNodes(P own, Route<N> ownRoute, P other, Route<N> otherRoute, int i, int j) {
            List<N> ownNodes = own.getNodes();
            List<N> otherNodes = other.getNodes();
            List<N> nodes = new ArrayList<>(ownNodes.size() + otherNodes.size());
            nodes.addAll(ownNodes.subList(0, ownRoute.head() + i));
            nodes.addAll(otherNodes.subList(otherRoute.head() + j, otherRoute.head() + otherRoute.count()));
            nodes.addAll(ownNodes.subList(ownRoute.head() + ownRoute.count(), ownNodes.size()));
            return nodes;
        }

        /**
         * Builds the candidate of {@code cut}, assigns it, re-judges it and, if it passes every gate, commits it.
         */
        private boolean commit(int a, int b, Cut cut) {
            List<P> built = build(plans.get(a), plans.get(b), routes.get(a), routes.get(b), cut.i(), cut.j());
            List<P> candidate = new ArrayList<>(plans.size());
            for (int k = 0; k < plans.size(); k++) {
                P plan = k == a ? built.get(0) : k == b ? built.get(1) : plans.get(k).copy();
                if (plan != null) {
                    candidate.add(plan);
                }
            }
            int firstIndex = built.get(0) == null ? -1 : a;
            int secondIndex = built.get(1) == null ? -1 : firstIndex < 0 ? b - 1 : b;
            if (!trackableAssignment.assign(otherPlans, candidate)) {
                return false;
            }
            // The repair passes of the assignment may replace elements: re-read the new routes by position.
            P newFirst = firstIndex < 0 ? null : candidate.get(firstIndex);
            P newSecond = secondIndex < 0 ? null : candidate.get(secondIndex);
            if (additive) {
                // The total is known; cost the new routes once so that a plan caching its cost is up to date.
                if (newFirst != null) {
                    costCalculation.calculateCost(newFirst);
                }
                if (newSecond != null) {
                    costCalculation.calculateCost(newSecond);
                }
            } else {
                long newTotal = 0;
                for (P plan : candidate) {
                    newTotal = Math.addExact(newTotal, costCalculation.calculateCost(plan));
                }
                if (!compare(newTotal, total)) {
                    return false;
                }
            }
            // Every route whose stops or resource the move changed, not only the rebuilt ones: the re-assignment may
            // have moved a bystander route to another unit, and a resource-dependent rule must be asked about it.
            int removedIndex = built.get(0) == null ? a : built.get(1) == null ? b : -1;
            if (!areChangedRoutesFeasible(plans, candidate, removedIndex,
                    AbstractTwoOptStarAlgorithm.this::isRouteFeasible)) {
                return false;
            }
            if (log.isDebugEnabled()) {
                log.debug("2-opt* between {} and {} at cuts ({}, {}): total {} -> {}", plans.get(a).getCode(),
                        plans.get(b).getCode(), cut.i(), cut.j(), total, cut.total());
            }
            plans.clear();
            plans.addAll(candidate);
            if (firstIndex >= 0) {
                plans.set(firstIndex, localSearchAlgorithm.apply(plans.get(firstIndex)));
            }
            if (secondIndex >= 0) {
                plans.set(secondIndex, localSearchAlgorithm.apply(plans.get(secondIndex)));
            }
            // Every plan in the list is now a copy owned by this search.
            summarize(false);
            return true;
        }

    }

}
