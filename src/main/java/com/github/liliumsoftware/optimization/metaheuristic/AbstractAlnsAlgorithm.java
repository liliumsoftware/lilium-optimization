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

package com.github.liliumsoftware.optimization.metaheuristic;

import com.github.liliumsoftware.optimization.BaseAlgorithm;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.CostCalculation;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.split.ZoneGroups;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.function.LongPredicate;
import java.util.random.RandomGenerator;

/**
 * Adaptive large neighbourhood search (ALNS, Ropke and Pisinger 2006) with simulated-annealing acceptance: an
 * <em>improvement</em> metaheuristic that takes a complete plan set (for example from Clarke-Wright) and returns the
 * best plan set it finds, never more expensive than the input and serving exactly the same customers.
 *
 * <p><strong>Iteration.</strong> Each iteration
 * <ol>
 *   <li>picks a destroy operator ({@link AlnsDestroyOperator}, from {@link AlnsParameters#destroyOperators()}) and a
 *       repair operator (one of the consumer's {@link #repairAlgorithms}) by roulette wheel over their adaptive
 *       weights, and a removal count {@code q} (see {@link AlnsParameters});</li>
 *   <li>removes about {@code q} customers from a copy of the current plan set ({@link #destroy}) and drops the plans
 *       left without customers;</li>
 *   <li>offers one empty plan when {@link #newPlan} supplies one, and re-inserts the removed customers with the repair
 *       operator, whose {@code FeasibilityChecker} and zone rule judge every insertion; the iteration is rejected
 *       unless every removed customer is placed; empty plans are dropped again;</li>
 *   <li>runs the local search, if any, on every changed plan: a plan whose stops (compared by code, in order) differ
 *       from those of the current plan it descends from, or a new plan; a plan rebuilt stop for stop counts as
 *       unchanged and is replaced by a copy of the current one;</li>
 *   <li>assigns the resources of the whole candidate with
 *       {@link TrackableAssignment#assign(List, List) trackableAssignment.assign(otherPlans, candidate)}; the
 *       iteration is rejected if that fails;</li>
 *   <li>applies the acceptance criterion ({@link AlnsAcceptance}) to the candidate's summed cost against the current
 *       solution's; a candidate that would be accepted must then pass {@link #isRouteFeasible} for every route whose
 *       stops or resource differ from the current solution (routes the destroy only shortened included);</li>
 *   <li>scores the two operators, updates the weights at the end of each segment, and cools the temperature.</li>
 * </ol>
 * The best accepted candidate (strictly cheaper than every earlier one) is remembered; the current solution may be
 * worse than it under simulated annealing.
 *
 * <p><strong>Termination.</strong> After {@link AlnsParameters#iterations()} iterations, after
 * {@link AlnsParameters#maxIterationsWithoutImprovement()} consecutive iterations without a new best solution, or at
 * the next iteration once {@link #interrupt()} has been called (the best solution so far is returned; combine with
 * {@code BaseAlgorithmRunner#interrupt(Duration)} for a time budget). {@link #cancel()} aborts with a
 * {@link CancelException}, checked before every iteration and every removal; both signals are forwarded to the repair
 * operators and the local search. A run with {@code 0} iterations, or on plans without a removable customer, returns
 * the list untouched.
 *
 * <p><strong>Mutation.</strong> Like exchange and destroy-repair, {@link #apply(List)} replaces the elements of the
 * list passed in with the best plan set found (when it is cheaper than the input) and returns that list; the plan
 * objects the caller put in it are never modified, because every candidate is built on copies (copy on write for the
 * destroy, insertion copies, and a copy of every unchanged plan before the resource assignment). The plans of the
 * result are never shared with the caller's. {@link #apply(List, int)} returns a new list.
 *
 * <p><strong>Determinism.</strong> One {@link Random} seeded with {@link AlnsParameters#seed()} per run (per zone
 * group under {@link #apply(List, int)}), drawn in a fixed order: per iteration the destroy operator, the repair
 * operator, the acceptance number and the removal count, then the operator's own draws. Ties are broken by plan order,
 * route position and matrix order, never by hash order; the transcendental functions use {@link StrictMath}. The same
 * seed and input therefore give the same result on every JVM, with or without {@link #isCostIndependentOfResources()}
 * (which only skips work). Nothing runs in parallel inside a run.
 *
 * <p><strong>Contracts.</strong> The input plans must carry their current cost ({@link Planable#getCost()}), as for
 * every template; the destroyed copies are re-costed through {@link PathCostCalculation#calculateCost(Planable)}, the
 * inserted ones by the insertion algorithm. The cost may be anything the consumer defines, including plan- or
 * resource-dependent costs: candidates are compared by {@link CostCalculation#totalCost summed cost} after the
 * resource assignment, and {@link AlnsDestroyOperator#WORST} uses edge costs only when the cost calculation declares
 * {@link CostCalculation#isEdgeAdditive()}. The cost matrix must know every customer
 * ({@link AlnsDestroyOperator#RELATED} reads {@link PathCostCalculation#getClosestNodes}).
 *
 * <p><strong>Thread-safety.</strong> No mutable state beyond the signal flags (the generator, weights and
 * temperature are local to a run), so one instance may run on independent lists concurrently;
 * {@link #apply(List, int)} does so for the zone groups, so the collaborators must be thread-safe as well (the
 * library's own are).
 *
 * <p><strong>Algorithm and cost.</strong> A metaheuristic: it gives no optimality guarantee, and its result depends on
 * the seed. An iteration costs one destroy (random, related and route removal O(n) plus O(q·N) matrix-ranking reads for
 * related removal, N the matrix size; worst removal one saving per customer, O(n) with an edge-additive cost and
 * O(Σ L²) plan copying and re-costing otherwise, then O(L²) per removal for the route it touched), one repair (cheapest
 * insertion of {@code q} customers O(q·Σ L²), regret insertion about q/2 times that, see
 * {@link AbstractInsertionAlgorithm}), one copy of every plan, the local search of the changed routes and one resource
 * assignment (see {@link TrackableAssignment}). The repair dominates: with the reference fixtures at 200 customers it
 * took about 80 % of the time, because the insertion copies and re-costs a route for every slot it probes; the search
 * loop itself is negligible.
 *
 * @param <P> the plan type
 * @param <N> the node type
 * @since 3.2.0
 */
