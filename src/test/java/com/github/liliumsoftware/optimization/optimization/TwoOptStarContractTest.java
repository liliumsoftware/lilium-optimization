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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CancelSpyLocalSearch;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TailExchangeOracle;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The contracts of the 2-opt* template on seeded random instances (Manhattan costs, {@link TestPlan}s, capacity by
 * customer count): valid solutions that conserve customers and are local optima of the neighbourhood (checked by the
 * independent {@link TailExchangeOracle}, also under the nearest-neighbour candidate list, ranked here from the
 * coordinates); identical results from the edge-additive and the recosting path, the former building far fewer
 * routes; determinism; the caller's plan objects left alone; cancel and interrupt, also forwarded to the local search;
 * and the zone-grouped entry point.
 */
@Timeout(20)
class TwoOptStarContractTest {

    private static final int SEATS = 5;

    private static List<TestPlan> start(Problems.Problem problem, long seed) {
        return InterRoutePlans.random(problem, seed, 8, SEATS, problem.assignment());
    }

    private static List<List<TestNode>> nodeLists(List<TestPlan> plans) {
        return plans.stream().map(plan -> List.copyOf(plan.getNodes())).toList();
    }

    private static boolean fits(List<TestNode> route) {
        return TailExchangeOracle.customers(route).size() <= SEATS;
    }

    private static Problems.Problem problem(long seed, boolean closed) {
        return closed ? Problems.randomClosed(seed, 28, 10, SEATS, 200) : Problems.random(seed, 28, 10, SEATS, 200);
    }

    private static Set<String> nearest(Problems.Problem problem, TestNode from, int k) {
        List<TestNode> all = problem.allNodes();
        Set<String> codes = new HashSet<>();
        all.stream().filter(node -> !node.getCode().equals(from.getCode()))
                .sorted(Comparator.comparingLong((TestNode node) -> PlanInvariants.edgeCost(from, node))
                        .thenComparingInt(all::indexOf))
                .limit(k).forEach(node -> codes.add(node.getCode()));
        return codes;
    }

