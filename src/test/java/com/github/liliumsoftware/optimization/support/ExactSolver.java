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

import java.util.Arrays;
import java.util.List;

/**
 * The true optimum of a tiny {@link BenchmarkInstance} by exhaustive dynamic programming, for optimality gaps: the
 * cheapest way to serve every customer with routes {@code origin, customers…, destination}, each driven by a distinct
 * vehicle of the fleet whose capacity holds the route's {@linkplain BenchmarkInstance#load load}, costed by the
 * instance's own (possibly asymmetric) edge costs.
 *
 * <p>Two exact steps: the cheapest route through exactly each subset of customers (Held-Karp over subsets and last
 * stop, so every order is covered, O(2^n · n²)), then the cheapest assignment of disjoint subsets to vehicles (a pass
 * per vehicle over every subset and its sub-subsets, O(m · 3^n)). It generalises
 * {@link MatrixOracle#cheapestPartition} to heterogeneous fleets and demand capacities ({@code ExactSolverTest}
 * checks that both agree on homogeneous instances). Meant for at most {@link #MAX_CUSTOMERS} customers.
 */
public final class ExactSolver {

    /**
     * The largest instance accepted.
     */
    public static final int MAX_CUSTOMERS = 10;

    private ExactSolver() {
    }

    /**
     * The optimal total cost of {@code instance}.
     *
     * @param instance the instance, at most {@link #MAX_CUSTOMERS} customers
     * @return the optimum, or {@link Long#MAX_VALUE} when the fleet cannot serve every customer
     */
    public static long optimum(BenchmarkInstance instance) {
        List<TestNode> customers = instance.customers();
        int n = customers.size();
        if (n > MAX_CUSTOMERS) {
            throw new IllegalArgumentException("At most " + MAX_CUSTOMERS + " customers, got " + n);
        }
        int full = (1 << n) - 1;
        final long[] route = cheapestRoutes(instance, customers);
        long[] load = new long[full + 1];
        for (int mask = 1; mask <= full; mask++) {
            int lowest = Integer.numberOfTrailingZeros(mask);
            load[mask] = load[mask & (mask - 1)] + instance.load(customers.get(lowest));
        }
        long[] best = new long[full + 1];
        Arrays.fill(best, Long.MAX_VALUE);
        best[0] = 0;
        for (TestTrackable unit : instance.fleet()) {
            long[] next = best.clone();
            for (int mask = 1; mask <= full; mask++) {
                for (int part = mask; part > 0; part = (part - 1) & mask) {
                    long rest = best[mask ^ part];
                    if (rest != Long.MAX_VALUE && load[part] <= unit.getCapacity()) {
                        next[mask] = Math.min(next[mask], rest + route[part]);
                    }
                }
            }
            best = next;
        }
        return best[full];
    }

    /**
     * The cost of the cheapest route through exactly the customers of each subset (index = bit mask).
     */
    private static long[] cheapestRoutes(BenchmarkInstance instance, List<TestNode> customers) {
        int n = customers.size();
        int full = (1 << n) - 1;
        // path[mask][last]: cheapest path from the origin through exactly mask, ending at customer last
        long[][] path = new long[full + 1][n];
        for (long[] row : path) {
            Arrays.fill(row, Long.MAX_VALUE);
        }
        for (int i = 0; i < n; i++) {
            path[1 << i][i] = instance.edgeCost(instance.origin(), customers.get(i));
        }
        for (int mask = 1; mask <= full; mask++) {
            for (int last = 0; last < n; last++) {
                long cost = path[mask][last];
                if (cost == Long.MAX_VALUE) {
                    continue;
                }
                for (int next = 0; next < n; next++) {
                    if ((mask & (1 << next)) == 0) {
                        int extended = mask | (1 << next);
                        path[extended][next] = Math.min(path[extended][next],
                                cost + instance.edgeCost(customers.get(last), customers.get(next)));
                    }
                }
            }
        }
        long[] route = new long[full + 1];
        for (int mask = 1; mask <= full; mask++) {
            long best = Long.MAX_VALUE;
            for (int last = 0; last < n; last++) {
                if (path[mask][last] != Long.MAX_VALUE) {
                    best = Math.min(best, path[mask][last]
                            + instance.edgeCost(customers.get(last), instance.destination()));
                }
            }
            route[mask] = best;
        }
        return route;
    }

}