@Slf4j
public abstract class AbstractAlnsAlgorithm<P extends Planable<P, N, ?>, N extends Nodeable<N>> extends BaseAlgorithm {

    /**
     * The cost model: re-costs destroyed plans, supplies edge costs to worst removal and the closest-node ranking to
     * related removal.
     */
    protected final PathCostCalculation<P, N, ?> costCalculation;
    /**
     * Assigns the resources of every candidate against the plans of the other zone groups; a candidate it cannot
     * assign is rejected.
     */
    protected final TrackableAssignment<P, ?> trackableAssignment;
    /**
     * Improves every plan a candidate changed, before the resource assignment; {@code null} for none.
     */
    protected final LocalSearchAlgorithm<P> localSearchAlgorithm;
    /**
     * The repair operators the adaptive selection chooses from, in roulette-wheel order; unmodifiable, not empty.
     */
    protected final List<AbstractInsertionAlgorithm<P, N, ?>> repairAlgorithms;
    /**
     * The run configuration.
     */
    protected final AlnsParameters parameters;

    /**
     * Creates the search.
     *
     * @param costCalculation      the cost model, initialized with every node of the plans
     * @param trackableAssignment  the resource assignment every candidate must pass
     * @param localSearchAlgorithm the local search for changed routes, or {@code null} for none
     * @param repairAlgorithms     the repair operators (for example a cheapest and a regret insertion); not empty,
     *                             copied
     * @param parameters           the run configuration
     * @throws NullPointerException     if an argument other than {@code localSearchAlgorithm}, or a repair operator,
     *                                  is {@code null}
     * @throws IllegalArgumentException if {@code repairAlgorithms} is empty
     */
    public AbstractAlnsAlgorithm(PathCostCalculation<P, N, ?> costCalculation,
            TrackableAssignment<P, ?> trackableAssignment, LocalSearchAlgorithm<P> localSearchAlgorithm,
            List<? extends AbstractInsertionAlgorithm<P, N, ?>> repairAlgorithms, AlnsParameters parameters) {
        this.costCalculation = Objects.requireNonNull(costCalculation, "costCalculation");
        this.trackableAssignment = Objects.requireNonNull(trackableAssignment, "trackableAssignment");
        this.localSearchAlgorithm = localSearchAlgorithm;
        this.repairAlgorithms = List.copyOf(repairAlgorithms);
        if (this.repairAlgorithms.isEmpty()) {
            throw new IllegalArgumentException("At least one repair algorithm is required");
        }
        this.parameters = Objects.requireNonNull(parameters, "parameters");
    }

