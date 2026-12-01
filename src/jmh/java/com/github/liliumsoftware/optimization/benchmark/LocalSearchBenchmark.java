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
 * 2-opt on one route whose customers are in random (seeded) order: the full descent to a local optimum, and one pass
 * over a route that already is one (the cost of asking "can this be improved?", which the composite algorithms pay
 * for every route they touch).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class LocalSearchBenchmark {

    /**
     * Customers on the route.
     */
    @Param({"10", "25", "50", "100", "200"})
    public int customers;

    private MatrixCostCalculation calculation;
    private TestPlan closedRoute;
    private TestPlan openRoute;
    private TestPlan closedOptimum;

    /**
     * Builds the routes.
     */
    @Setup
    public void setUp() {
        Problems.Problem problem = BenchmarkProblems.uniform(7L, customers, customers, 0);
        calculation = problem.calculation();
        closedRoute = problem.plan("closed", problem.customers());
        List<TestNode> open = new ArrayList<>();
        open.add(problem.origin());
        open.addAll(problem.customers());
        openRoute = new TestPlan("open", open);
        closedOptimum = new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(closedRoute);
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
     * One full 2-opt pass over a route that is already locally optimal.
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

}
