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
import com.github.liliumsoftware.optimization.support.CachedOrOpt;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.SwitchableExplicitMatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestNode;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Differential test of the Or-opt template against an independent oracle, on tiny routes (at most seven customers)
 * over explicit matrices, symmetric and asymmetric, with plans that cache their cost, for every route shape (origin and
 * destination, origin only, destination only, neither), segment limits 1 to 3, with and without reversal, with and
 * without a feasibility rule.
 *
 * <p>The result must be: the same stops with the depots where they were; never more expensive than the input; a plan
 * whose cached cost is the cost of its stops; the caller's plan untouched (cached cost included); identical whether
 * the cost is declared edge-additive or not; and a <em>local optimum of the Or-opt neighbourhood</em> as enumerated
 * here from the node list alone (every segment of up to the limit moved to every other slot between the depots, also
 * reversed when enabled) and costed with {@link MatrixOracle}, among the neighbours the rule admits.
 */
@Timeout(20)
class OrOptNeighbourhoodOracleTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);

    /**
     * Every Or-opt neighbour of {@code route}: a segment of 1 to {@code limit} customers taken out and put back at any
     * other slot of the remaining customers (between the depot stops), forward, and reversed when {@code reverse} and
     * the segment has two or more customers.
     */
    static List<List<TestNode>> neighbours(List<TestNode> route, int limit, boolean reverse) {
        int first = !route.isEmpty() && route.getFirst().getType() == Nodeable.Type.ORIGIN ? 1 : 0;
        int end = !route.isEmpty() && route.getLast().getType() == Nodeable.Type.DESTINATION ? route.size() - 1
                : route.size();
        List<List<TestNode>> neighbours = new ArrayList<>();
        for (int start = first; start < end; start++) {
            for (int length = 1; length <= limit && start + length <= end; length++) {
                List<TestNode> segment = route.subList(start, start + length);
                List<TestNode> rest = new ArrayList<>(route);
                rest.subList(start, start + length).clear();
                for (int slot = first; slot <= end - length; slot++) {
                    if (slot == start) {
                        continue;
                    }
                    List<TestNode> forward = new ArrayList<>(rest);
                    forward.addAll(slot, segment);
                    neighbours.add(forward);
                    if (reverse && length >= 2) {
                        List<TestNode> backward = new ArrayList<>(segment);
                        Collections.reverse(backward);
                        List<TestNode> reversed = new ArrayList<>(rest);
                        reversed.addAll(slot, backward);
                        neighbours.add(reversed);
                    }
                }
            }
        }
        return neighbours;
    }

    @ParameterizedTest
    @CsvSource({"11, true, 1, false, false", "12, false, 2, false, false", "13, false, 3, false, false",
                "14, false, 3, true, false", "15, true, 2, true, false", "16, false, 3, true, true",
                "17, true, 3, false, true"})
    void theResultIsALocalOptimumOfTheOrOptNeighbourhood(long seed, boolean symmetric, int limit, boolean reverse,
            boolean rule) {
        Random random = new Random(seed);
        int improved = 0;
        for (int trial = 0; trial < 30; trial++) {
            List<TestNode> customers = new ArrayList<>();
            int count = 2 + random.nextInt(6);
            for (int i = 0; i < count; i++) {
                customers.add(TestNode.customer("C" + i, i, 0));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            final MatrixOracle oracle = MatrixOracle.random(random, nodes, 40, symmetric);
            List<TestNode> order = new ArrayList<>(customers);
            Collections.shuffle(order, random);
            // the rule: C0 must not be directly followed by C1
            final Predicate<List<TestNode>> feasible = route -> {
                int at = route.indexOf(customers.get(0));
                return !rule || at + 1 >= route.size() || !route.get(at + 1).equals(customers.get(1));
            };
            List<TestNode> route = new ArrayList<>();
            int shape = random.nextInt(4);
            if (shape < 2) {
                route.add(ORIGIN);
            }
            route.addAll(order);
            if (shape % 2 == 0) {
                route.add(DEPOT);
            }

            List<CachedCostPlan> results = new ArrayList<>();
            for (boolean additive : new boolean[] {false, true}) {
                SwitchableExplicitMatrixCostCalculation calculation = SwitchableExplicitMatrixCostCalculation.of(
                        oracle, additive);
                CachedCostPlan input = new CachedCostPlan("P", route);
                input.setCost(-1);    // stale on purpose: the search must neither trust nor overwrite it
                CachedCostPlan result = new CachedOrOpt(calculation,
                        CachedFeasibility.when(plan -> feasible.test(plan.getNodes())), limit, reverse).apply(input);

                assertThat(input.getNodes()).as("caller's stops").isEqualTo(route);
                assertThat(input.getCost()).as("caller's cached cost").isEqualTo(-1);
                assertThat(result.getNodes()).as("same stops").containsExactlyInAnyOrderElementsOf(route);
                assertThat(result.getNodes().isEmpty() ? null : result.getNodes().getFirst().getType())
                        .isEqualTo(route.getFirst().getType() == Nodeable.Type.ORIGIN ? Nodeable.Type.ORIGIN
                                : Nodeable.Type.CUSTOMER);
                assertThat(result.getNodes().getLast().getType()).isEqualTo(route.getLast().getType());
                assertThat(oracle.cost(result)).as("never worse than %s", route)
                        .isLessThanOrEqualTo(oracle.cost(route));
                if (result != input) {
                    assertThat(result.getCost()).as("cached cost of %s", result).isEqualTo(oracle.cost(result));
                    assertThat(feasible.test(result.getNodes())).as("an accepted route is feasible").isTrue();
                }
                assertThat(neighbours(result.getNodes(), limit, reverse)).as("moves of %s", result)
                        .filteredOn(feasible)
                        .allSatisfy(neighbour -> assertThat(oracle.cost(neighbour)).as("%s", neighbour)
                                .isGreaterThanOrEqualTo(oracle.cost(result)));
                improved += oracle.cost(result) < oracle.cost(route) ? 1 : 0;
                results.add(result);
            }
            assertThat(results.get(1).getNodes()).as("edge-additive and recosting paths agree")
                    .isEqualTo(results.getFirst().getNodes());
        }
        // the start orders are random, so most are improvable: a search that returned its input would not get here
        assertThat(improved).as("routes improved").isGreaterThan(25);
    }

}
