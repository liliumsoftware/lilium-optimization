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

package com.github.liliumsoftware.optimization.merge;

import com.github.liliumsoftware.optimization.BaseAlgorithm;
import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import lombok.extern.slf4j.Slf4j;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Separates two plans along a shared zone boundary: when both plans serve exactly the same two real zones, the
 * customers are swapped so that each plan ends up with one zone. Zones are ordered by name; the plan tried first gives
 * up its customers of the zone that sorts first and receives the other plan's customers of the zone that sorts second
 * (appended in front of its destination, if any), and the other plan the reverse. Both plans then go through the local
 * search, and the move is committed when the resources of the whole list can still be assigned
 * ({@link TrackableAssignment#assign(List)}) and {@link #isRouteFeasible} accepts both changed routes (and any route
 * the re-assignment moved to another unit); there is no cost check.
 *
 * <p>A pair qualifies only when both plans cover exactly the same two zones, neither is {@code null} or the default
 * {@code "NoZone"} of {@link Nodeable#getZone()}, and the policy is not {@link OptimizationType#NO_RESTRICTION}.
 *
 * <p>{@link #apply(List)} scans the unordered plan pairs, tries both orientations of each and restarts from the first
 * pair after every accepted un-merge. It terminates whatever the costs do, because every accepted un-merge turns two
 * two-zone plans into single-zone plans. The list passed in is mutated by replacing its contents; the caller's plan
 * objects are never modified. {@link #cancel()} aborts with a {@link CancelException}; {@link #interrupt()} is polled
 * before every pair and returns the list with the un-merges accepted so far. Both signals are forwarded to the local
 * search. The class holds no mutable state beyond the signal flags, so one instance may run on independent lists
 * concurrently.
 *
 * <p><strong>Algorithm.</strong> A zone clean-up, not a cost optimizer: moves are accepted when the zone condition
 * improves and the resources can be assigned, without a cost test, so the total cost may rise. Deterministic. A scan
 * has m(m − 1) ordered plan pairs, each candidate a copy of all plans, a local search and a resource assignment. The
 * whole plan set must be passed: resources are re-assigned among the plans of the list alone.
 *
 * @param <P> the plan type
 * @param <N> the node type
 */
@Slf4j
public abstract class AbstractDoubleUnMergeAlgorithm<P
        extends Planable<P, N, ?>, N extends Nodeable<N>> extends BaseAlgorithm {

    /**
     * The zone {@link Nodeable#getZone()} reports by default, i.e. "no zone".
     */
    private static final String DEFAULT_ZONE = "NoZone";
    /**
     * Assigns the resources of every candidate plan set; an un-merge whose plans cannot all be assigned is rejected.
     */
    protected final TrackableAssignment<P, ?> trackableAssignment;
    /**
     * Improves the plans touched by an un-merge before it is judged.
     */
    protected final LocalSearchAlgorithm<P> localSearchAlgorithm;
    /**
     * The zone policy of the run; under {@link OptimizationType#NO_RESTRICTION} nothing is un-merged.
     */
    protected final OptimizationType optimizationType;

    /**
     * Creates an un-merge for zone-restricted planning ({@link OptimizationType#LOCATION_ZONE}).
     *
     * @param trackableAssignment  assigns the resources of every candidate plan set
     * @param localSearchAlgorithm improves the touched plans; must not modify its argument
     */
    public AbstractDoubleUnMergeAlgorithm(TrackableAssignment<P, ?> trackableAssignment,
            LocalSearchAlgorithm<P> localSearchAlgorithm) {
        this(trackableAssignment, localSearchAlgorithm, OptimizationType.LOCATION_ZONE);
    }

    /**
     * Creates an un-merge for the given zone policy.
     *
     * @param trackableAssignment  assigns the resources of every candidate plan set
     * @param localSearchAlgorithm improves the touched plans; must not modify its argument
     * @param optimizationType     the zone policy of the run; under {@link OptimizationType#NO_RESTRICTION} zones do
     *                             not restrict anything, so no plan is ever un-merged
     */
    public AbstractDoubleUnMergeAlgorithm(TrackableAssignment<P, ?> trackableAssignment,
            LocalSearchAlgorithm<P> localSearchAlgorithm,
            OptimizationType optimizationType) {
        this.trackableAssignment = trackableAssignment;
        this.localSearchAlgorithm = localSearchAlgorithm;
        this.optimizationType = optimizationType;
    }

    /**
     * Scans every unordered plan pair in list order, applying the first accepted un-merge and restarting from the first
     * pair, until a full scan changes nothing or the algorithm is interrupted. Plans rejected by
     * {@link #supports(Planable)} are skipped.
     *
     * @param plans the plans to separate; a mutable list owned by the caller, whose contents are replaced by the
     *              changed copies (the plan objects themselves are not modified)
     * @return {@code plans}
     * @throws CancelException if the search was cancelled
     */
    public List<P> apply(List<P> plans) {
        for (int i = 0; i < plans.size(); i++) {
            if (!this.supports(plans.get(i))) {
                continue;
            }
            for (int j = i + 1; j < plans.size(); j++) {
                checkCancel();
                if (isInterrupted()) {
                    return plans;
                }
                if (i == j) {
                    continue;
                }
                if (!this.supports(plans.get(j))) {
                    continue;
                }
                boolean done = apply(plans, plans.get(i), plans.get(j));
                if (done) {
                    i = -1;
                    break;
                }
            }
        }
        return plans;
    }

    /**
     * Tries to un-merge the pair in both orientations: {@code unMerge(plans, firstPlan, secondPlan)}, then, if that
     * was not accepted, {@code unMerge(plans, secondPlan, firstPlan)}.
     *
     * @param plans      the plans being separated; its contents are replaced when an un-merge is accepted
     * @param firstPlan  an element of {@code plans}
     * @param secondPlan another element of {@code plans}
     * @return {@code true} if an un-merge was accepted and {@code plans} changed
     * @throws CancelException if the local search was cancelled
     */
    protected boolean apply(List<P> plans, P firstPlan, P secondPlan) {
        if (firstPlan.equals(secondPlan)) {
            return false;
        }
        if (!this.supports(firstPlan) || !this.supports(secondPlan)) {
            return false;
        }

        if (unMerge(plans, firstPlan, secondPlan)) {
            return true;
        }
        return unMerge(plans, secondPlan, firstPlan);
    }

    /**
     * Swaps the customers of the two plans so that each keeps one zone (see the class description), on copies of the
     * whole list, and commits the result by replacing the contents of {@code plans} when the resources can still be
     * assigned and {@link #isRouteFeasible} accepts every changed route. Nothing is changed when
     * {@link #supports(Planable, Planable)} rejects the pair, the assignment fails or the gate refuses.
     *
     * @param plans      the plans being separated
     * @param firstPlan  the element of {@code plans} that keeps the zone sorting second
     * @param secondPlan the element of {@code plans} that keeps the zone sorting first
     * @return {@code true} if the un-merge was accepted and {@code plans} changed
     * @throws CancelException if the local search was cancelled
     */
    protected boolean unMerge(List<P> plans, P firstPlan, P secondPlan) {
        if (supports(firstPlan, secondPlan)) {
            List<P> tempPlans = plans.stream().map(Planable::copy).collect(Collectors.toList());
            P tempFirstPlan = tempPlans.get(plans.indexOf(firstPlan));
            P tempSecondPlan = tempPlans.get(plans.indexOf(secondPlan));

            // Sorted so the orientation of the swap does not depend on hash iteration order.
            List<String> zones = firstPlan.getCustomers().stream().map(Nodeable::getZone).distinct().sorted().toList();
            String firstZone = zones.getFirst();
            String secondZone = zones.get(1);

            List<N> firstNodes = tempFirstPlan.getCustomers().stream().filter(n -> n.getZone().equals(firstZone))
                    .toList();
            List<N> secondNodes = tempSecondPlan.getCustomers().stream().filter(n -> n.getZone().equals(secondZone))
                    .toList();
            tempFirstPlan.getNodes().removeAll(firstNodes);
            tempSecondPlan.getNodes().removeAll(secondNodes);

            N firstPlanDestination = tempFirstPlan.getDestination();
            if (firstPlanDestination != null) {
                tempFirstPlan.getNodes().remove(firstPlanDestination);
                tempFirstPlan.getNodes().addAll(secondNodes);
                tempFirstPlan.getNodes().add(firstPlanDestination);
            } else {
                tempFirstPlan.getNodes().addAll(secondNodes);
            }

            N secondPlanDestination = tempSecondPlan.getDestination();
            if (secondPlanDestination != null) {
                tempSecondPlan.getNodes().remove(secondPlanDestination);
                tempSecondPlan.getNodes().addAll(firstNodes);
                tempSecondPlan.getNodes().add(secondPlanDestination);
            } else {
                tempSecondPlan.getNodes().addAll(firstNodes);
            }

            tempPlans.set(plans.indexOf(firstPlan), localSearchAlgorithm.apply(tempFirstPlan));
            tempPlans.set(plans.indexOf(secondPlan), localSearchAlgorithm.apply(tempSecondPlan));

            if (trackableAssignment.assign(tempPlans)
                    && areChangedRoutesFeasible(plans, tempPlans, -1, this::isRouteFeasible)) {
                plans.clear();
                plans.addAll(tempPlans);
                if (log.isDebugEnabled()) {
                    log.debug(getMessage(firstPlan, secondPlan));
                }
                return true;
            }
        }
        return false;
    }

    /**
     * The route feasibility gate: whether {@code plan}, a route an un-merge created or changed, may be accepted. Asked
     * for every route of the candidate whose stops or resource differ from before the move (both swapping routes, and
     * any route the resource re-assignment moved to another unit), after the local search ran on the touched routes and
     * only once the candidate has been assigned; a refusal rejects the candidate like a refused assignment. Never asked
     * for an unchanged route, so a route that was infeasible on input stays as it is unless a move turns it into a
     * route the gate accepts.
     *
     * <p>The default accepts every route, the behaviour of versions before 3.2.0, which leaves every rule a swapped
     * route must obey to the {@code assign} hook of the {@link TrackableAssignment}. Override it, typically with
     * {@code return checker.getResult(plan).isFeasible();}, to enforce a rule the assignment does not capture (see
     * {@link com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker}). It must not modify {@code plan}.
     *
     * @param plan a route of the candidate, a copy owned by the move
     * @return {@code true} to accept the route, {@code false} to reject the candidate
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return true;
    }

    /**
     * Whether {@code plan} may take part in an un-merge at all. The default implementation returns {@code true}.
     *
     * @param plan an element of the list being separated
     * @return {@code true} if {@code plan} may be un-merged
     */
    protected boolean supports(P plan) {
        return true;
    }

    /**
     * Whether both plans serve exactly the same two real zones; never under {@link OptimizationType#NO_RESTRICTION},
     * and never when a customer of {@code firstPlan} has no zone or the default {@code "NoZone"}.
     *
     * @param firstPlan  one plan of the pair
     * @param secondPlan the other plan of the pair
     * @return {@code true} if the un-merge may be built and tried
     */
    protected boolean supports(P firstPlan, P secondPlan) {
        if (optimizationType == OptimizationType.NO_RESTRICTION) {
            return false;
        }
        Set<String> firstZones = zones(firstPlan);
        Set<String> secondZones = zones(secondPlan);
        if (firstZones.contains(null) || firstZones.contains(DEFAULT_ZONE)) {
            return false;
        }
        return firstZones.size() == 2 && secondZones.size() == 2 && isEqualCollection(firstZones, secondZones);
    }

    private Set<String> zones(P plan) {
        Set<String> zones = new HashSet<>();
        plan.getCustomers().forEach(customer -> zones.add(customer.getZone()));
        return zones;
    }

    /**
     * The message logged at DEBUG level for an accepted un-merge; only called when DEBUG is enabled. The default
     * implementation returns {@code "DoubleUnMerge plans"}.
     *
     * @param firstPlan  the first plan of the accepted orientation (the original element)
     * @param secondPlan the second plan of the accepted orientation (the original element)
     * @return the log message
     */
    protected String getMessage(P firstPlan, P secondPlan) {
        return "DoubleUnMerge plans";
    }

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

}
