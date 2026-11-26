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

/**
 * The destroy operators built into {@link AbstractAlnsAlgorithm}. Each removes about {@code q} customers from a copy of
 * the current plan set (the count is drawn per iteration from the bounds in {@link AlnsParameters}); the repair
 * operator then re-inserts them. Only stops that the algorithm's {@code supports(plan, position)} hook admits are ever
 * removed (customers, by default). Every random choice is drawn from the run's seeded generator, and ties are broken
 * by plan order and route position, so an operator is deterministic for a given seed and input.
 *
 * <p>The operators follow Ropke and Pisinger (2006), with the relatedness measure reduced to what the library knows
 * about every consumer: the cost matrix.
 *
 * @since 3.2.0
 */
public enum AlnsDestroyOperator {

    /**
     * Random removal: {@code q} customers drawn uniformly without replacement. Diversifies the search.
     */
    RANDOM,
    /**
     * Worst removal: {@code q} times, the remaining customers are ranked by the cost saved when each alone is taken out
     * of its route ({@code cost(route) - cost(route without it)}, largest first) and the one at position
     * {@code floor(y^p * size)} of the ranking is removed, {@code y} uniform in {@code [0, 1)} and {@code p} the
     * {@link AlnsParameters#worstRemovalRandomness() worst-removal randomness}. The saving is computed from the three
     * edges involved when the cost calculation declares itself
     * {@link com.github.liliumsoftware.optimization.calculation.CostCalculation#isEdgeAdditive() edge-additive}, and
     * otherwise by re-costing a copy of the route without the customer; both give the same value for an edge-additive
     * cost. Only the route a removal touched is re-evaluated.
     */
    WORST,
    /**
     * Related (Shaw) removal: a random customer is removed first; then, until {@code q} are removed, a random already
     * removed customer {@code r} is drawn and the remaining customers are ranked by the cost of the edge from {@code r}
     * to them ({@link com.github.liliumsoftware.optimization.calculation.PathCostCalculation#getClosestNodes
     * getClosestNodes(r)}, cheapest first, ties in matrix order), and the one at position {@code floor(y^p * size)} is
     * removed, {@code p} being the {@link AlnsParameters#relatedRemovalRandomness() related-removal randomness}.
     * Removes groups of customers close to each other, which a repair can redistribute between neighbouring routes.
     */
    RELATED,
    /**
     * Route removal: whole routes drawn uniformly, every removable customer of each, until at least {@code q}
     * customers are removed (so possibly more than {@code q}). Lets the repair dissolve a route.
     */
    ROUTE

}