    /**
     * The start temperature at which a candidate {@code control * cost} more expensive than the current solution is
     * accepted with probability one half: {@code control * cost / ln 2}; {@code 0} for a cost that is not positive.
     *
     * @param cost    the cost of the input
     * @param control the fraction {@code w}
     * @return the start temperature
     */
    static double startTemperature(long cost, double control) {
        return cost > 0 ? control * cost / StrictMath.log(2) : 0;
    }

    /**
     * The acceptance test. {@link AlnsAcceptance#IMPROVEMENT}: {@code candidateCost < currentCost}.
     * {@link AlnsAcceptance#SIMULATED_ANNEALING}: a candidate no more expensive is accepted; one {@code delta > 0} more
     * expensive when {@code delta <= -temperature * ln(u)}, that is with probability {@code exp(-delta / temperature)}
     * for {@code u} uniform in {@code (0, 1]}.
     *
     * @param acceptance    the criterion
     * @param candidateCost the candidate's summed cost
     * @param currentCost   the current solution's summed cost
     * @param temperature   the current temperature, not negative
     * @param u             the uniform draw, in {@code (0, 1]}
     * @return whether the candidate is accepted
     * @throws ArithmeticException if the cost difference does not fit a {@code long}
     */
    static boolean accepts(AlnsAcceptance acceptance, long candidateCost, long currentCost, double temperature,
            double u) {
        if (acceptance == AlnsAcceptance.IMPROVEMENT) {
            return candidateCost < currentCost;
        }
        if (candidateCost <= currentCost) {
            return true;
        }
        long delta = Math.subtractExact(candidateCost, currentCost);
        return temperature > 0 && delta <= -temperature * StrictMath.log(u);
    }

    /**
     * The position {@code floor(y^exponent * size)} of a ranking of {@code size} entries, the biased choice of worst
     * and related removal.
     *
     * @param size     the ranking size, at least {@code 1}
     * @param exponent the randomness exponent, at least {@code 1}
     * @param y        the uniform draw, in {@code [0, 1)}
     * @return a position in {@code [0, size)}
     */
    static int rankedPick(int size, double exponent, double y) {
        return Math.min(size - 1, (int) (StrictMath.pow(y, exponent) * size));
    }

    /**
     * Partitions {@code plans} into at most {@code maxSplitCount} independent zone groups (see
     * {@link com.github.liliumsoftware.optimization.split.ZoneSplitAlgorithm}) and improves them through
     * {@link ZoneGroups}: first in parallel, each group limited to the resources its own plans hold, then, for the
     * groups that wanted an idle resource, once more one after the other in input order against the current plans of
     * the other groups. Each group run has its own generator seeded with {@link AlnsParameters#seed()}, so the result
     * does not depend on thread timing; no resource is booked twice.
     *
     * @param plans         the plans to improve; not modified, nor are the plan objects in it
     * @param maxSplitCount the maximum number of zone groups
     * @return a new list holding every group's result, groups in the order of their first plan in {@code plans}
     * @throws CancelException          if the search was cancelled
     * @throws ArithmeticException      if a summed cost does not fit a {@code long}
     * @throws IllegalArgumentException if {@code maxSplitCount < 1}
     */
    public List<P> apply(List<P> plans, int maxSplitCount) {
        return ZoneGroups.apply(costCalculation, trackableAssignment, maxSplitCount, plans, this::apply,
                this::cancel);
    }

