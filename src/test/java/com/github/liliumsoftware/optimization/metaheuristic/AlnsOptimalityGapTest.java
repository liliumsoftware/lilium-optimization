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

package com.github.liliumsoftware.optimization.metaheuristic;

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.alns;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * ALNS after Clarke-Wright with 2-opt against the existing descent pipeline (Clarke-Wright with 2-opt, exchange,
 * relocate, destroy-repair) and against the brute-force optimum of tiny capacitated instances (five to seven customers,
 * Manhattan distances, closed tours; {@link MatrixOracle#cheapestPartition}), on the instances of
 * {@code ClarkeWrightOptimalityGapTest}.
 *
 * <p>Asserted is only what is guaranteed: valid solutions, ALNS never more expensive than its input, and nothing
 * cheaper than the optimum. Measured on 120 seeds (every customer served in all of them; default parameters except a
 * start temperature control of 5 % and cooling to 0.2 % of the start temperature over the run): Clarke-Wright with
 * 2-opt is optimal in 92, the pipeline in 110, ALNS with 150 iterations in 116 and with 200 iterations in 117 (total
 * cost 46 196, 45 776, 45 626 and 45 606 against an optimum of 45 566). ALNS was cheaper than the pipeline on 7
 * instances and more expensive on 1 (150 iterations) or none (200 iterations). With 5 to 25 % removal (one customer per
 * iteration on these sizes) ALNS reached only 97 and was more expensive than the pipeline 13 times, which is why the
 * defaults remove up to 40 % (one or two customers here). The test runs the first 20 seeds with 150 iterations
 * (optimal: start 15, pipeline 18, ALNS 20; ALNS cheaper than the pipeline twice, never more expensive).
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AlnsOptimalityGapTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode DEPOT = TestNode.destination("Z", 0, 0);
    private static final int ITERATIONS = 150;

    private static List<TestPlan> pipeline(MatrixCostCalculation calculation, TestAssignment assignment,
            List<TestPlan> start) {
        List<TestPlan> plans = PlanInvariants.deepCopyMutable(start);
        plans = new ArrayList<>(new TestExchange(calculation, assignment, twoOpt(calculation), insertion(calculation),
                ExchangeRelocateType.SIMPLE, 5, 2, true).apply(plans));
        plans = new ArrayList<>(new TestRelocate(calculation, assignment, twoOpt(calculation), insertion(calculation),
                ExchangeRelocateType.SIMPLE, 5, 2).apply(plans));
        return new TestDestroyRepair(calculation, assignment, twoOpt(calculation), insertion(calculation), 2, 0)
                .apply(plans);
    }

    private static TestTwoOpt twoOpt(MatrixCostCalculation calculation) {
        return new TestTwoOpt(calculation, new AlwaysFeasibleChecker());
    }

    private static TestInsertion insertion(MatrixCostCalculation calculation) {
        return new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
    }

    @Test
    void alnsIsNeverWorseThanItsInputAndNeverBeatsTheOptimum() {
        int complete = 0;
        int[] optimal = new int[3];
        int cheaperThanPipeline = 0;
        int dearerThanPipeline = 0;
        for (long seed = 1; seed <= 20; seed++) {
            Random random = new Random(seed);
            int customerCount = 5 + random.nextInt(3);
            int capacity = 2 + random.nextInt(3);
            final int vehicles = (customerCount + capacity - 1) / capacity + random.nextInt(2);
            List<TestNode> customers = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                customers.add(TestNode.customer("C" + i, random.nextInt(101) - 50, random.nextInt(101) - 50, 1));
            }
            List<TestNode> nodes = new ArrayList<>(List.of(ORIGIN, DEPOT));
            nodes.addAll(customers);
            long[][] costs = new long[nodes.size()][nodes.size()];
            for (int i = 0; i < nodes.size(); i++) {
                for (int j = 0; j < nodes.size(); j++) {
                    costs[i][j] = nodes.get(i).manhattanTo(nodes.get(j));
                }
            }
            final MatrixOracle oracle = new MatrixOracle(nodes, costs);
            MatrixCostCalculation calculation = new MatrixCostCalculation();
            calculation.initializeCostMatrix(nodes);
            TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("T", capacity, vehicles, false)));
            List<TestPlan> start = new ArrayList<>(new TestClarkeWright(calculation, assignment, twoOpt(calculation),
                    DEPOT).plan(ORIGIN, customers));
            if (PlanInvariants.customersOf(start).size() != customerCount) {
                continue;
            }
            complete++;

            List<TestPlan> descent = pipeline(calculation, assignment, start);
            List<TestPlan> alns = alns(calculation, assignment, capacity, twoOpt(calculation),
                    AlnsParameters.defaults().withSeed(seed).withIterations(ITERATIONS, Integer.MAX_VALUE)
                            .withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 0.05,
                                    AlnsParameters.geometricCoolingRate(0.002, ITERATIONS)))
                    .apply(PlanInvariants.deepCopyMutable(start));

            PlanInvariants.assertValidSolution(alns, ORIGIN, DEPOT, customers);
            PlanInvariants.assertEveryPlanHasTrackable(alns);
            long optimum = oracle.cheapestPartition(ORIGIN, customers, DEPOT, vehicles, capacity);
            long startCost = PlanInvariants.referenceTotalCost(start);
            long descentCost = PlanInvariants.referenceTotalCost(descent);
            long alnsCost = PlanInvariants.referenceTotalCost(alns);
            assertThat(alnsCost).as("seed %d: never worse than the input", seed).isLessThanOrEqualTo(startCost);
            assertThat(alnsCost).as("seed %d: never below the optimum", seed).isGreaterThanOrEqualTo(optimum);
            assertThat(descentCost).as("seed %d: never below the optimum", seed).isGreaterThanOrEqualTo(optimum);
            optimal[0] += startCost == optimum ? 1 : 0;
            optimal[1] += descentCost == optimum ? 1 : 0;
            optimal[2] += alnsCost == optimum ? 1 : 0;
            cheaperThanPipeline += alnsCost < descentCost ? 1 : 0;
            dearerThanPipeline += alnsCost > descentCost ? 1 : 0;
        }
        // The counts are reported (see the class description), not required.
        assertThat(complete).as("instances with every customer served; optimal: start %d, pipeline %d, ALNS %d;"
                        + " ALNS cheaper than the pipeline %d, dearer %d", optimal[0], optimal[1], optimal[2],
                cheaperThanPipeline, dearerThanPipeline).isEqualTo(20);
    }

}
