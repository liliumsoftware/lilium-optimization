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

package com.github.liliumsoftware.optimization.support;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The exact solver of the evaluation's optimality gaps agrees with two independent enumerations: {@link MatrixOracle}'s
 * partition search on homogeneous fleets, and a plain enumeration of every customer-to-vehicle assignment (with every
 * route order) on heterogeneous and demand fleets; and no heuristic solution is ever cheaper than its optimum.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ExactSolverTest {

    private static MatrixOracle oracle(BenchmarkInstance instance) {
        List<TestNode> nodes = instance.allNodes();
        long[][] costs = new long[nodes.size()][nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            for (int j = 0; j < nodes.size(); j++) {
                costs[i][j] = instance.edgeCost(nodes.get(i), nodes.get(j));
            }
        }
        return new MatrixOracle(nodes, costs);
    }

    @ParameterizedTest
    @EnumSource(value = Family.class, names = {"UNIFORM", "CLUSTERED", "GEOGRAPHICAL", "ASYMMETRIC", "SPARE"})
    void agreesWithThePartitionOracleOnHomogeneousFleets(Family family) {
        for (long seed = 1; seed <= 6; seed++) {
            BenchmarkInstance instance = InstanceFamilies.generate(family, seed, 7);
            int capacity = instance.fleet().getFirst().getCapacity();

            assertThat(ExactSolver.optimum(instance)).as("%s", instance.name())
                    .isEqualTo(oracle(instance).cheapestPartition(instance.origin(), instance.customers(),
                            instance.destination(), instance.fleet().size(), capacity));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Family.class, names = {"MIXED", "DEMAND", "TIGHT"})
    void agreesWithFullEnumerationOnHeterogeneousAndDemandFleets(Family family) {
        for (long seed = 1; seed <= 4; seed++) {
            BenchmarkInstance instance = InstanceFamilies.generate(family, seed, 5);

            assertThat(ExactSolver.optimum(instance)).as("%s", instance.name()).isEqualTo(enumerate(instance));
        }
    }

    /**
     * Every assignment of customers to vehicles (vehicle count ^ customer count), each route in its cheapest order.
     */
    private static long enumerate(BenchmarkInstance instance) {
        MatrixOracle oracle = oracle(instance);
        List<TestNode> customers = instance.customers();
        int n = customers.size();
        int m = instance.fleet().size();
        Map<Integer, Long> routes = new HashMap<>();
        long best = Long.MAX_VALUE;
        int[] unitOf = new int[n];
        long combinations = (long) Math.pow(m, n);
        for (long code = 0; code < combinations; code++) {
            long rest = code;
            for (int i = 0; i < n; i++) {
                unitOf[i] = (int) (rest % m);
                rest /= m;
            }
            long total = 0;
            boolean feasible = true;
            for (int u = 0; u < m && feasible; u++) {
                int mask = 0;
                long load = 0;
                for (int i = 0; i < n; i++) {
                    if (unitOf[i] == u) {
                        mask |= 1 << i;
                        load += instance.load(customers.get(i));
                    }
                }
                if (mask == 0) {
                    continue;
                }
                feasible = load <= instance.fleet().get(u).getCapacity();
                final int subset = mask;
                total += routes.computeIfAbsent(subset, s -> {
                    List<TestNode> members = new ArrayList<>();
                    for (int i = 0; i < n; i++) {
                        if ((s & (1 << i)) != 0) {
                            members.add(customers.get(i));
                        }
                    }
                    return oracle.cheapestRoute(instance.origin(), members, instance.destination());
                });
            }
            if (feasible) {
                best = Math.min(best, total);
            }
        }
        return best;
    }

    @Test
    void anInstanceTheFleetCannotServeHasNoOptimum() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.UNIFORM, 1, 5);
        BenchmarkInstance tooSmall = new BenchmarkInstance(instance.family(), 1, instance.origin(),
                instance.destination(), instance.customers(),
                List.of(new TestTrackable("T0", 2), new TestTrackable("T1", 2)), null, false);

        assertThat(ExactSolver.optimum(tooSmall)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void singleCustomerIsTheRoundTrip() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.ASYMMETRIC, 3, 1);
        TestNode customer = instance.customers().getFirst();

        assertThat(ExactSolver.optimum(instance)).isEqualTo(instance.edgeCost(instance.origin(), customer)
                + instance.edgeCost(customer, instance.destination()));
    }

    @Test
    void rejectsInstancesTooLargeToEnumerate() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.UNIFORM, 1, ExactSolver.MAX_CUSTOMERS + 1);

        assertThatThrownBy(() -> ExactSolver.optimum(instance)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @EnumSource(value = Family.class, names = {"UNIFORM", "GEOGRAPHICAL", "ASYMMETRIC", "MIXED", "DEMAND"})
    void noHeuristicSolutionIsCheaperThanTheOptimum(Family family) {
        for (long seed = 1; seed <= 5; seed++) {
            BenchmarkInstance instance = InstanceFamilies.generate(family, seed, 8);
            MatrixCostCalculation calculation = instance.calculation();
            List<TestPlan> plans = new ModelClarkeWright(calculation, instance.assignment(false),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), instance.destination(),
                    OptimizationType.NO_RESTRICTION, instance.edgeCosts())
                    .plan(instance.origin(), instance.customers());
            SolutionValidator.Report report = SolutionValidator.validate(instance, plans, calculation);

            assertThat(report.violations()).as("%s: %s", instance.name(), report.messages()).isZero();
            if (report.unserved() == 0) {
                assertThat(instance.totalCost(plans)).as("%s", instance.name())
                        .isGreaterThanOrEqualTo(ExactSolver.optimum(instance));
            }
        }
    }

}