    /**
     * Improves the whole list as one group, without zone partitioning and with no plans of other groups to honour.
     *
     * @param plans the plans to improve; a mutable list owned by the caller, whose elements are replaced by the best
     *              plan set found when it is cheaper than the input (the plan objects themselves are not modified)
     * @return {@code plans}
     * @throws CancelException       if the search was cancelled
     * @throws ArithmeticException   if a summed cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a node of the plans
     */
    public List<P> apply(List<P> plans) {
        return apply(new ArrayList<>(), plans);
    }

    /**
     * The search loop described in the class description.
     *
     * @param otherPlans the plans of the other zone groups, whose resources the assignment must leave alone; not
     *                   modified
     * @param plans      the plans to improve; its elements are replaced by the best plan set found when it is cheaper
     *                   than the input
     * @return {@code plans}
     * @throws CancelException       if the search was cancelled
     * @throws ArithmeticException   if a summed cost does not fit a {@code long}
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a node of the plans
     */
    protected List<P> apply(List<P> otherPlans, List<P> plans) {
        if (parameters.iterations() == 0 || removableCount(plans) == 0) {
            return plans;
        }
        final RandomGenerator random = new Random(parameters.seed());
        final AdaptiveWeights destroyWeights = new AdaptiveWeights(parameters.destroyOperators().size(),
                parameters.reactionFactor());
        final AdaptiveWeights repairWeights = new AdaptiveWeights(repairAlgorithms.size(),
                parameters.reactionFactor());
        final List<P> input = new ArrayList<>(plans);
        List<P> current = input;
        long currentCost = CostCalculation.totalCost(current);
        List<P> best = current;
        long bestCost = currentCost;
        double temperature = startTemperature(currentCost, parameters.startTemperatureControl());
        int withoutImprovement = 0;
        for (int iteration = 1; iteration <= parameters.iterations(); iteration++) {
            // an abort takes precedence over a graceful stop
            checkCancel();
            if (isInterrupted() || withoutImprovement >= parameters.maxIterationsWithoutImprovement()) {
                break;
            }
            final int destroyIndex = destroyWeights.select(random);
            final int repairIndex = repairWeights.select(random);
            final double u = 1 - random.nextDouble();
            int[] bounds = parameters.removalBounds(removableCount(current));
            int count = bounds[1] == 0 ? 0 : bounds[0] + random.nextInt(bounds[1] - bounds[0] + 1);

            final long costBefore = currentCost;
            final double temperatureNow = temperature;
            Candidate<P> candidate = count == 0 ? null : candidate(otherPlans, current,
                    parameters.destroyOperators().get(destroyIndex), repairAlgorithms.get(repairIndex), count,
                    random, cost -> accepts(parameters.acceptance(), cost, costBefore, temperatureNow, u));
            double score = 0;
            boolean newBest = false;
            if (candidate != null) {
                if (candidate.cost() < bestCost) {
                    score = parameters.newBestScore();
                    best = candidate.plans();
                    bestCost = candidate.cost();
                    newBest = true;
                    log.debug("ALNS iteration {}: new best cost {}", iteration, bestCost);
                } else if (candidate.cost() < currentCost) {
                    score = parameters.betterScore();
                } else {
                    score = parameters.acceptedScore();
                }
                current = candidate.plans();
                currentCost = candidate.cost();
            }
            withoutImprovement = newBest ? 0 : withoutImprovement + 1;
            destroyWeights.record(destroyIndex, score);
            repairWeights.record(repairIndex, score);
            if (iteration % parameters.segmentLength() == 0) {
                destroyWeights.endSegment();
                repairWeights.endSegment();
            }
            temperature *= parameters.coolingRate();
        }
        if (best != input) {
            plans.clear();
            plans.addAll(best);
        }
        return plans;
    }

