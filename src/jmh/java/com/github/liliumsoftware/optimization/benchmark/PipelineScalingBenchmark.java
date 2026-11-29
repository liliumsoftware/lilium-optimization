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

import com.github.liliumsoftware.optimization.benchmark.EvaluationConfigurations.Configuration;
import com.github.liliumsoftware.optimization.benchmark.EvaluationConfigurations.RunContext;
import com.github.liliumsoftware.optimization.support.BenchmarkInstance;
import com.github.liliumsoftware.optimization.support.InstanceFamilies;
import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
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
 * The construction ({@code cw+2opt}) and the {@code optimized} pipeline of {@link EvaluationConfigurations} on the
 * evaluation's {@code uniform} and {@code geographical} families (seed 1), 100 to 1&nbsp;000 customers. The cost
 * matrices are built once per trial, outside the measurement; each operation builds fresh algorithm instances, as an
 * evaluation run does. Single-shot: one operation is one full run (seconds at 1&nbsp;000 customers). The quality of the
 * same runs is reported by {@link Evaluation}. Example: {@code -Djmh.args="PipelineScaling -p customers=500"}.
 */
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Benchmark)
@Fork(value = 1, jvmArgsAppend = "-Xmx4g")
@Warmup(iterations = 2)
@Measurement(iterations = 3)
public class PipelineScalingBenchmark {

    /**
     * Customers of the instance.
     */
    @Param({"100", "500", "1000"})
    public int customers;

    /**
     * The instance family label.
     */
    @Param({"uniform", "geographical"})
    public String family;

    private BenchmarkInstance instance;
    private MatrixCostCalculation plain;
    private MatrixCostCalculation additive;

    /**
     * Generates the instance and builds its two cost models.
     */
    @Setup
    public void setUp() {
        instance = InstanceFamilies.generate(Family.of(family), 1, customers);
        plain = instance.calculation();
        additive = instance.calculation().declareEdgeAdditive();
    }

    private List<TestPlan> run(String name) {
        Configuration configuration = EvaluationConfigurations.all().stream()
                .filter(c -> c.name().equals(name)).findFirst().orElseThrow();
        return configuration.pipeline().run(new RunContext(instance, plain, () -> additive, 0), null);
    }

    /**
     * Clarke-Wright with 2-opt, default settings.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> construction() {
        return run("cw+2opt");
    }

    /**
     * Clarke-Wright with 2-opt and Or-opt, default settings.
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> constructionOrOpt() {
        return run("cw+2opt+oropt");
    }

    /**
     * The optimized pipeline (edge-additive, 2-opt*, cost-first exchange and relocate, Or-opt in every local search).
     *
     * @return the plans
     */
    @Benchmark
    public List<TestPlan> optimized() {
        return run("optimized");
    }

}
