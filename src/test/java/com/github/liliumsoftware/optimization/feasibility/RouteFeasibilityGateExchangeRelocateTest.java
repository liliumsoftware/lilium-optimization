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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.github.liliumsoftware.optimization.feasibility.GateInstances.improvementSweep;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.localSearch;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.unrestrictedInsertion;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The route feasibility contract for exchange and relocate under every {@link ExchangeRelocateType}, open and closed
 * routes (see {@link RouteFeasibilityGateTest} for the method): with the rule wired into the gate no accepted move
 * leaves a route that breaks it, and on the same seeded instances the ungated search (the documented default) does
 * break it. Under {@code INSERTION} the insertion places customers without a checker of its own, so the gate is the
 * only judge of both the receiving route and the route that gave up its segment (whose load may drop below the floor).
 * Closed routes run with {@code isCostIndependentOfResources()} (valid for {@code TestPlan}), open ones without, so
 * both orders of the cost test and the assignment are covered.
 */
@Timeout(20)
class RouteFeasibilityGateExchangeRelocateTest {

    private static final int SEEDS = 3;
    private static final int CUSTOMERS = 16;
    private static final int NEIGHBORS = 5;
    private static final int CHAIN = 2;

    private static Stream<Arguments> typesAndShapes() {
        List<Arguments> arguments = new ArrayList<>();
        for (ExchangeRelocateType type : ExchangeRelocateType.values()) {
            arguments.add(Arguments.of(type, false));
            arguments.add(Arguments.of(type, true));
        }
        return arguments.stream();
    }

    private static long sweep(boolean closed, GateInstances.Operation operation) {
        return improvementSweep(closed, SEEDS, seed -> GateInstances.swept(seed, CUSTOMERS, closed), operation);
    }

    @ParameterizedTest(name = "{0} closed={1}")
    @MethodSource("typesAndShapes")
    void exchangeNeverAcceptsABrokenRoute(ExchangeRelocateType type, boolean closed) {
        long ungatedViolations = sweep(closed, (instance, gate, shape) -> {
            MatrixCostCalculation calculation = instance.calculation();
            TestExchange exchange = new TestExchange(calculation, instance.assignment(),
                    localSearch(calculation, instance.rule(), shape), unrestrictedInsertion(calculation), type,
                    NEIGHBORS, CHAIN, true);
            if (shape) {
                exchange.costFirst();
            }
            // closed routes also exercise the cost-first order: the gate still comes after the assignment
            return (gate ? exchange.withRouteFeasibility(instance.rule()) : exchange).apply(instance.input());
        });
        assertThat(ungatedViolations).as("routes the ungated %s exchange breaks", type).isPositive();
    }

    @ParameterizedTest(name = "{0} closed={1}")
    @MethodSource("typesAndShapes")
    void relocateNeverAcceptsABrokenRoute(ExchangeRelocateType type, boolean closed) {
        long ungatedViolations = sweep(closed, (instance, gate, shape) -> {
            MatrixCostCalculation calculation = instance.calculation();
            TestRelocate relocate = new TestRelocate(calculation, instance.assignment(),
                    localSearch(calculation, instance.rule(), shape), unrestrictedInsertion(calculation), type,
                    NEIGHBORS, CHAIN);
            if (shape) {
                relocate.costFirst();
            }
            return (gate ? relocate.withRouteFeasibility(instance.rule()) : relocate).apply(instance.input());
        });
        assertThat(ungatedViolations).as("routes the ungated %s relocate breaks", type).isPositive();
    }

}
