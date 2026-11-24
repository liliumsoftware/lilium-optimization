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

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * The cost model: building the matrix and the nearest-neighbour ranking, and the queries on the hot path of every
 * algorithm (one edge, a whole route, the closest-node rank destroy-repair asks for).
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class CostMatrixBenchmark {

    /**
     * Number of customers.
     */
    @Param({"100", "500", "1000", "2000"})
    public int customers;

    private Problems.Problem problem;
    private List<TestNode> nodes;
    private MatrixCostCalculation calculation;
    private TestPlan route;

    /**
     * Builds the instance, its matrix and one 50-customer route.
     */
    @Setup
    public void setUp() {
        problem = BenchmarkProblems.uniform(42L, customers, 20, 2);
        nodes = problem.allNodes();
        calculation = problem.calculation();
        route = problem.plan("route", problem.customers().subList(0, 50));
    }

    /**
     * Matrix and ranking for every node. The fixture's provider (Manhattan distances, boxed) is part of the
     * measurement, as a consumer's provider would be.
     *
     * @return the initialized calculation
     */
    @Benchmark
    public MatrixCostCalculation initializeCostMatrix() {
        MatrixCostCalculation fresh = new MatrixCostCalculation();
        fresh.initializeCostMatrix(nodes);
        return fresh;
    }

    /**
     * The cost of a 50-customer closed route: 51 edge lookups.
     *
     * @return the cost
     */
    @Benchmark
    public long routeCost() {
        return calculation.calculateCost(route);
    }

    /**
     * The closest-node rank of every customer of the route between its two route neighbours.
     *
     * @return the summed ranks
     */
    @Benchmark
    public long closestNodeRanks() {
        List<TestNode> stops = route.getNodes();
        long sum = 0;
        for (int i = 1; i < stops.size() - 1; i++) {
            sum += calculation.getClosestNodeRank(stops.get(i).getCode(), stops.get(i - 1), stops.get(i + 1));
        }
        return sum;
    }

}
