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

package com.github.liliumsoftware.optimization.constraint;

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Time windows make route feasibility depend on the order of the stops, so a local search must ask its checker about
 * the order it would actually keep. On a hand-computed line and on seeded six-customer routes compared with every
 * order by brute force, the 2-opt variants and Or-opt with the window rule as their checker return a feasible order no
 * more expensive than the input and never cheaper than the best feasible order, while the same searches without the
 * checker move to cheaper orders that break a window.
 */
@Timeout(20)
class ConstraintTimeWindowOrderTest {

    private static final TestNode O = TestNode.origin("O", 0, 0);
    private static final TestNode D = TestNode.destination("D", 0, 0);
    private static final TestNode A = TestNode.customer("A", 0, 10);
    private static final TestNode B = TestNode.customer("B", 0, 20);
    private static final TestNode C = TestNode.customer("C", 0, 30);
    private static final int SEEDS = 40;

    /**
     * The rule of the seeded sweep's current seed, read by {@link #checker()}.
     */
    private ConstraintModel model;

    /**
     * A no earlier than 50, B no later than 25, no service time: B must come first. Of the closed orders that cost 60,
     * the minimum on a line, only O-B-C-A-D is feasible; the input O-B-A-C-D costs 80.
     */
    private static ConstraintModel lineWindows() {
        return new ConstraintModel()
                .withTimeWindows(Map.of("A", new long[] {50, 100}, "B", new long[] {0, 25}))
                .withHorizon(200);
    }

    private static MatrixCostCalculation calculation(List<TestNode> nodes) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    private static List<String> codes(TestPlan plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    private static TestPlan plan(List<TestNode> customers, boolean closed) {
        List<TestNode> nodes = new ArrayList<>(List.of(O));
        nodes.addAll(customers);
        if (closed) {
            nodes.add(D);
        }
        return new TestPlan("R", nodes);
    }

    private static ConstraintModel windowsAround(Random random, List<TestNode> customers, boolean closed) {
        List<TestNode> order = new ArrayList<>(customers);
        Collections.shuffle(order, random);
        Map<String, Long> service = new HashMap<>();
        customers.forEach(customer -> service.put(customer.getCode(), 5L));
        ConstraintModel timing = new ConstraintModel().withServiceTimes(service);
        List<Long> starts = timing.schedule(plan(order, closed).getNodes()).starts();
        Map<String, long[]> windows = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            long width = 40 + random.nextInt(81);
            long earliest = Math.max(0, starts.get(i) - random.nextInt((int) width));
            windows.put(order.get(i).getCode(), new long[] {earliest, earliest + width});
        }
        return new ConstraintModel().withServiceTimes(service).withTimeWindows(windows).withHorizon(1000);
    }

    @Test
    void twoOptReversesOnlyIntoAFeasibleOrder() {
        ConstraintModel model = lineWindows();
        MatrixCostCalculation calculation = calculation(List.of(O, A, B, C, D));
        TestPlan input = new TestPlan("R", List.of(O, B, A, C, D));
        assertThat(model.isFeasible(input)).isTrue();

        TestPlan gated = new TestTwoOpt(calculation, ConstraintChecker.forPlans(model)).apply(input.copy());
        assertThat(codes(gated)).containsExactly("O", "B", "C", "A", "D");
        assertThat(gated.getCost()).isEqualTo(60);

        TestPlan unchecked = new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(input.copy());
        assertThat(unchecked.getCost()).isEqualTo(60);
        assertThat(model.isFeasible(unchecked)).as("%s", unchecked).isFalse();
    }

