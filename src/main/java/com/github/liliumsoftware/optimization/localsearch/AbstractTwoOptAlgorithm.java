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

import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Classic 2-opt for a closed tour: repeatedly reverses the sub-path between two positions and keeps the result whenever
 * it is both strictly cheaper and feasible, restarting the scan from the top on every accepted reversal
 * (first improvement, not best improvement). Runs until a full pass finds no improving reversal: a local optimum, not a
 * global one. O(n&sup2;) candidate pairs per pass, each costed in O(n), or in O(1) under the edge-additive capability
 * (see below).
 *
 * <p>The origin always stays first. A trailing {@link Nodeable.Type#DESTINATION} node also stays last; on an
 * <em>open</em> plan (last node a customer) the final stop takes part in reversals like any other customer.
 * {@link AbstractOpenTwoOptAlgorithm} adds relocation moves that are specific to open paths.
 *
 * <p>Candidates are costed with {@link PathCostCalculation#calculateCost(Planable) costCalculation.calculateCost(plan)}
 * (not {@link Planable#getCost()}) and judged by {@link #isRouteFeasible} (by default the {@link FeasibilityChecker}).
 * Every candidate is built by {@link #twoOptSwap} on a fresh {@link Planable#copy() copy}, so the plan passed to
 * {@link #apply(Planable)} is never modified. {@link #cancel()} aborts with a {@link CancelException};
 * {@link #interrupt()} is polled at every step of the outer loop and returns the best plan found so far (at worst the
 * input). The class holds no mutable state beyond the signal flags, so one instance may improve independent plans
 * concurrently.
 *
 * <p><strong>Algorithm.</strong> 2-opt (Croes 1958) in its first-improvement form, on a path whose end points are
 * fixed where the plan has a depot stop there. Because every candidate is recosted in full through the cost calculation
 * (not by the four changed edges), it is correct for asymmetric matrices and for costs that depend on the plan, at the
 * price of O(n) per candidate. Deterministic. The result is a local optimum of the reversal neighbourhood under the
 * feasibility gate (no single feasible reversal lowers the cost), which is in general not the cheapest order. Every
 * accepted move strictly lowers an integral cost, so the search terminates.
 *
 * <p><strong>Delta evaluation.</strong> When the cost model declares
 * {@link com.github.liliumsoftware.optimization.calculation.CostCalculation#isEdgeAdditive() isEdgeAdditive()}, the
 * search keeps forward and backward prefix sums of the current plan's edge costs (rebuilt in O(n) after every accepted
 * move) and costs each reversal from them in O(1): the two new junction edges plus the reversed segment driven
 * backwards, so asymmetric matrices are costed exactly. Only a candidate whose cost so computed is strictly below the
 * current cost is built by {@link #twoOptSwap} and recosted with {@code calculateCost(plan)}; that recost must agree,
 * and the gate is then asked as before. The scan order, the {@link #supports(Planable, int, int)} calls, the
 * candidates passed to {@link #isRouteFeasible} and therefore the result are identical to the full evaluation; only
 * the candidates that could never have been accepted are no longer built. A cost model that declares the capability
 * falsely is detected, not trusted: when the recost of a built candidate, or of the current plan, differs from its edge
 * sum, {@link #apply(Planable)} throws {@link IllegalStateException} instead of continuing on wrong numbers (a false
 * declaration can still hide an improving candidate whose edge sum is not below the current cost, but it can never
 * make the search accept a candidate on a wrong cost). When a sum does not fit a {@code long} the affected candidate
 * is evaluated in full.
 *
 * @param <P> the plan type
 * @param <N> the node type
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractTwoOptAlgorithm<P
        extends Planable<P, N, ?>, N extends Nodeable<N>> extends LocalSearchAlgorithm<P> {

    /**
     * Costs every candidate; its matrix must contain every stop of the plans to improve.
     */
    protected final PathCostCalculation<P, N, ?> costCalculation;
    /**
     * Judges every cheaper candidate; only feasible candidates are accepted.
     */
    protected final FeasibilityChecker<P> feasibilityChecker;

    /**
     * Improves {@code plan} by segment reversals until no reversal is both strictly cheaper and feasible, or until
     * {@link #interrupt()} is observed. For every position pair {@code (i, j)} admitted by
     * {@link #supports(Planable, int, int)} it reverses the segment {@code [i, j)} of a copy of the current best plan;
     * a trailing destination is never part of a segment.
     *
     * @param plan the plan to improve; not modified
     * @return the best plan found: {@code plan} itself when {@link #supports(Planable)} rejects it or no reversal
     *         improves it, otherwise a plan returned by {@link #twoOptSwap}
     * @throws CancelException       if the search was cancelled or the running thread interrupted
     * @throws ArithmeticException   if a plan's cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a stop of the plan, or if the cost
     *                               calculation declares the edge-additive capability but a recosted plan's cost
     *                               differs from the sum of its edge costs (see the class description)
     */
    @Override
    public P apply(P plan) {
        if (!this.supports(plan)) {
            return plan;
        }
        P bestPlan = plan;
        long bestCost = costCalculation.calculateCost(bestPlan);
        // Delta evaluation (see the class description): null when the cost model does not declare the capability.
        boolean edgeAdditive = costCalculation.isEdgeAdditive();
        RouteEdgeSums<P, N> sums = edgeAdditive ? RouteEdgeSums.of(costCalculation, bestPlan, bestCost) : null;
        // A destination is pinned last (the reversed segment [i, j) must end before it); an open plan's last
        // customer is a legitimate part of a reversal, so j may then reach getCount().
        int lastExclusive = endsWithDestination(bestPlan) ? bestPlan.getCount() - 1 : bestPlan.getCount();
        for (int i = 0; i < bestPlan.getCount(); i++) {
            // Improvement, not construction: an interrupt keeps the best plan found so far (at worst the input).
            if (isInterrupted()) {
                break;
            }
            for (int j = i + 2; j <= lastExclusive; j++) {
                checkCancel();
                if (!this.supports(bestPlan, i, j)) {
                    continue;
                }
                // With the sums, a candidate that is not strictly cheaper is never built: the full evaluation below
                // would reject it on cost before asking the feasibility gate, so the result cannot change.
                long estimate = sums == null ? RouteEdgeSums.UNKNOWN : sums.reversal(i, j);
                if (estimate != RouteEdgeSums.UNKNOWN && estimate >= bestCost) {
                    continue;
                }
                P newPlan = this.twoOptSwap(bestPlan.copy(), i, j);
                long newCost = costCalculation.calculateCost(newPlan);
                if (estimate != RouteEdgeSums.UNKNOWN && newCost != estimate) {
                    throw RouteEdgeSums.violation(newPlan, newCost, estimate);
                }
                if (newCost < bestCost && isRouteFeasible(newPlan)) {
                    bestPlan = newPlan;
                    bestCost = newCost;
                    sums = edgeAdditive ? RouteEdgeSums.of(costCalculation, bestPlan, bestCost) : null;
                    i = -1;
                    log.trace("TwoOpt plan: {}", bestPlan);
                    break;
                }
            }
        }
        return bestPlan;
    }

    /**
     * Whether {@code plan}, a candidate that is strictly cheaper than the current best plan, may be accepted: the
     * single route-feasibility question of this search. It is asked only for candidates that passed the cost test,
     * once per candidate, never for the input plan. The default returns
     * {@code feasibilityChecker.getResult(plan).isFeasible()}; override it to combine the checker with further rules
     * or to replace it.
     *
     * @param plan the candidate, as returned by {@link #twoOptSwap}
     * @return {@code true} if the candidate may become the current best plan
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return feasibilityChecker.getResult(plan).isFeasible();
    }

    private boolean endsWithDestination(P plan) {
        return plan.getCount() > 0 && plan.getNodes().getLast().getType() == Nodeable.Type.DESTINATION;
    }

    /**
     * The node sequence of {@code plan} with the segment {@code [i, j)} reversed, as a new list; {@code plan} is not
     * modified. A helper for implementing {@link #twoOptSwap}.
     *
     * @param plan the plan whose nodes are read
     * @param i    the first position of the reversed segment
     * @param j    the exclusive end of the reversed segment; may equal {@code plan.getCount()}
     * @return a new list holding the reordered nodes (the same node instances)
     * @throws IndexOutOfBoundsException if {@code i > j} or either position lies outside the node list
     */
    protected List<N> calculateTwoOptSwap(P plan, int i, int j) {
        List<N> newNodes = new ArrayList<>(plan.getNodes().subList(0, i));
        List<N> middlePart = new ArrayList<>(plan.getNodes().subList(i, j));
        Collections.reverse(middlePart);
        newNodes.addAll(middlePart);
        newNodes.addAll(plan.getNodes().subList(j, plan.getCount()));
        return newNodes;
    }

    /**
     * Builds the candidate with the segment {@code [i, j)} reversed, typically from {@link #calculateTwoOptSwap}. The
     * returned plan is costed with {@code costCalculation.calculateCost(plan)} and, when accepted, becomes the current
     * best plan, so it must keep the plan's resource, zone and any other state the domain relies on. Under the
     * edge-additive capability it must hold exactly the stops of {@link #calculateTwoOptSwap} in that order, because
     * the search only builds candidates whose edge sum in that order improves.
     *
     * @param plan a fresh copy of the current best plan, owned by this call: the implementation may rebuild and return
     *             it in place
     * @param i    the first position of the reversed segment
     * @param j    the exclusive end of the reversed segment; may equal {@code plan.getCount()} on an open plan
     * @return the candidate plan
     */
    protected abstract P twoOptSwap(P plan, int i, int j);

}
