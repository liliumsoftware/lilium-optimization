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
import com.github.liliumsoftware.optimization.support.BenchmarkInstance;
import com.github.liliumsoftware.optimization.support.InstanceFamilies;
import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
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
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 2-opt and Or-opt on one long closed route (the long-route family's single-vehicle case: 200, 500 or 1&nbsp;000 stops
 * of the {@code uniform} family, seed 1), each to its local optimum, with and without the edge-additive capability
 * ({@code additive}), which gives identical routes. The start is the nearest-neighbour tour from the depot (ties by
 * input order): the realistic input of an improvement step, already reasonable, unlike a random order whose full
 * descent from scratch is dominated by thousands of improving moves.
 *
 * <p>Without the capability every candidate is copied and recosted (O(n) per candidate): at 1&nbsp;000 stops one
 * operation takes minutes, so run that corner explicitly, e.g.
 * {@code -Djmh.args="LongRoute -p stops=1000 -p additive=true"}.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(1)
@Warmup(iterations = 2)
@Measurement(iterations = 3)
public class LongRouteBenchmark {

    /**
     * Customers on the route.
     */
    @Param({"200", "500", "1000"})
    public int stops;

    /**
     * Whether the cost model declares {@code isEdgeAdditive()}.
     */
    @Param({"false", "true"})
    public boolean additive;

    private MatrixCostCalculation calculation;
    private TestPlan route;

    /**
     * Builds the nearest-neighbour route.
     */
    @Setup
    public void setUp() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.UNIFORM, 1, stops);
        calculation = instance.calculation();
        if (additive) {
            calculation.declareEdgeAdditive();
        }
        route = instance.plan("route", nearestNeighbourOrder(instance));
    }

    static List<TestNode> nearestNeighbourOrder(BenchmarkInstance instance) {
        List<TestNode> left = new ArrayList<>(instance.customers());
        List<TestNode> order = new ArrayList<>(left.size());
        TestNode at = instance.origin();
        while (!left.isEmpty()) {
            int best = 0;
            for (int i = 1; i < left.size(); i++) {
                if (instance.edgeCost(at, left.get(i)) < instance.edgeCost(at, left.get(best))) {
                    best = i;
                }
            }
            at = left.remove(best);
            order.add(at);
        }
        return order;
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
     * Or-opt (segments of up to three customers, also reversed) to a local optimum.
     *
     * @return the improved route
     */
    @Benchmark
    public TestPlan orOpt() {
        return new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true).apply(route);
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
