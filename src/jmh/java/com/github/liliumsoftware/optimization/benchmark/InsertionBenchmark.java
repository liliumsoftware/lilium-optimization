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
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestNode;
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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Insertion of a batch of 20 new customers into routes built by Clarke-Wright for the other customers: cheapest
 * insertion and regret insertion.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class InsertionBenchmark {

    private static final int BATCH = 20;

    /**
     * Customers already routed.
     */
    @Param({"50", "100", "500"})
    public int customers;

    private MatrixCostCalculation calculation;
    private List<TestPlan> plans;
    private List<TestNode> batch;

    /**
     * Routes the first {@code customers} customers and keeps the last 20 as the batch.
     */
    @Setup
    public void setUp() {
        Problems.Problem all = BenchmarkProblems.uniform(11L, customers + BATCH, 25, 2);
        calculation = all.calculation();
        Problems.Problem routed = new Problems.Problem(all.name(), all.origin(), all.destination(),
                all.customers().subList(0, customers), all.trackables());
        plans = Algorithms.clarkeWright(routed, calculation, new NoOpLocalSearch());
        batch = all.customers().subList(customers, customers + BATCH);
    }

    /**
     * Cheapest insertion of the batch, one customer after the other.
     *
     * @return the enlarged plans
     */
    @Benchmark
    public List<TestPlan> cheapest() {
        List<TestPlan> target = new ArrayList<>(plans);
        Algorithms.insertion(calculation, false).insert(target, batch);
        return target;
    }

    /**
     * Regret insertion of the batch: every round re-evaluates every remaining customer.
     *
     * @return the enlarged plans
     */
    @Benchmark
    public List<TestPlan> regret() {
        List<TestPlan> target = new ArrayList<>(plans);
        Algorithms.insertion(calculation, true).insert(target, batch);
        return target;
    }

}