    /**
     * Builds, judges and gates one candidate, as in steps 2 to 6 of the class description.
     *
     * @return the accepted candidate, or {@code null} when it is rejected
     */
    private Candidate<P> candidate(List<P> otherPlans, List<P> current, AlnsDestroyOperator operator,
            AbstractInsertionAlgorithm<P, N, ?> repair, int count, RandomGenerator random, LongPredicate acceptable) {
        List<P> plans = new ArrayList<>(current);
        List<N> removed = destroy(operator, plans, count, random);
        if (removed.isEmpty()) {
            return null;
        }
        // The destroy and the insertion replace elements in place, so position i of `plans` keeps descending from
        // position i of `sources` (null for the offered new plan) as long as both lists drop their elements in step.
        List<P> sources = new ArrayList<>(current);
        dropEmpty(plans, sources);
        P extra = newPlan(plans);
        if (extra != null) {
            if (extra.getCustomerCount() != 0) {
                throw new IllegalStateException("newPlan must return a plan without customers: " + extra.getCode());
            }
            plans.add(extra);
            sources.add(null);
        }
        List<N> inserted = plans.isEmpty() ? List.of() : repair.insert(plans, removed);
        dropEmpty(plans, sources);
        if (inserted.size() != removed.size()) {
            return null;
        }

        boolean[] changed = new boolean[plans.size()];
        List<Object> resources = new ArrayList<>(plans.size());
        for (int i = 0; i < plans.size(); i++) {
            P source = sources.get(i);
            if (source != null && sameStops(source, plans.get(i))) {
                // Unchanged, or rebuilt stop for stop: a copy of the current route, because the resource assignment
                // mutates the plan objects it is given and the current solution's must stay intact.
                resources.add(source.getTrackable());
                plans.set(i, source.copy());
            } else {
                changed[i] = true;
                resources.add(null);
                if (localSearchAlgorithm != null) {
                    plans.set(i, localSearchAlgorithm.apply(plans.get(i)));
                }
            }
        }
        if (isCostIndependentOfResources() && !acceptable.test(CostCalculation.totalCost(plans))) {
            return null;
        }
        if (!trackableAssignment.assign(otherPlans, plans)) {
            return null;
        }
        long cost = CostCalculation.totalCost(plans);
        if (!acceptable.test(cost)) {
            return null;
        }
        for (int i = 0; i < plans.size(); i++) {
            P plan = plans.get(i);
            if ((changed[i] || !Objects.equals(plan.getTrackable(), resources.get(i))) && !isRouteFeasible(plan)) {
                return null;
            }
        }
        return new Candidate<>(plans, cost);
    }

    /**
     * Removes the plans without customers from {@code plans} and the elements at the same positions from
     * {@code sources}.
     */
    private void dropEmpty(List<P> plans, List<P> sources) {
        for (int i = plans.size() - 1; i >= 0; i--) {
            if (plans.get(i).getCustomerCount() == 0) {
                plans.remove(i);
                sources.remove(i);
            }
        }
    }

