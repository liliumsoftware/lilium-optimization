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

import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestCapacityBalance;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestDoubleUnMerge;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNodeBalance;
import com.github.liliumsoftware.optimization.support.TestSingleUnMerge;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.function.LongFunction;

import static com.github.liliumsoftware.optimization.feasibility.GateInstances.improvementSweep;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.localSearch;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.unrestrictedInsertion;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The universal route feasibility contract for the inter-route improvement operations that splice or transfer stops:
 * merge, single and double un-merge, destroy-repair, node and capacity balance (exchange and relocate have a class of
 * their own, {@link RouteFeasibilityGateExchangeRelocateTest}). The instances ({@link GateInstances}) are feasible,
 * improvable route sets under a rule derived from them (longest route, heaviest and lightest load), so the moves the
 * search would like to make lengthen, overload or underload a route; the fleet never binds, so only the gate can stop
 * them. With the rule wired into the gate no returned route breaks it and the customers are conserved; on the same
 * seeded instances the ungated search, the documented default, does break it. Open and closed routes; the fixtures
 * support only the symmetric Manhattan cost of {@code TestPlan}.
 */
@Timeout(20)
class RouteFeasibilityGateImprovementTest {

    private static final int SEEDS = 4;
    private static final int CUSTOMERS = 20;
    private static final int CHAIN = 2;

    private static long sweptSweep(boolean closed, GateInstances.Operation operation) {
        return improvementSweep(closed, SEEDS, seed -> GateInstances.swept(seed, CUSTOMERS, closed),
                operation);
    }

    // ---------------------------------------------------------------- inter-route improvement

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void mergeNeverAcceptsABrokenRoute(boolean closed) {
        LongFunction<GateInstances.Instance> instances = seed -> GateInstances.sweptForMerge(seed, CUSTOMERS, closed);
        long ungatedViolations = improvementSweep(closed, SEEDS, instances, (instance, gate, shape) -> {
            TestMerge merge = new TestMerge(instance.calculation(), instance.assignment(),
                    localSearch(instance.calculation(), instance.rule(), shape));
            return (gate ? merge.withRouteFeasibility(instance.rule()) : merge).apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void destroyRepairNeverAcceptsABrokenRoute(boolean closed) {
        long ungatedViolations = sweptSweep(closed, (instance, gate, shape) -> {
            MatrixCostCalculation calculation = instance.calculation();
            TestDestroyRepair destroyRepair = new TestDestroyRepair(calculation, instance.assignment(),
                    localSearch(calculation, instance.rule(), shape), unrestrictedInsertion(calculation), CHAIN, 0);
            return (gate ? destroyRepair.withRouteFeasibility(instance.rule()) : destroyRepair)
                    .apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void singleUnMergeNeverAcceptsABrokenRoute(boolean closed) {
        LongFunction<GateInstances.Instance> instances = seed -> GateInstances.zonePaired(seed, CUSTOMERS, closed);
        long ungatedViolations = improvementSweep(closed, SEEDS, instances, (instance, gate, shape) -> {
            TestSingleUnMerge unMerge = new TestSingleUnMerge(instance.assignment(),
                    localSearch(instance.calculation(), instance.rule(), shape));
            return (gate ? unMerge.withRouteFeasibility(instance.rule()) : unMerge).apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void doubleUnMergeNeverAcceptsABrokenRoute(boolean closed) {
        LongFunction<GateInstances.Instance> instances = seed -> GateInstances.zonePaired(seed, CUSTOMERS, closed);
        long ungatedViolations = improvementSweep(closed, SEEDS, instances, (instance, gate, shape) -> {
            TestDoubleUnMerge unMerge = new TestDoubleUnMerge(instance.assignment(),
                    localSearch(instance.calculation(), instance.rule(), shape));
            return (gate ? unMerge.withRouteFeasibility(instance.rule()) : unMerge).apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void nodeBalanceNeverMakesABrokenTransfer(boolean closed) {
        long ungatedViolations = sweptSweep(closed, (instance, gate, shape) -> {
            TestNodeBalance balance = new TestNodeBalance(instance.calculation(), instance.assignment(),
                    unrestrictedInsertion(instance.calculation()), 2);
            return (gate ? balance.withRouteFeasibility(instance.rule()) : balance).apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void capacityBalanceNeverMakesABrokenTransfer(boolean closed) {
        long ungatedViolations = sweptSweep(closed, (instance, gate, shape) -> {
            // a floor just below the heaviest input load: the light routes ask the heavy ones for customers
            TestCapacityBalance balance = new TestCapacityBalance(instance.calculation(), instance.assignment(),
                    unrestrictedInsertion(instance.calculation()), instance.rule().maxDemand() - 2);
            return (gate ? balance.withRouteFeasibility(instance.rule()) : balance).apply(instance.input());
        });
        assertThat(ungatedViolations).isPositive();
    }

}
