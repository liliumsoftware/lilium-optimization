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

import com.github.liliumsoftware.optimization.domain.Nodeable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/**
 * Brute-force enumeration of the 2-opt* (tail exchange) neighbourhood, written from the textbook definition and
 * independent of the template under test: routes are plain node lists, every neighbour is built here and costed by a
 * caller-supplied oracle ({@link PlanInvariants#referenceCost} or {@link MatrixOracle#cost(List)}), never through the
 * library's cost model or move code.
 *
 * <p>For two routes {@code A = (oA) a1..ap (dA)} and {@code B = (oB) b1..bq (dB)} and cuts {@code 0 <= i <= p},
 * {@code 0 <= j <= q} other than {@code (p, q)}, the neighbour is {@code A' = (oA) a1..ai b(j+1)..bq (dA)} and
 * {@code B' = (oB) b1..bj a(i+1)..ap (dB)}; a route left without customers is dropped and costs nothing.
 */
public final class TailExchangeOracle {

    private TailExchangeOracle() {
    }

    /**
     * Whether cut {@code (i, j)} between the routes at {@code first} and {@code second} may be tried at all (the
     * candidate-list restriction); {@code (first, second, i, j) -> true} for the full neighbourhood.
     */
    @FunctionalInterface
    public interface CutFilter {
        boolean admits(int first, int second, int i, int j);
    }

    /**
     * The first improving neighbour in (pair, i, j) order, described, or {@code null} when {@code routes} is a local
     * optimum of the neighbourhood restricted by the predicates.
     *
     * @param routes   the routes as node lists
     * @param cost     the independent cost of a node list
     * @param feasible whether a new route (with at least one customer) may exist: capacity, feasibility rules
     * @param admits   whether the route at an index may receive a stop (the zone rule)
     * @param filter   the candidate-list restriction
     */
    public static String improvingMove(List<List<TestNode>> routes, ToLongFunction<List<TestNode>> cost,
            Predicate<List<TestNode>> feasible, BiPredicate<Integer, TestNode> admits, CutFilter filter) {
        long total = 0;
        for (List<TestNode> route : routes) {
            total += cost.applyAsLong(route);
        }
        for (int x = 0; x < routes.size(); x++) {
            for (int y = x + 1; y < routes.size(); y++) {
                List<TestNode> a = routes.get(x);
                List<TestNode> b = routes.get(y);
                List<TestNode> ca = customers(a);
                List<TestNode> cb = customers(b);
                for (int i = 0; i <= ca.size(); i++) {
                    for (int j = 0; j <= cb.size(); j++) {
                        if (i == ca.size() && j == cb.size() || !filter.admits(x, y, i, j)) {
                            continue;
                        }
                        List<TestNode> tailA = ca.subList(i, ca.size());
                        List<TestNode> tailB = cb.subList(j, cb.size());
                        int finalX = x;
                        int finalY = y;
                        if (!tailB.stream().allMatch(stop -> admits.test(finalX, stop))
                                || !tailA.stream().allMatch(stop -> admits.test(finalY, stop))) {
                            continue;
                        }
                        List<TestNode> newA = route(a, ca.subList(0, i), tailB);
                        List<TestNode> newB = route(b, cb.subList(0, j), tailA);
                        long after = total - cost.applyAsLong(a) - cost.applyAsLong(b) + costOrZero(newA, cost)
                                + costOrZero(newB, cost);
                        if (after < total && ok(newA, feasible) && ok(newB, feasible)) {
                            return "cut (" + i + ", " + j + ") of " + a + " and " + b + " gives " + newA + " and "
                                    + newB + ", lowering " + total + " to " + after;
                        }
                    }
                }
            }
        }
        return null;
    }

    public static List<TestNode> customers(List<TestNode> route) {
        return route.stream().filter(node -> node.getType() == Nodeable.Type.CUSTOMER).toList();
    }

    private static boolean ok(List<TestNode> route, Predicate<List<TestNode>> feasible) {
        return customers(route).isEmpty() || feasible.test(route);
    }

    private static long costOrZero(List<TestNode> route, ToLongFunction<List<TestNode>> cost) {
        return customers(route).isEmpty() ? 0 : cost.applyAsLong(route);
    }

    /**
     * The route's own leading origin, then {@code head} and {@code tail}, then its own trailing destination.
     */
    private static List<TestNode> route(List<TestNode> own, List<TestNode> head, List<TestNode> tail) {
        List<TestNode> route = new ArrayList<>();
        if (!own.isEmpty() && own.getFirst().getType() == Nodeable.Type.ORIGIN) {
            route.add(own.getFirst());
        }
        route.addAll(head);
        route.addAll(tail);
        if (!own.isEmpty() && own.getLast().getType() == Nodeable.Type.DESTINATION) {
            route.add(own.getLast());
        }
        return route;
    }

}
