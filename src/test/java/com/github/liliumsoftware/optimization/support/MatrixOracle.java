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

package com.github.liliumsoftware.optimization.support;

import com.github.liliumsoftware.optimization.OptimizationType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The independent oracle of the explicit-matrix fixtures: it keeps its own copy of the cost cells and sums them with
 * plain array arithmetic, never through {@code PathCostCalculation}. An expectation computed here therefore cannot be
 * wrong in the same way as the production cost model (a transposed cell, a reversed edge direction, a stale cached
 * cost), which is the weakness of expectations read back from {@code getCost()}.
 *
 * <p>Besides costing a route it offers brute-force optima for tiny instances (every order of a route, every partition
 * of the customers into routes), so heuristics can be compared with the true optimum of at most seven or eight
 * customers.
 */
public final class MatrixOracle {

    private final List<TestNode> nodes;
    private final Map<String, Integer> rows = new HashMap<>();
    private final long[][] costs;

    /**
     * An oracle over {@code costs}, where cell {@code [i][j]} is the cost of the directed edge from the {@code i}-th to
     * the {@code j}-th of {@code nodes}. The cells are copied.
     */
    public MatrixOracle(List<TestNode> nodes, long[][] costs) {
        assertThat(costs.length).as("one row per node").isEqualTo(nodes.size());
        this.nodes = List.copyOf(nodes);
        this.costs = new long[costs.length][];
        for (int i = 0; i < costs.length; i++) {
            assertThat(costs[i].length).as("one column per node in row %d", i).isEqualTo(nodes.size());
            this.costs[i] = costs[i].clone();
            rows.put(nodes.get(i).getCode(), i);
        }
    }

    /**
     * A reproducible random matrix with cells in {@code [1, bound]}: asymmetric unless {@code symmetric}, not metric,
     * and with a non-zero diagonal (which no route ever drives, so it must never show up in a cost).
     */
    public static MatrixOracle random(Random random, List<TestNode> nodes, int bound, boolean symmetric) {
        int n = nodes.size();
        long[][] costs = new long[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                costs[i][j] = symmetric && j < i ? costs[j][i] : 1 + random.nextInt(bound);
            }
        }
        return new MatrixOracle(nodes, costs);
    }

    /**
     * Every ordering of {@code items}.
     */
    public static <E> List<List<E>> permutations(List<E> items) {
        if (items.isEmpty()) {
            return List.of(List.of());
        }
        List<List<E>> result = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            List<E> rest = new ArrayList<>(items);
            E head = rest.remove(i);
            for (List<E> tail : permutations(rest)) {
                List<E> permutation = new ArrayList<>();
                permutation.add(head);
                permutation.addAll(tail);
                result.add(permutation);
            }
        }
        return result;
    }

    /**
     * A production cost calculation over the same nodes and cells, already initialized.
     */
    public ExplicitMatrixCostCalculation calculation() {
        return new ExplicitMatrixCostCalculation(nodes, costs);
    }

    /**
     * Like {@link #calculation()}, declaring the edge-additive capability when {@code edgeAdditive} (truthful: a
     * {@link CachedCostPlan}'s cost is the plain sum of its directed cells), so a test can run an operator on both
     * evaluation paths.
     */
    public ExplicitMatrixCostCalculation calculation(boolean edgeAdditive) {
        ExplicitMatrixCostCalculation calculation = calculation();
        return edgeAdditive ? calculation.declareEdgeAdditive() : calculation;
    }

    /**
     * Like {@link #calculation(boolean)}, under the given zone policy.
     */
    public ExplicitMatrixCostCalculation calculation(boolean edgeAdditive, OptimizationType optimizationType,
            Map<String, List<String>> neighbors) {
        ExplicitMatrixCostCalculation calculation = new ExplicitMatrixCostCalculation(optimizationType, neighbors,
                nodes, costs);
        return edgeAdditive ? calculation.declareEdgeAdditive() : calculation;
    }

    public List<TestNode> nodes() {
        return nodes;
    }

    /**
     * The cell of the directed edge {@code from -> to}.
     */
    public long edge(TestNode from, TestNode to) {
        return costs[rows.get(from.getCode())][rows.get(to.getCode())];
    }

    /**
     * The cost of driving {@code route} in order: the sum of its consecutive directed edges.
     */
    public long cost(List<TestNode> route) {
        long cost = 0;
        for (int i = 0; i + 1 < route.size(); i++) {
            cost += edge(route.get(i), route.get(i + 1));
        }
        return cost;
    }

    public long cost(CachedCostPlan plan) {
        return cost(plan.getNodes());
    }

    public long totalCost(Collection<CachedCostPlan> plans) {
        return plans.stream().mapToLong(this::cost).sum();
    }

    /**
     * Every plan's cached {@code getCost()} is the cost of its current stops: no plan was handed back with a cost that
     * was computed for another stop order.
     */
    public void assertCachedCostsAreTruthful(Collection<CachedCostPlan> plans) {
        for (CachedCostPlan plan : plans) {
            assertThat(plan.getCost()).as("cached cost of plan %s", plan).isEqualTo(cost(plan));
        }
    }

    /**
     * The cost of the cheapest route {@code origin, customers in some order, destination} over all orders;
     * {@code origin} and {@code destination} may each be {@code null} (a route without that stop).
     */
    public long cheapestRoute(TestNode origin, List<TestNode> customers, TestNode destination) {
        long best = Long.MAX_VALUE;
        for (List<TestNode> order : permutations(customers)) {
            best = Math.min(best, cost(route(origin, order, destination)));
        }
        return best;
    }

    /**
     * The cost of the cheapest way to serve all {@code customers} with at most {@code routes} routes of at most
     * {@code capacity} customers each, every route driven in its cheapest order: the optimum of the capacitated
     * routing problem the tests give to Clarke-Wright, found by trying every partition. {@link Long#MAX_VALUE} when
     * the customers do not fit. Meant for at most eight customers.
     */
    public long cheapestPartition(TestNode origin, List<TestNode> customers, TestNode destination, int routes,
            int capacity) {
        int n = customers.size();
        int full = (1 << n) - 1;
        // the cheapest single route through exactly the customers of each subset
        long[] single = new long[full + 1];
        Arrays.fill(single, Long.MAX_VALUE);
        for (int mask = 1; mask <= full; mask++) {
            if (Integer.bitCount(mask) <= capacity) {
                List<TestNode> subset = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    if ((mask & (1 << i)) != 0) {
                        subset.add(customers.get(i));
                    }
                }
                single[mask] = cheapestRoute(origin, subset, destination);
            }
        }
        // best[mask]: the cheapest cover of the subset with the routes used so far
        long[] best = new long[full + 1];
        Arrays.fill(best, Long.MAX_VALUE);
        best[0] = 0;
        for (int used = 0; used < routes; used++) {
            long[] next = best.clone();
            for (int mask = 1; mask <= full; mask++) {
                for (int part = mask; part > 0; part = (part - 1) & mask) {
                    if (single[part] != Long.MAX_VALUE && best[mask ^ part] != Long.MAX_VALUE) {
                        next[mask] = Math.min(next[mask], best[mask ^ part] + single[part]);
                    }
                }
            }
            best = next;
        }
        return best[full];
    }

    private List<TestNode> route(TestNode origin, List<TestNode> customers, TestNode destination) {
        List<TestNode> route = new ArrayList<>();
        if (origin != null) {
            route.add(origin);
        }
        route.addAll(customers);
        if (destination != null) {
            route.add(destination);
        }
        return route;
    }

}
