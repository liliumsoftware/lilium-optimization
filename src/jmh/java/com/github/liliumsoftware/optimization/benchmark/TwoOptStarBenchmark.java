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

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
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
 * 2-opt* next to exchange and relocate, each run to its fixed point on the same Clarke-Wright solution (closed tours,
 * capacity 10, three spare vehicles, 2-opt as local search), with and without the edge-additive capability. Solution
 * quality for the same configurations is printed by {@link NewOperatorsReport}. Single-shot measurements.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3)
@Measurement(iterations = 5)
public class TwoOptStarBenchmark {

    /**
     * Number of customers.
     */
    @Param({"100", "200", "500"})
    public int customers;

    /**
     * {@code uniform} or {@code clustered} customers.
     */
    @Param({"uniform", "clustered"})
    public String kind;

    /**
     * Whether the cost model declares {@code isEdgeAdditive()}.
     */
    @Param({"false", "true"})
    public boolean additive;

    private Problems.Problem problem;
    private MatrixCostCalculation calculation;
    private List<TestPlan> constructed;

    /**
     * Builds the instance and the Clarke-Wright solution every benchmark starts from.
     */
    @Setup
    public void setUp() {
        problem = "uniform".equals(kind) ? BenchmarkProblems.uniform(42L, customers, 10, 3)
                : BenchmarkProblems.clustered(42L, customers, 5, 10, 3);
        calculation = problem.calculation();
        if (additive) {
            calculation.declareEdgeAdditive();
        }
        constructed = Algorithms.clarkeWright(problem, calculation, Algorithms.twoOpt(calculation));
    }

    /**
     * 2-opt* over every cut pair, to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> twoOptStar() {
        return new TestTwoOptStar(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                new AlwaysFeasibleChecker(), 0).apply(new ArrayList<>(constructed));
    }

    /**
     * 2-opt* restricted to cuts that create an edge to one of the five nearest nodes, to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> twoOptStarNearest() {
        return new TestTwoOptStar(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                new AlwaysFeasibleChecker(), Algorithms.NEIGHBORS).apply(new ArrayList<>(constructed));
    }

    /**
     * Segment exchange with the cost-first test, to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> exchange() {
        return new TestExchange(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN, true).costFirst().apply(new ArrayList<>(constructed));
    }

    /**
     * Segment relocation with the cost-first test, to its fixed point.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> relocate() {
        return new TestRelocate(calculation, problem.assignment(), Algorithms.twoOpt(calculation),
                Algorithms.insertion(calculation, false), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN).costFirst().apply(new ArrayList<>(constructed));
    }

}