    /**
     * Whether the two plans visit the same stops in the same order, compared by code.
     */
    private boolean sameStops(P first, P second) {
        List<N> a = first.getNodes();
        List<N> b = second.getNodes();
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).getCode().equals(b.get(i).getCode())) {
                return false;
            }
        }
        return true;
    }

    private int removableCount(List<P> plans) {
        int count = 0;
        for (P plan : plans) {
            for (int position = 0; position < plan.getNodes().size(); position++) {
                if (supports(plan, position)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * The destroy step: removes about {@code count} customers from {@code plans} with the built-in {@code operator}
     * (see {@link AlnsDestroyOperator}), drawing from {@code random}. An element that loses a stop is replaced by a
     * {@linkplain Planable#copy() copy} without it, which is then re-costed through {@link
     * PathCostCalculation#calculateCost(Planable)}; no plan object is modified. Plans left without customers stay in
     * the list (the caller drops them). Only stops admitted by {@link #supports(Planable, int)} are removed. Override
     * to change or extend an operator; an override must keep to the same copy-on-write rule, replace elements in place
     * (never add, remove or reorder them: the search tells changed routes from unchanged ones by position) and return
     * every stop it removed.
     *
     * @param operator the destroy operator
     * @param plans    a list owned by the search holding the current plans; elements are replaced in place
     * @param count    the number of customers to remove, at least {@code 1}; fewer are removed when fewer are
     *                 removable, more by {@link AlnsDestroyOperator#ROUTE}
     * @param random   the run's generator
     * @return the removed stops (the instances taken out of the copies), in removal order
     * @throws CancelException       if the search was cancelled
     * @throws IllegalStateException if the cost matrix is uninitialized or lacks a node of the plans
     */
    protected List<N> destroy(AlnsDestroyOperator operator, List<P> plans, int count, RandomGenerator random) {
        Removal removal = new Removal(plans);
        Removal done = switch (operator) {
            case RANDOM -> randomRemoval(removal, count, random);
            case WORST -> worstRemoval(removal, count, random);
            case RELATED -> relatedRemoval(removal, count, random);
            case ROUTE -> routeRemoval(removal, count, random);
        };
        done.refreshAll();
        return done.removed;
    }

    private Removal randomRemoval(Removal removal, int count, RandomGenerator random) {
        List<Stop> stops = removal.removableStops();
        for (int k = 0; k < count && k < stops.size(); k++) {
            checkCancel();
            Collections.swap(stops, k, k + random.nextInt(stops.size() - k));
            removal.remove(stops.get(k).plan(), stops.get(k).code());
        }
        return removal;
    }

    private Removal worstRemoval(Removal removal, int count, RandomGenerator random) {
        List<List<Saving>> savings = new ArrayList<>(removal.plans.size());
        for (int i = 0; i < removal.plans.size(); i++) {
            checkCancel();
            savings.add(savings(removal.plans, i));
        }
        for (int k = 0; k < count; k++) {
            checkCancel();
            List<Saving> ranking = new ArrayList<>();
            savings.forEach(ranking::addAll);
            if (ranking.isEmpty()) {
                return removal;
            }
            // a stable sort: equal savings stay in plan order and route order
            ranking.sort(Comparator.comparingLong(Saving::value).reversed());
            Saving worst = ranking.get(rankedPick(ranking.size(), parameters.worstRemovalRandomness(),
                    random.nextDouble()));
            removal.remove(worst.plan(), worst.position());
            removal.refresh(worst.plan());
            savings.set(worst.plan(), savings(removal.plans, worst.plan()));
        }
        return removal;
    }

    private List<Saving> savings(List<P> plans, int index) {
        P plan = plans.get(index);
        List<Saving> result = new ArrayList<>();
        for (int position = 0; position < plan.getNodes().size(); position++) {
            if (supports(plan, position)) {
                result.add(new Saving(index, position, saving(plan, position)));
            }
        }
        return result;
    }

    /**
     * {@code cost(plan) - cost(plan without the stop at position)}: from the edges when the cost is edge-additive,
     * otherwise by re-costing a copy.
     */
    private long saving(P plan, int position) {
        List<N> nodes = plan.getNodes();
        if (costCalculation.isEdgeAdditive()) {
            N node = nodes.get(position);
            N before = position > 0 ? nodes.get(position - 1) : null;
            N after = position + 1 < nodes.size() ? nodes.get(position + 1) : null;
            long saving = 0;
            if (before != null) {
                saving = Math.addExact(saving, costCalculation.calculateCost(before, node));
            }
            if (after != null) {
                saving = Math.addExact(saving, costCalculation.calculateCost(node, after));
            }
            if (before != null && after != null) {
                saving = Math.subtractExact(saving, costCalculation.calculateCost(before, after));
            }
            return saving;
        }
        P without = plan.copy();
        without.getNodes().remove(position);
        costCalculation.calculateCost(without);
        return Math.subtractExact(plan.getCost(), without.getCost());
    }

    private Removal relatedRemoval(Removal removal, int count, RandomGenerator random) {
        List<Stop> stops = removal.removableStops();
        if (stops.isEmpty()) {
            return removal;
        }
        // code -> plan index of the customers still removable; only looked up, never iterated
        Map<String, Integer> remaining = new HashMap<>();
        stops.forEach(stop -> remaining.put(stop.code(), stop.plan()));
        Stop first = stops.get(random.nextInt(stops.size()));
        remaining.remove(first.code());
        removal.remove(first.plan(), first.code());
        while (removal.removed.size() < count && !remaining.isEmpty()) {
            checkCancel();
            N seed = removal.removed.get(random.nextInt(removal.removed.size()));
            int pick = rankedPick(remaining.size(), parameters.relatedRemovalRandomness(), random.nextDouble());
            String chosen = null;
            for (N node : costCalculation.getClosestNodes(seed.getCode())) {
                if (remaining.containsKey(node.getCode())) {
                    if (pick == 0) {
                        chosen = node.getCode();
                        break;
                    }
                    pick--;
                }
            }
            if (chosen == null) {
                // a removable customer the matrix does not rank: nothing sensible is left to pick
                return removal;
            }
            removal.remove(remaining.remove(chosen), chosen);
        }
        return removal;
    }

    private Removal routeRemoval(Removal removal, int count, RandomGenerator random) {
        List<Integer> routes = new ArrayList<>();
        for (int i = 0; i < removal.plans.size(); i++) {
            if (!removal.removableCodes(i).isEmpty()) {
                routes.add(i);
            }
        }
        while (removal.removed.size() < count && !routes.isEmpty()) {
            checkCancel();
            int index = routes.remove(random.nextInt(routes.size()));
            for (String code : removal.removableCodes(index)) {
                removal.remove(index, code);
            }
        }
        return removal;
    }

    /**
     * Whether the stop at {@code position} of {@code plan} may be removed by a destroy operator. The default
     * implementation admits customers only ({@link Nodeable.Type#CUSTOMER}); override to pin stops to their route.
     *
     * @param plan     a plan of the current solution or a destroyed copy of one
     * @param position a position in {@code plan.getNodes()}
     * @return {@code true} if the stop may be removed and re-inserted
     * @since 3.2.0
     */
    protected boolean supports(P plan, int position) {
        return plan.getNodes().get(position).getType() == Nodeable.Type.CUSTOMER;
    }

    /**
     * An additional empty route the repair may open, offered once per iteration after the destroy: a new plan holding
     * only its depot stops (for example {@code [origin, destination]}), with a code no plan of {@code plans} has. If
     * the repair inserts a customer into it, it becomes a route of the candidate and needs a resource like any other;
     * otherwise it is dropped. The default implementation returns {@code null}: the repair only uses existing routes,
     * so the number of routes never grows.
     *
     * @param plans the candidate's plans after the destroy; not to be modified
     * @return a new plan without customers, or {@code null} for none
     * @since 3.2.0
     */
    protected P newPlan(List<P> plans) {
        return null;
    }

    /**
     * The route feasibility gate: whether {@code plan}, a route of a candidate that would otherwise be accepted (after
     * the acceptance test and the resource assignment), may be accepted. Asked for every route whose stops or resource
     * differ from the current solution, including routes the destroy only shortened; never for unchanged routes. The
     * default implementation returns {@code true}: the inserted routes have already been judged by the repair
     * operator's {@code FeasibilityChecker} and every route by the resource assignment.
     *
     * @param plan a changed route of the candidate, with its resource assigned
     * @return {@code true} if the route may be accepted
     * @since 3.2.0
     */
    protected boolean isRouteFeasible(P plan) {
        return true;
    }

    /**
     * Whether a plan's cost is independent of the resource assigned to it. When {@code true}, a candidate is first
     * judged by its cost before the resource assignment, and one the acceptance test rejects is never assigned, which
     * skips the most expensive step of most rejected iterations; the result is the same, because the acceptance draw is
     * made in either case. The default implementation returns {@code false}.
     *
     * @return {@code true} if the resource assignment never changes a plan's cost
     * @since 3.2.0
     */
    protected boolean isCostIndependentOfResources() {
        return false;
    }

    /**
     * Requests an abort of this search, its repair operators and its local search; see {@link BaseAlgorithm#cancel()}.
     */
    @Override
    public void cancel() {
        repairAlgorithms.forEach(BaseAlgorithm::cancel);
        if (localSearchAlgorithm != null) {
            localSearchAlgorithm.cancel();
        }
        super.cancel();
    }

    /**
     * Requests a graceful stop of this search, its repair operators and its local search; see
     * {@link BaseAlgorithm#interrupt()}. The search returns its best solution at the next iteration.
     */
    @Override
    public void interrupt() {
        repairAlgorithms.forEach(BaseAlgorithm::interrupt);
        if (localSearchAlgorithm != null) {
            localSearchAlgorithm.interrupt();
        }
        super.interrupt();
    }

    /**
     * An accepted candidate and its summed cost.
     */
    private record Candidate<E>(List<E> plans, long cost) {
    }

    /**
     * A removable customer: the index of its plan and its code.
     */
    private record Stop(int plan, String code) {
    }

    /**
     * The cost saved by removing the stop at {@code position} of the plan at index {@code plan}.
     */
    private record Saving(int plan, int position, long value) {
    }

    /**
     * The copy-on-write removal state of one destroy step.
     */
    private final class Removal {

        private final List<P> plans;
        private final boolean[] owned;
        private final boolean[] dirty;
        private final List<N> removed = new ArrayList<>();

        Removal(List<P> plans) {
            this.plans = plans;
            this.owned = new boolean[plans.size()];
            this.dirty = new boolean[plans.size()];
        }

        List<Stop> removableStops() {
            List<Stop> stops = new ArrayList<>();
            for (int i = 0; i < plans.size(); i++) {
                for (String code : removableCodes(i)) {
                    stops.add(new Stop(i, code));
                }
            }
            return stops;
        }

        List<String> removableCodes(int index) {
            P plan = plans.get(index);
            List<String> codes = new ArrayList<>();
            for (int position = 0; position < plan.getNodes().size(); position++) {
                if (supports(plan, position)) {
                    codes.add(plan.getNodes().get(position).getCode());
                }
            }
            return codes;
        }

        void remove(int index, int position) {
            if (!owned[index]) {
                plans.set(index, plans.get(index).copy());
                owned[index] = true;
            }
            removed.add(plans.get(index).getNodes().remove(position));
            dirty[index] = true;
        }

        void remove(int index, String code) {
            List<N> nodes = plans.get(index).getNodes();
            for (int position = 0; position < nodes.size(); position++) {
                if (nodes.get(position).getCode().equals(code)) {
                    remove(index, position);
                    return;
                }
            }
            throw new IllegalStateException("Stop " + code + " is not in plan " + plans.get(index).getCode());
        }

        void refresh(int index) {
            if (dirty[index]) {
                costCalculation.calculateCost(plans.get(index));
                dirty[index] = false;
            }
        }

        void refreshAll() {
            for (int i = 0; i < plans.size(); i++) {
                refresh(i);
            }
        }

    }

}