    @ParameterizedTest
    @CsvSource({"1, true", "2, false", "3, true", "4, false"})
    void bothEvaluationPathsReachTheSameLocalOptimum(long seed, boolean closed) {
        Problems.Problem problem = problem(seed, closed);
        List<TestPlan> input = start(problem, seed);
        List<List<TestPlan>> results = new ArrayList<>();
        List<Long> built = new ArrayList<>();
        for (boolean additive : new boolean[] {false, true}) {
            MatrixCostCalculation calculation = problem.calculation();
            if (additive) {
                calculation.declareEdgeAdditive();
            }
            TestTwoOptStar algorithm = new TestTwoOptStar(calculation, problem.assignment(),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), new AlwaysFeasibleChecker(), 0);
            List<TestPlan> result = algorithm.apply(PlanInvariants.deepCopyMutable(input));

            PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
            PlanInvariants.assertEveryPlanHasTrackable(result);
            PlanInvariants.assertLibraryCostMatchesIndependentCost(result, calculation::calculateCost);
            assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(PlanInvariants.referenceTotalCost(input));
            assertThat(TailExchangeOracle.improvingMove(nodeLists(result), PlanInvariants::referenceCost,
                    TwoOptStarContractTest::fits, (index, stop) -> true, (first, second, i, j) -> true))
                    .as("improving tail exchange").isNull();
            results.add(result);
            built.add(algorithm.builtRoutes());
        }
        assertThat(results.get(1)).as("edge-additive result").isEqualTo(results.getFirst());
        // the recosting path builds two routes per evaluated cut, the additive path only the candidates it tries
        assertThat(built.get(1) * 10).as("routes built: %s", built).isLessThan(built.getFirst());
    }

    /**
     * The fleet is homogeneous with {@link #SEATS} seats, so the customer-count veto is exact: it changes no result,
     * only the number of candidates built and assigned.
     */
    @ParameterizedTest
    @ValueSource(longs = {13, 14})
    void aCheapVetoThatMatchesTheAssignmentChangesNothingButTheWork(long seed) {
        Problems.Problem problem = problem(seed, true);
        MatrixCostCalculation calculation = problem.calculation().declareEdgeAdditive();
        List<TestPlan> input = start(problem, seed);
        TestTwoOptStar plain = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0);
        TestTwoOptStar checked = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0).capacityPreCheck(SEATS);

        List<TestPlan> plainResult = plain.apply(PlanInvariants.deepCopyMutable(input));
        List<TestPlan> checkedResult = checked.apply(PlanInvariants.deepCopyMutable(input));

        assertThat(checkedResult).isEqualTo(plainResult);
        assertThat(checked.builtRoutes()).isLessThan(plain.builtRoutes());
    }

    /**
     * With {@code neighbors = k} a cut is tried only when a new customer-to-customer edge joins one of the first k
     * nodes of the edge's first stop (ranked here from the coordinates, ties in matrix order, the stop itself left
     * out), or when the cut creates no such edge. The result must be a local optimum of exactly that restricted
     * neighbourhood.
     */
    @ParameterizedTest
    @CsvSource({"5, 1", "6, 2", "7, 4"})
    void theCandidateListRestrictsTheNeighbourhoodAsDocumented(long seed, int k) {
        Problems.Problem problem = problem(seed, true);
        MatrixCostCalculation calculation = problem.calculation().declareEdgeAdditive();
        List<TestPlan> result = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), k).apply(start(problem, seed));

        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        List<List<TestNode>> routes = nodeLists(result);
        assertThat(TailExchangeOracle.improvingMove(routes, PlanInvariants::referenceCost,
                TwoOptStarContractTest::fits, (index, stop) -> true, (first, second, i, j) -> {
                    List<TestNode> a = TailExchangeOracle.customers(routes.get(first));
                    List<TestNode> b = TailExchangeOracle.customers(routes.get(second));
                    boolean firstEdge = i >= 1 && j < b.size();
                    boolean secondEdge = j >= 1 && i < a.size();
                    return !firstEdge && !secondEdge
                            || firstEdge && nearest(problem, a.get(i - 1), k).contains(b.get(j).getCode())
                            || secondEdge && nearest(problem, b.get(j - 1), k).contains(a.get(i).getCode());
                })).as("improving admissible tail exchange").isNull();
    }

    @Test
    void isDeterministicAndLeavesTheCallersPlansAlone() {
        Problems.Problem problem = problem(8, true);
        List<TestPlan> input = start(problem, 8);
        List<TestPlan> snapshot = PlanInvariants.deepCopy(input);
        final List<List<TestNode>> nodeInstances = input.stream().map(plan -> List.copyOf(plan.getNodes())).toList();

        List<TestPlan> first = new TestTwoOptStar(problem.calculation(), problem.assignment(),
                new TestTwoOpt(problem.calculation(), new AlwaysFeasibleChecker()), new AlwaysFeasibleChecker(), 3)
                .apply(new ArrayList<>(input));
        List<TestPlan> second = new TestTwoOptStar(problem.calculation(), problem.assignment(),
                new TestTwoOpt(problem.calculation(), new AlwaysFeasibleChecker()), new AlwaysFeasibleChecker(), 3)
                .apply(new ArrayList<>(input));

        assertThat(second).as("same input, same output").isEqualTo(first);
        assertThat(first).as("something improved").isNotEqualTo(input);
        assertThat(input).as("caller's plans").isEqualTo(snapshot);
        for (int i = 0; i < input.size(); i++) {
            List<TestNode> nodes = input.get(i).getNodes();
            for (int k = 0; k < nodes.size(); k++) {
                assertThat(nodes.get(k)).as("node instance %d of plan %d", k, i).isSameAs(nodeInstances.get(i).get(k));
            }
        }
        for (TestPlan plan : first) {
            for (TestNode node : plan.getNodes()) {
                assertThat(input.stream().flatMap(p -> p.getNodes().stream()).noneMatch(n -> n == node))
                        .as("the result shares no node instance with the input").isTrue();
            }
        }
    }

    @Test
    void cancelAbortsAndReachesTheLocalSearch() {
        Problems.Problem problem = problem(9, true);
        CancelSpyLocalSearch spy = new CancelSpyLocalSearch();
        TestTwoOptStar algorithm = new TestTwoOptStar(problem.calculation(), problem.assignment(), spy,
                new AlwaysFeasibleChecker(), 0);
        algorithm.cancel();

        assertThat(spy.isCancelled()).isTrue();
        assertThatThrownBy(() -> algorithm.apply(start(problem, 9))).isInstanceOf(CancelException.class);
    }

    @Test
    void anInterruptBeforeTheRunReturnsTheListUntouchedAndReachesTheLocalSearch() {
        Problems.Problem problem = problem(10, true);
        CancelSpyLocalSearch spy = new CancelSpyLocalSearch();
        TestTwoOptStar algorithm = new TestTwoOptStar(problem.calculation(), problem.assignment(), spy,
                new AlwaysFeasibleChecker(), 0);
        algorithm.interrupt();
        List<TestPlan> input = start(problem, 10);
        List<TestPlan> plans = new ArrayList<>(input);

        assertThat(algorithm.apply(plans)).isSameAs(plans);
        assertThat(spy.isInterrupted()).isTrue();
        for (int i = 0; i < input.size(); i++) {
            assertThat(plans.get(i)).isSameAs(input.get(i));
        }
    }

    /**
     * The local search runs on the routes of every accepted move; interrupting from there stops the search right
     * after that first move, which is kept.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anInterruptDuringTheRunKeepsTheMovesAcceptedSoFar(boolean additive) {
        Problems.Problem problem = problem(11, true);
        MatrixCostCalculation calculation = problem.calculation();
        if (additive) {
            calculation.declareEdgeAdditive();
        }
        AtomicReference<TestTwoOptStar> algorithm = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        LocalSearchAlgorithm<TestPlan> interrupting = new LocalSearchAlgorithm<>() {
            @Override
            public TestPlan apply(TestPlan plan) {
                calls.incrementAndGet();
                algorithm.get().interrupt();
                return plan;
            }
        };
        algorithm.set(new TestTwoOptStar(calculation, problem.assignment(), interrupting, new AlwaysFeasibleChecker(),
                0));
        List<TestPlan> input = start(problem, 11);

        List<TestPlan> result = algorithm.get().apply(PlanInvariants.deepCopyMutable(input));
        final List<TestPlan> full = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0).apply(PlanInvariants.deepCopyMutable(input));

        assertThat(calls.get()).as("local search runs of the one accepted move").isBetween(1, 2);
        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        long one = PlanInvariants.referenceTotalCost(result);
        assertThat(one).isLessThan(PlanInvariants.referenceTotalCost(input));
        assertThat(PlanInvariants.referenceTotalCost(full)).isLessThan(one);
    }

    /**
     * Two zones that are not neighbours form two independent groups: the zone-grouped entry point reaches the same
     * routes as the plain one, and never moves a customer into a route of the other zone.
     */
    @Test
    void theZoneGroupedEntryPointMatchesTheSingleGroupRun() {
        Problems.Problem base = Problems.randomClosed(12, 30, 12, SEATS, 200);
        List<TestNode> customers = base.customers().stream().map(c -> TestNode.customer(c.getCode(),
                c.getX() < 0 ? "W" : "E", c.getX(), c.getY(), c.getDemand())).toList();
        Problems.Problem problem = new Problems.Problem("zoned", base.origin(), base.destination(), customers,
                base.trackables());
        MatrixCostCalculation calculation = problem.calculation(OptimizationType.LOCATION_ZONE,
                Map.of("W", List.of("W"), "E", List.of("E"))).declareEdgeAdditive();
        List<TestPlan> plans = new ArrayList<>();
        for (String zone : List.of("W", "E")) {
            List<TestNode> inZone = customers.stream().filter(c -> c.getZone().equals(zone)).toList();
            for (int from = 0; from < inZone.size(); from += 3) {
                List<TestNode> nodes = new ArrayList<>(List.of(problem.origin()));
                nodes.addAll(inZone.subList(from, Math.min(inZone.size(), from + 3)));
                nodes.add(problem.destination());
                plans.add(new TestPlan(zone + from, nodes, zone));
            }
        }
        assertThat(problem.assignment().assign(plans)).isTrue();

        List<TestPlan> grouped = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0).apply(plans, 2);
        final List<TestPlan> single = new TestTwoOptStar(calculation, problem.assignment(), new NoOpLocalSearch(),
                new AlwaysFeasibleChecker(), 0).apply(PlanInvariants.deepCopyMutable(plans));

        PlanInvariants.assertValidSolution(grouped, problem.origin(), problem.destination(), customers);
        assertThat(InterRoutePlans.zoneViolations(calculation, grouped)).isEmpty();
        assertThat(PlanInvariants.referenceTotalCost(grouped)).isLessThan(PlanInvariants.referenceTotalCost(plans));
        assertThat(grouped.stream().map(TestPlan::toString).sorted().toList())
                .isEqualTo(single.stream().map(TestPlan::toString).sorted().toList());
    }

}
