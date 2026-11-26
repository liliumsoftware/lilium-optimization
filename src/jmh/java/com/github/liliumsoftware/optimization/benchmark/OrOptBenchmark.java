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
import com.github.liliumsoftware.optimization.support.TestOrOpt;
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
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Or-opt next to 2-opt on one closed route whose customers are in random (seeded) order, each from that order to its
 * local optimum, and 2-opt followed by Or-opt; with and without the edge-additive capability (which only Or-opt uses
 * in this build). Solution quality is printed by {@link NewOperatorsReport}.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3)
@Measurement(iterations = 5)
public class OrOptBenchmark {

    /**
     * Customers on the route.
     */
    @Param({"25", "50", "100", "200"})
    public int customers;

    /**
     * Whether the cost model declares {@code isEdgeAdditive()}.
     */
    @Param({"false", "true"})
    public boolean additive;

    private MatrixCostCalculation calculation;
    private TestPlan route;

    /**
     * Builds the route.
     */
    @Setup
    public void setUp() {
        Problems.Problem problem = BenchmarkProblems.uniform(7L, customers, customers, 0);
        calculation = problem.calculation();
        if (additive) {
            calculation.declareEdgeAdditive();
        }
        List<TestNode> order = new ArrayList<>(problem.customers());
        Collections.shuffle(order, new Random(7L));
        route = problem.plan("route", order);
    }

    /**
     * Or-opt (segments of up to three customers, also reversed) to a local optimum.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan orOpt() {
        return new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true).apply(route);
    }

    /**
     * Closed-tour 2-opt to a local optimum.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan twoOpt() {
        return new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(route);
    }

    /**
     * 2-opt, then Or-opt on its result.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan twoOptThenOrOpt() {
        return new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true)
                .apply(new TestTwoOpt(calculation, new AlwaysFeasibleChecker()).apply(route));
    }

}
