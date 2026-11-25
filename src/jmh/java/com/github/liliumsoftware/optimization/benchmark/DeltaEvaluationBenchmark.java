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

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Delta evaluation under {@code CostCalculation#isEdgeAdditive()}: the same 2-opt and insertion runs as
 * {@link LocalSearchBenchmark} and {@link InsertionBenchmark}, with the capability declared ({@code edgeAdditive=true},
 * O(1) per candidate, only improving candidates built) and without it ({@code false}, every candidate copied and
 * recosted). Both settings produce identical plans (see {@link EdgeAdditiveDifferential}), so the ratio of the two is
 * the speed-up of the delta evaluation alone.
 *
 * <p>The full evaluation from a random order grows like n&sup3; per descent and takes tens of seconds per operation
 * at 200 stops, so the larger sizes are best run for the capability only, e.g.
 * {@code -Djmh.args="DeltaEvaluation -p customers=500 -p edgeAdditive=true"}.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 2, time = 2)
@Measurement(iterations = 3, time = 2)
public class DeltaEvaluationBenchmark {

    private static final int BATCH = 20;

    /**
     * Stops on the 2-opt route; customers already routed for the insertion benchmarks.
     */
    @Param({"10", "50", "100", "200"})
    public int customers;

    /**
     * Whether the cost model declares the edge-additive capability.
     */
    @Param({"false", "true"})
    public boolean edgeAdditive;

    private MatrixCostCalculation calculation;
    private TestPlan closedRoute;
    private TestPlan openRoute;
    private TestPlan closedOptimum;
    private TestPlan openOptimum;
    private MatrixCostCalculation insertionCalculation;
    private List<TestPlan> plans;
    private List<TestNode> batch;

    /**
     * Builds the routes (as {@link LocalSearchBenchmark}) and the insertion instance (as {@link InsertionBenchmark}).
     */
    @Setup
    public void setUp() {
        Problems.Problem problem = BenchmarkProblems.uniform(7L, customers, customers, 0);
        calculation = declared(problem.calculation());
        closedRoute = problem.plan("closed", problem.customers());
        List<TestNode> open = new ArrayList<>();
        open.add(problem.origin());
        open.addAll(problem.customers());
        openRoute = new TestPlan("open", open);
        // the optimum is the same plan with and without the capability; the delta evaluation reaches it faster
        MatrixCostCalculation fast = problem.calculation().declareEdgeAdditive();
        closedOptimum = new TestTwoOpt(fast, new AlwaysFeasibleChecker()).apply(closedRoute);
        openOptimum = new TestOpenTwoOpt(fast, new AlwaysFeasibleChecker()).apply(openRoute);

        Problems.Problem all = BenchmarkProblems.uniform(11L, customers + BATCH, 25, 2);
        insertionCalculation = declared(all.calculation());
        Problems.Problem routed = new Problems.Problem(all.name(), all.origin(), all.destination(),
                all.customers().subList(0, customers), all.trackables());
        plans = Algorithms.clarkeWright(routed, insertionCalculation, new NoOpLocalSearch());
        batch = all.customers().subList(customers, customers + BATCH);
    }

    private MatrixCostCalculation declared(MatrixCostCalculation model) {
        return edgeAdditive ? model.declareEdgeAdditive() : model;
    }

    /**
     * Closed-tour 2-opt from a random order to a local optimum.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan twoOptClosed() {
        return new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(closedRoute);
    }

    /**
     * One full closed 2-opt pass over a route that is already locally optimal.
     *
     * @return the route
     */
    @Benchmark
    public TestPlan twoOptClosedAtLocalOptimum() {
        return new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(closedOptimum);
    }

    /**
     * Open-path 2-opt (reversal plus the two relocation moves) from a random order to a local optimum.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan twoOptOpen() {
        return new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(openRoute);
    }

    /**
     * One full open 2-opt pass over a route that is already locally optimal.
     *
     * @return the route
     */
    @Benchmark
    public TestPlan twoOptOpenAtLocalOptimum() {
        return new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(openOptimum);
    }

    /**
     * Cheapest insertion of a batch of 20 customers into Clarke-Wright routes of the others.
     *
     * @return the enlarged plans
     */
    @Benchmark
    public List<TestPlan> cheapest() {
        List<TestPlan> target = new ArrayList<>(plans);
        Algorithms.insertion(insertionCalculation, false).insert(target, batch);
        return target;
    }

    /**
     * Regret insertion of the same batch.
     *
     * @return the enlarged plans
     */
    @Benchmark
    public List<TestPlan> regret() {
        List<TestPlan> target = new ArrayList<>(plans);
        Algorithms.insertion(insertionCalculation, true).insert(target, batch);
        return target;
    }

}
