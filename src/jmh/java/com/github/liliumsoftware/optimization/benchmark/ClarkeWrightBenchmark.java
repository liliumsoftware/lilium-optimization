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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.clarkewright.Saving;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestPlan;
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

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Clarke-Wright savings construction: generating and sorting the savings, the merge walk on its own (identity local
 * search) and the construction as it is normally run (2-opt on every merged route).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class ClarkeWrightBenchmark {

    /**
     * Number of customers.
     */
    @Param({"10", "50", "100", "500", "1000"})
    public int customers;

    private Problems.Problem problem;
    private MatrixCostCalculation calculation;

    /**
     * Builds the instance and its cost matrix once per parameter value.
     */
    @Setup
    public void setUp() {
        problem = BenchmarkProblems.uniform(42L, customers, 20, 2);
        calculation = problem.calculation();
    }

    /**
     * All n(n − 1) savings, computed and sorted best first.
     *
     * @return the savings
     */
    @Benchmark
    public List<Saving> savings() {
        return new TestClarkeWright(calculation, problem.assignment(), new NoOpLocalSearch(),
                problem.destination(), OptimizationType.NO_RESTRICTION)
                .savings(problem.origin(), problem.customers(), 1, 0);
    }

    /**
     * Savings plus the merge walk, with a local search that does nothing.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> constructWithoutLocalSearch() {
        return Algorithms.clarkeWright(problem, calculation, new NoOpLocalSearch());
    }

    /**
     * The construction as normally configured: 2-opt on the routes of every accepted merge.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> constructWithTwoOpt() {
        return Algorithms.clarkeWright(problem, calculation, Algorithms.twoOpt(calculation));
    }

}
