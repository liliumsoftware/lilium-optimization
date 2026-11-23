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

import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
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
 * The inter-route improvement algorithms, each run to its own fixed point on the same Clarke-Wright solution, and the
 * whole pipeline end to end. Single-shot measurements: one run takes from milliseconds to many seconds.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 5)
@Measurement(iterations = 10)
public class InterRouteBenchmark {

    /**
     * Number of customers.
     */
    @Param({"50", "100", "200"})
    public int customers;

    private Problems.Problem problem;
    private MatrixCostCalculation calculation;
    private List<TestPlan> constructed;

    /**
     * Builds the instance and the Clarke-Wright solution every benchmark starts from.
     */
    @Setup
    public void setUp() {
        problem = BenchmarkProblems.uniform(42L, customers, 20, 2);
        calculation = problem.calculation();
        constructed = Algorithms.clarkeWright(problem, calculation, Algorithms.twoOpt(calculation));
    }

    /**
     * Segment exchange to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> exchange() {
        return Algorithms.exchange(problem, calculation, constructed);
    }

    /**
     * Segment relocation to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> relocate() {
        return Algorithms.relocate(problem, calculation, constructed);
    }

    /**
     * Destroy-and-repair to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> destroyRepair() {
        return Algorithms.destroyRepair(problem, calculation, constructed);
    }

    /**
     * Route merging to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> merge() {
        return Algorithms.merge(problem, calculation, constructed);
    }

    /**
     * Construction and every improvement stage, end to end.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> pipeline() {
        return Algorithms.pipeline(problem, calculation);
    }

}
