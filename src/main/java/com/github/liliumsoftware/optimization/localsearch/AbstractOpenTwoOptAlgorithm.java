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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 2-opt variant for open (non-returning) plans, where the destination, if any, must stay last. Because an open path
 * has no closing edge, a plain reversal misses improvements that moving a segment to the end of the path catches, so
 * for every position pair {@code (i, j)} admitted by {@link #supports(Planable, int, int)} three candidates are
 * evaluated, all built from the node order of the same current best plan:
 * <ol>
 *   <li>the segment {@code [i, j)} reversed in place;</li>
 *   <li>the segment {@code [i, j)} moved to the end of the path (in front of the destination, if any);</li>
 *   <li>the tail {@code [j, end)} reversed and placed in front of the segment {@code [i, j)}, which again ends the
 *       path.</li>
 * </ol>
 * Of the candidates that are strictly cheaper than that plan and feasible, the step keeps the cheapest (the earliest in
 * the order above on ties). After a step that accepted a candidate the scan restarts from the top (first improvement);
 * it ends when a full pass accepts nothing. The outer position {@code i} runs over the plan's stops
 * ({@code 0 <= i < getCount()}) and {@code j} from {@code i + 2} up to the end of the path (in front of the
 * destination, if any).
 *
 * <p>Candidates are costed with {@link PathCostCalculation#calculateCost(Planable) costCalculation.calculateCost(plan)}
 * (not {@link Planable#getCost()}), judged by {@link #isRouteFeasible} (by default the {@link FeasibilityChecker}) and
 * built by {@link #getPlan} on fresh {@link Planable#copy() copies}, so the plan passed to {@link #apply(Planable)} is
 * never modified. {@link #cancel()} aborts with a {@link CancelException}; {@link #interrupt()} is polled at every step
 * of the outer loop and returns the best plan found so far (at worst the input). The class holds no mutable state
 * beyond the signal flags, so one instance may improve independent plans concurrently.
 *
 * <p><strong>Algorithm.</strong> First-improvement 2-opt extended by two Or-opt style moves towards the free end of an
 * open path. Like the closed variant it recosts every candidate in full (O(n) per candidate, three candidates per
 * position pair, O(n²) pairs per pass), so it is correct for asymmetric and plan-dependent costs. Deterministic; the
 * result is a local optimum of these three moves, not a global one, and the search terminates because every accepted
 * step strictly lowers an integral cost.
 *
 * <p><strong>Delta evaluation.</strong> When the cost model declares
 * {@link com.github.liliumsoftware.optimization.calculation.CostCalculation#isEdgeAdditive() isEdgeAdditive()}, the
 * search keeps forward and backward prefix sums of the current plan's edge costs (rebuilt in O(n) after every accepted
 * step) and costs each of the three candidates from them in O(1), reversed stretches driven backwards, so asymmetric
 * matrices are costed exactly. Only a candidate whose cost so computed is strictly below the best cost of the step so
 * far is built by {@link #getPlan} and recosted with {@code calculateCost(plan)}; that recost must agree, and the gate
 * is then asked as before. The scan order, the {@link #supports(Planable, int, int)} calls, the candidates passed to
 * {@link #isRouteFeasible} and therefore the result are identical to the full evaluation. A cost model that declares
 * the capability falsely is detected, not trusted: when the recost of a built candidate, or of the current plan,
 * differs from its edge sum, {@link #apply(Planable)} throws {@link IllegalStateException} (a false declaration can
 * still hide an improving candidate whose edge sum is not below the current cost, but never makes the search accept a
 * candidate on a wrong cost). A candidate whose sum does not fit a {@code long}, and a plan whose destination is not
 * its last stop, are evaluated in full.
 *
 * @param <P> the plan type
 * @param <N> the node type
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractOpenTwoOptAlgorithm<P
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
     * Improves {@code plan} by reversal and relocation moves (see the class description) until a full pass accepts no
     * candidate, or until {@link #interrupt()} is observed.
     *
     * @param plan the plan to improve; not modified
     * @return the best plan found: {@code plan} itself when {@link #supports(Planable)} rejects it or nothing improves
     *         it, otherwise a plan returned by {@link #getPlan}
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
        N destination = plan.getDestination();
        // Delta evaluation (see the class description): null when the cost model does not declare the capability.
        boolean edgeAdditive = costCalculation.isEdgeAdditive();
        RouteEdgeSums<P, N> sums = edgeAdditive ? edgeSums(bestPlan, bestCost) : null;
        long[] estimates = new long[3];
        for (int i = 0; i < bestPlan.getCount(); i++) {
            // Improvement, not construction: an interrupt keeps the best plan found so far (at worst the input).
            if (isInterrupted()) {
                break;
            }
            for (int j = i + 2; j <= (destination == null ? bestPlan.getCount() : bestPlan.getCount() - 1); j++) {
                checkCancel();
                if (!this.supports(bestPlan, i, j)) {
                    continue;
                }
                // All three candidates of a step are built from the same snapshot of the current best plan, and the
                // cheapest feasible one that improves on it wins (the earliest on ties). Each is built from its own
                // copy, so getPlan may rebuild the plan it is given in place (as twoOptSwap may in the closed variant)
                // without touching the caller's plan or the other candidates.
                P snapshot = bestPlan;
                estimate(sums, i, j, destination == null ? bestPlan.getCount() : bestPlan.getCount() - 1, estimates);
                boolean found = false;
                for (int move = 1; move <= 3; move++) {
                    // With the sums, a candidate that is not strictly cheaper than the best so far is never built:
                    // the full evaluation would reject it on cost before asking the gate.
                    long estimate = estimates[move - 1];
                    if (estimate != RouteEdgeSums.UNKNOWN && estimate >= bestCost) {
                        continue;
                    }
                    P newPlan = this.getPlan(snapshot.copy(), candidate(move, snapshot.copy(), i, j));
                    long newCost = costCalculation.calculateCost(newPlan);
                    if (estimate != RouteEdgeSums.UNKNOWN && newCost != estimate) {
                        throw RouteEdgeSums.violation(newPlan, newCost, estimate);
                    }
                    if (newCost < bestCost && isRouteFeasible(newPlan)) {
                        bestPlan = newPlan;
                        bestCost = newCost;
                        found = true;
                    }
                }

                if (found) {
                    sums = edgeAdditive ? edgeSums(bestPlan, bestCost) : null;
                    i = -1;
                    log.trace("OpenTwoOpt plan: {}", bestPlan);
                    break;
                }
            }
        }
        return bestPlan;
    }

    /**
     * The prefix sums of {@code plan}, or {@code null} when its destination is not its last stop: the candidates are
     * built around the destination {@link Planable#getDestination()} returns, which the sums assume to be the last
     * stop, so such a plan is evaluated in full.
     */
    private RouteEdgeSums<P, N> edgeSums(P plan, long cost) {
        N destination = plan.getDestination();
        if (destination != null && plan.getNodes().getLast() != destination) {
            return null;
        }
        return RouteEdgeSums.of(costCalculation, plan, cost);
    }

    /**
     * Fills {@code estimates} with the costs of the three candidates of the pair {@code (i, j)}, in move order, or with
     * {@link RouteEdgeSums#UNKNOWN} when there are no sums.
     */
    private static void estimate(RouteEdgeSums<?, ?> sums, int i, int j, int end, long[] estimates) {
        if (sums == null) {
            Arrays.fill(estimates, RouteEdgeSums.UNKNOWN);
        } else {
            estimates[0] = sums.reversal(i, j);
            estimates[1] = sums.relocation(i, j, end, false);
            estimates[2] = sums.relocation(i, j, end, true);
        }
    }

    /**
     * Whether {@code plan}, a candidate that is strictly cheaper than the best plan of the current step, may be
     * accepted: the single route-feasibility question of this search. It is asked only for candidates that passed the
     * cost test, once per candidate, never for the input plan. The default returns
     * {@code feasibilityChecker.getResult(plan).isFeasible()}; override it to combine the checker with further rules
     * or to replace it.
     *
     * @param plan the candidate, as returned by {@link #getPlan}
     * @return {@code true} if the candidate may become the current best plan
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return feasibilityChecker.getResult(plan).isFeasible();
    }

    /**
     * Builds the candidate plan whose stops are {@code nodes}, in that order. The returned plan is costed with
     * {@code costCalculation.calculateCost(plan)} and, when accepted, becomes the current best plan, so it must keep
     * the plan's resource, zone and any other state the domain relies on. Under the edge-additive capability it must
     * hold exactly {@code nodes}, in that order, because the search only builds candidates whose edge sum in that
     * order improves.
     *
     * @param plan  a fresh copy of the current best plan, owned by this call: the implementation may rebuild and return
     *              it in place
     * @param nodes the candidate stop order, a new list built from another copy of the current best plan (its
     *              destination, if any, last)
     * @return the candidate plan
     */
    protected abstract P getPlan(P plan, List<N> nodes);

    private List<N> candidate(int move, P plan, int i, int j) {
        return switch (move) {
            case 1 -> plan1(plan, i, j);
            case 2 -> plan2(plan, i, j);
            default -> plan3(plan, i, j);
        };
    }

    private List<N> plan1(P plan, int i, int j) {
        List<N> nodes = new ArrayList<>(plan.getNodes().subList(0, i));
        List<N> middlePart = new ArrayList<>(plan.getNodes().subList(i, j));
        Collections.reverse(middlePart);
        nodes.addAll(middlePart);
        nodes.addAll(plan.getNodes().subList(j, plan.getCount()));
        return nodes;
    }

    private List<N> plan2(P plan, int i, int j) {
        N destination = plan.getDestination();
        List<N> nodes = new ArrayList<>(plan.getNodes().subList(0, i));
        nodes.addAll(plan.getNodes().subList(j, destination == null ? plan.getCount() : plan.getCount() - 1));
        nodes.addAll(plan.getNodes().subList(i, j));
        if (destination != null) {
            nodes.add(destination);
        }
        return nodes;
    }

    private List<N> plan3(P plan, int i, int j) {
        N destination = plan.getDestination();
        List<N> nodes = new ArrayList<>(plan.getNodes().subList(0, i));
        List<N> middlePart = new ArrayList<>(plan.getNodes().subList(j, destination == null ? plan.getCount()
                : plan.getCount() - 1));
        Collections.reverse(middlePart);
        nodes.addAll(middlePart);
        nodes.addAll(plan.getNodes().subList(i, j));
        if (destination != null) {
            nodes.add(destination);
        }
        return nodes;
    }

}
