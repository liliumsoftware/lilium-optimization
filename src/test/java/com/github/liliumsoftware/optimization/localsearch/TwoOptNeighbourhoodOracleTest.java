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

import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.CachedFeasibility;
import com.github.liliumsoftware.optimization.support.CachedOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.CachedTwoOpt;
import com.github.liliumsoftware.optimization.support.ExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.TestNode;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Differential test of both 2-opt variants against an independent oracle, on tiny routes (at most seven customers)
 * over explicit matrices, symmetric and asymmetric, with plans that cache their cost.
 *
 * <p>For every route shape (origin and destination, origin only, destination only) and a random start order the result
 * must be: the same stops with the depots where they were; never more expensive than the input; a plan whose cached
 * cost is the cost of its stops; and a <em>true local optimum of the search's own neighbourhood</em>. The last point is
 * checked by enumerating the documented moves here, from the node list alone, and costing each neighbour with
 * {@link MatrixOracle}: no library code takes part in the expectation. Nothing is claimed about global optimality,
 * which 2-opt does not promise.
 *
 * <p>On an asymmetric matrix a reversal also changes the cost of the reversed stretch itself, so this is where a
 * search that only compared the two edges it cut would accept a worsening move or miss an improving one. The last rows
 * declare {@code isEdgeAdditive()}, so the same oracle also checks the delta evaluation.
 */
@Timeout(10)
class TwoOptNeighbourhoodOracleTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);

    private static List<TestNode> customers(int count) {
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            customers.add(TestNode.customer("C" + i, i, 0));
        }
        return customers;
    }

    private static List<TestNode> join(List<List<TestNode>> parts) {
        List<TestNode> route = new ArrayList<>();
        parts.forEach(route::addAll);
        return route;
    }

    private static List<TestNode> reversed(List<TestNode> stretch) {
        List<TestNode> reversed = new ArrayList<>(stretch);
        Collections.reverse(reversed);
        return reversed;
    }

    /**
     * The neighbourhood of the closed 2-opt: for every customer position {@code i} and every {@code j >= i + 2} up to
     * the end of the route, not counting a trailing destination, the route with {@code [i, j)} reversed.
     */
    private static List<List<TestNode>> reversals(List<TestNode> route) {
        int end = route.getLast().getType() == Nodeable.Type.DESTINATION ? route.size() - 1 : route.size();
        List<List<TestNode>> neighbours = new ArrayList<>();
        for (int i = 0; i < route.size(); i++) {
            for (int j = i + 2; j <= end && route.get(i).getType() == Nodeable.Type.CUSTOMER; j++) {
                neighbours.add(join(List.of(route.subList(0, i), reversed(route.subList(i, j)),
                        route.subList(j, route.size()))));
            }
        }
        return neighbours;
    }

    /**
     * The neighbourhood of the open 2-opt: the reversals, plus for the same {@code (i, j)} the segment {@code [i, j)}
     * moved behind the rest of the route, and moved behind the reversed rest; a destination stays last.
     */
    private static List<List<TestNode>> reversalsAndRelocations(List<TestNode> route) {
        int end = route.getLast().getType() == Nodeable.Type.DESTINATION ? route.size() - 1 : route.size();
        List<TestNode> destination = route.subList(end, route.size());
        List<List<TestNode>> neighbours = new ArrayList<>(reversals(route));
        for (int i = 0; i < route.size(); i++) {
            for (int j = i + 2; j <= end && route.get(i).getType() == Nodeable.Type.CUSTOMER; j++) {
                List<TestNode> head = route.subList(0, i);
                List<TestNode> segment = route.subList(i, j);
                List<TestNode> rest = route.subList(j, end);
                neighbours.add(join(List.of(head, rest, segment, destination)));
                neighbours.add(join(List.of(head, reversed(rest), segment, destination)));
            }
        }
        return neighbours;
    }

    private static void assertImprovedCopyOf(List<TestNode> route, CachedCostPlan result, MatrixOracle oracle) {
        assertThat(result.getNodes()).as("same stops").containsExactlyInAnyOrderElementsOf(route);
        assertThat(result.getNodes().getFirst().getType()).as("first stop of %s", result)
                .isEqualTo(route.getFirst().getType());
        assertThat(result.getNodes().getLast().getType()).as("last stop of %s", result)
                .isEqualTo(route.getLast().getType() == Nodeable.Type.DESTINATION ? Nodeable.Type.DESTINATION
                        : Nodeable.Type.CUSTOMER);
        assertThat(oracle.cost(result)).as("never worse than the input %s", route)
                .isLessThanOrEqualTo(oracle.cost(route));
        assertThat(result.getCost()).as("cached cost of %s", result).isEqualTo(oracle.cost(result));
    }

    @ParameterizedTest
    @CsvSource({"11, true, false", "12, false, false", "13, true, false", "14, false, false", "15, true, true",
            "16, false, true", "17, false, true"})
    void theResultIsATrueLocalOptimumOfTheSearchesOwnNeighbourhood(long seed, boolean symmetric, boolean edgeAdditive) {
        Random random = new Random(seed);
        int improved = 0;
        for (int trial = 0; trial < 60; trial++) {
            List<TestNode> customers = customers(2 + random.nextInt(6));   // 2..7
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            MatrixOracle oracle = MatrixOracle.random(random, nodes, 40, symmetric);
            // with the capability declared the searches cost their candidates by prefix sums (delta evaluation)
            ExplicitMatrixCostCalculation calculation = edgeAdditive ? oracle.calculation().declareEdgeAdditive()
                    : oracle.calculation();
            List<TestNode> order = new ArrayList<>(customers);
            Collections.shuffle(order, random);
            List<TestNode> none = List.of();

            for (List<TestNode> route : List.of(join(List.of(List.of(ORIGIN), order, List.of(DEPOT))),
                    join(List.of(List.of(ORIGIN), order, none)), join(List.of(none, order, List.of(DEPOT))))) {
                CachedCostPlan closedResult = new CachedTwoOpt(calculation, CachedFeasibility.always())
                        .apply(new CachedCostPlan("closed", route));
                assertImprovedCopyOf(route, closedResult, oracle);
                assertThat(reversals(closedResult.getNodes())).as("reversals of %s", closedResult)
                        .allSatisfy(neighbour -> assertThat(oracle.cost(neighbour)).as("%s", neighbour)
                                .isGreaterThanOrEqualTo(oracle.cost(closedResult)));

                CachedCostPlan openResult = new CachedOpenTwoOpt(calculation, CachedFeasibility.always())
                        .apply(new CachedCostPlan("open", route));
                assertImprovedCopyOf(route, openResult, oracle);
                assertThat(reversalsAndRelocations(openResult.getNodes())).as("moves of %s", openResult)
                        .allSatisfy(neighbour -> assertThat(oracle.cost(neighbour)).as("%s", neighbour)
                                .isGreaterThanOrEqualTo(oracle.cost(openResult)));
                improved += oracle.cost(closedResult) < oracle.cost(route) ? 1 : 0;
            }
        }
        // the start orders are random, so most are improvable: a search that returned its input would not get here
        assertThat(improved).as("routes the closed search improved").isGreaterThan(60);
    }

}