    @Test
    void orOptMovesASegmentOnlyIntoAFeasibleOrder() {
        ConstraintModel model = lineWindows();
        MatrixCostCalculation calculation = calculation(List.of(O, A, B, C, D));
        TestPlan input = new TestPlan("R", List.of(O, B, A, C, D));

        TestPlan gated = new TestOrOpt(calculation, ConstraintChecker.forPlans(model), 3, true).apply(input.copy());
        assertThat(codes(gated)).containsExactly("O", "B", "C", "A", "D");

        TestPlan unchecked = new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true).apply(input.copy());
        assertThat(unchecked.getCost()).isEqualTo(60);
        assertThat(model.isFeasible(unchecked)).as("%s", unchecked).isFalse();
    }

    @Test
    void openTwoOptKeepsTheOnlyFeasibleOrdersWhenEveryCheaperOneIsLate() {
        // open O-B-A-C costs 50; the only cheaper order, O-A-B-C (30), serves B at 50 + 10 = 60 > 25
        ConstraintModel model = lineWindows();
        MatrixCostCalculation calculation = calculation(List.of(O, A, B, C));
        TestPlan input = new TestPlan("R", List.of(O, B, A, C));

        TestPlan gated = new TestOpenTwoOpt(calculation, ConstraintChecker.forPlans(model)).apply(input.copy());
        assertThat(model.isFeasible(gated)).isTrue();
        assertThat(gated.getCost()).isEqualTo(50);

        TestPlan unchecked = new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(input.copy());
        assertThat(codes(unchecked)).containsExactly("O", "A", "B", "C");
        assertThat(model.isFeasible(unchecked)).isFalse();
    }

    @Test
    void twoOptOnSeededRoutesStaysFeasibleAndBetweenTheBestFeasibleOrderAndTheInput() {
        sweepAgainstBruteForce(true, calculation -> new TestTwoOpt(calculation, checker()),
                calculation -> new TestTwoOpt(calculation, new AlwaysFeasibleChecker()));
    }

    @Test
    void openTwoOptOnSeededRoutesStaysFeasibleAndBetweenTheBestFeasibleOrderAndTheInput() {
        sweepAgainstBruteForce(false, calculation -> new TestOpenTwoOpt(calculation, checker()),
                calculation -> new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()));
    }

    @Test
    void orOptOnSeededRoutesStaysFeasibleAndBetweenTheBestFeasibleOrderAndTheInput() {
        sweepAgainstBruteForce(true, calculation -> new TestOrOpt(calculation, checker(), 3, true),
                calculation -> new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true));
    }

    /**
     * The checker of the seeded sweeps; its model is set per seed through {@link #model}.
     */
    private ConstraintChecker<TestPlan> checker() {
        return ConstraintChecker.forPlans(model);
    }

    /**
     * Six customers in a 100 × 100 square with service 5 and windows of width 40 to 120 around the arrival times of a
     * random order, so that order is feasible; the input is the most expensive feasible order. For every seed the
     * checked search returns a feasible order costing between the brute-force best feasible order and the input; over
     * the seeds it improves some inputs, and the unchecked search breaks a window on some.
     */
    private void sweepAgainstBruteForce(boolean closed,
            Function<MatrixCostCalculation, LocalSearchAlgorithm<TestPlan>> checked,
            Function<MatrixCostCalculation, LocalSearchAlgorithm<TestPlan>> unchecked) {
        int improved = 0;
        int broken = 0;
        int strictlyFeasibleOptimumBeaten = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Random random = new Random(seed);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                customers.add(TestNode.customer("C" + i, random.nextInt(101) - 50, random.nextInt(101) - 50));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(O));
            nodes.addAll(customers);
            if (closed) {
                nodes.add(D);
            }
            model = windowsAround(random, customers, closed);
            MatrixCostCalculation calculation = calculation(nodes);
            List<TestPlan> feasible = new ArrayList<>();
            for (List<TestNode> order : MatrixOracle.permutations(customers)) {
                TestPlan plan = plan(order, closed);
                if (model.isFeasible(plan)) {
                    feasible.add(plan);
                }
            }
            TestPlan input = Collections.max(feasible, Comparator.comparingLong(TestPlan::getCost));
            long bestFeasible = feasible.stream().mapToLong(TestPlan::getCost).min().orElseThrow();
            final long best = MatrixOracle.permutations(customers).stream()
                    .mapToLong(order -> plan(order, closed).getCost()).min().orElseThrow();

            TestPlan result = checked.apply(calculation).apply(input.copy());
            assertThat(model.violations(result)).as("seed %d: %s", seed, result).isEmpty();
            PlanInvariants.assertAllCustomersVisitedExactlyOnce(List.of(result), customers);
            assertThat(PlanInvariants.referenceCost(result)).as("seed %d", seed)
                    .isBetween(bestFeasible, PlanInvariants.referenceCost(input));
            improved += result.getCost() < input.getCost() ? 1 : 0;
            strictlyFeasibleOptimumBeaten += best < bestFeasible ? 1 : 0;

            TestPlan free = unchecked.apply(calculation).apply(input.copy());
            broken += model.isFeasible(free) ? 0 : 1;
        }
        assertThat(improved).as("inputs the checked search improved").isPositive();
        assertThat(strictlyFeasibleOptimumBeaten).as("seeds whose cheapest order is late").isPositive();
        assertThat(broken).as("seeds on which the unchecked search breaks a window").isPositive();
    }

}
