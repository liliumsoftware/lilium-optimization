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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.ObjectError;

import java.util.ArrayList;
import java.util.List;

/**
 * Judges whether a single plan is feasible (capacity, time windows, whatever the domain enforces). The 2-opt and Or-opt
 * local searches consult it for the moves they try, the insertion algorithm for every slot it would use, and 2-opt*
 * for the two routes of every tail exchange it would accept; every other route-changing algorithm reaches it through
 * its route feasibility gate (below). {@link #getErrors(List)} turns
 * infeasible plans into user-facing {@link ObjectError}s after the fact.
 *
 * <p><strong>The route feasibility gate.</strong> Every route-changing template has a hook {@code protected boolean
 * isRouteFeasible(P plan)} (since 3.2.0), the single question "may this route be accepted?". It is asked for every
 * route a move creates or changes (new stops, or a different resource, since feasibility may depend on the resource),
 * only for a candidate that would otherwise be accepted (after the template's cost comparison and resource assignment),
 * and never for an unchanged route; a refusal rejects the candidate and the search goes on as after a refused resource
 * assignment. Templates that hold a checker (2-opt, open 2-opt, Or-opt, 2-opt*, insertion) answer it with this checker;
 * all others accept every route by default, the behaviour of versions before 3.2.0, and enforce a rule only when the
 * consumer overrides the hook, typically with {@code return checker.getResult(plan).isFeasible();}.
 *
 * <table class="striped">
 *   <caption>Where the gate of the templates without a checker of their own is asked</caption>
 *   <thead>
 *     <tr><th scope="col">Template</th><th scope="col">Routes put to the gate</th>
 *         <th scope="col">On refusal</th></tr>
 *   </thead>
 *   <tbody>
 *     <tr><th scope="row">Clarke-Wright (and partial)</th>
 *         <td>the merged route of a merge the assignment accepted, and every route whose resource that re-assignment
 *             changed; each leftover route of the final assignment pass, with its new resource; the plan a partial
 *             hand-over moved to a free unit</td>
 *         <td>merge refused (retried like a refused assignment); leftover route dropped, its customers unplanned;
 *             hand-over discarded</td></tr>
 *     <tr><th scope="row">Exchange / relocate ({@code SIMPLE}, {@code TWO_OPT}, {@code INSERTION})</th>
 *         <td>both touched routes (the donor of an {@code INSERTION} move included) and every route the re-assignment
 *             moved; {@code SIMPLE} is judged before its follow-up local search, {@code TWO_OPT} after the local
 *             search that precedes judgement</td>
 *         <td>candidate rejected</td></tr>
 *     <tr><th scope="row">Merge, single and double un-merge</th>
 *         <td>every route the move changed (after the local search of the touched routes) and every route the
 *             re-assignment moved</td>
 *         <td>candidate rejected</td></tr>
 *     <tr><th scope="row">Destroy-repair</th>
 *         <td>the route that lost the chain (unless emptied), every route the repair extended, every route the
 *             re-assignment moved</td>
 *         <td>candidate rejected</td></tr>
 *     <tr><th scope="row">Node and capacity balance</th>
 *         <td>receiver, donor and every route the re-assignment moved, for the cheapest admissible transfer; on a
 *             refusal the next cheapest</td>
 *         <td>transfer skipped</td></tr>
 *     <tr><th scope="row">K-medoids</th>
 *         <td>every seed plan with the unit it obtained; the enlarged plan and every route the re-assignment
 *             moved</td>
 *         <td>seed skipped (its medoid becomes a customer); insertion discarded</td></tr>
 *     <tr><th scope="row">ALNS</th>
 *         <td>every route of an accepted candidate whose stops or resource differ from the current solution, routes
 *             the destroy step only shortened included; inserted routes were judged by the insertion's checker
 *             first</td>
 *         <td>candidate rejected (counts as a rejected iteration)</td></tr>
 *   </tbody>
 * </table>
 *
 * <p><strong>What a wired gate guarantees.</strong> Once the hook delegates to a checker, every route an algorithm
 * returns either was accepted by the gate when its move was accepted, or is a route of the algorithm's input
 * unchanged (same stops in the same order, same resource): no move can create a new violation. A route that was
 * already infeasible on input either leaves the algorithm exactly as it came in or is replaced by routes the gate
 * accepted; a move that would leave it changed but still infeasible, even one that only re-assigns its resource, is
 * refused, so the number of infeasible routes never grows. Two hand-offs remain outside the gate: routes the nested
 * local search changes are that local search's responsibility (give it the same checker), and Clarke-Wright's
 * previous plans without customers may be given a free unit without being put to the gate. Without an override, a
 * rule that a spliced route must obey has to be enforced by the {@code assign} hooks of the
 * {@code TrackableAssignment} instead, as before 3.2.0.
 *
 * <p><strong>Hot path.</strong> {@link #getResult} runs inside the search loops, so it must be cheap. It must also be
 * free of side effects: the library only asks about candidates that could be accepted (2-opt and insertion check
 * feasibility only for a candidate whose cost beats the best found so far, the route gate only for a candidate that
 * passed the cost comparison and the assignment), so how often, and for which candidates, it is called is an
 * implementation detail. Implementations must be thread-safe, because the Clarke-Wright λ/β sweep and the zone groups
 * run local searches and gates in parallel.
 *
 * @param <P> the plan type
 */
public interface FeasibilityChecker<P extends Planable<P, ?, ?>> {

    /**
     * Judges {@code plan}. Must not modify the plan or depend on being called for any particular candidate (see the
     * class description).
     *
     * @param plan the candidate plan, typically a modified copy
     * @return the outcome, never {@code null}; return {@link FeasibilityResult#FEASIBLE} for a feasible plan to avoid
     *         an allocation
     */
    FeasibilityResult getResult(P plan);

    /**
     * Resolves a {@link FeasibilityResult#getCause() cause key} and its parameters to a user-facing message.
     *
     * @param key    the message key of the violated constraint
     * @param params the message parameters
     * @return the resolved message
     */
    String getMessage(String key, Object... params);

    /**
     * One {@link ObjectError} per infeasible plan, in list order, carrying the {@link #getMessage resolved message}
     * of the result's cause and bound to the assigned resource's code, or to the plan's own code when the plan has no
     * resource yet. Calls {@link #getResult} once per plan.
     *
     * @param plans the plans to check; not modified
     * @return a new mutable list, empty when every plan is feasible
     */
    default List<ObjectError> getErrors(List<P> plans) {
        List<ObjectError> errors = new ArrayList<>();
        for (P plan : plans) {
            FeasibilityResult result = getResult(plan);
            if (!result.isFeasible()) {
                // An unassigned plan is legitimate before assignment; bind the error to the plan itself then.
                String objectName = plan.getTrackable() != null ? plan.getTrackable().getCode() : plan.getCode();
                errors.add(new ObjectError(getMessage(result.getCause(), result.getParams()), objectName));
            }
        }
        return errors;
    }

}
