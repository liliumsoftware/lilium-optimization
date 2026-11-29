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

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.util.List;

/**
 * Local searches applied one after the other to the same route (for example 2-opt, then Or-opt on its result), as a
 * single {@link LocalSearchAlgorithm} that the construction and the inter-route algorithms can take. Cancel and
 * interrupt are forwarded to every stage.
 */
final class ChainedLocalSearch extends LocalSearchAlgorithm<TestPlan> {

    private final List<LocalSearchAlgorithm<TestPlan>> stages;

    @SafeVarargs
    ChainedLocalSearch(LocalSearchAlgorithm<TestPlan>... stages) {
        this.stages = List.of(stages);
    }

    @Override
    public TestPlan apply(TestPlan plan) {
        TestPlan result = plan;
        for (LocalSearchAlgorithm<TestPlan> stage : stages) {
            result = stage.apply(result);
        }
        return result;
    }

    @Override
    public void cancel() {
        stages.forEach(LocalSearchAlgorithm::cancel);
        super.cancel();
    }

    @Override
    public void interrupt() {
        stages.forEach(LocalSearchAlgorithm::interrupt);
        super.interrupt();
    }

}
