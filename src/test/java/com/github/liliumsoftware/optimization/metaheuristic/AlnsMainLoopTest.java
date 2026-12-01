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

import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.random.RandomGenerator;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.chunked;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The bookkeeping of the main loop of {@link AbstractAlnsAlgorithm}, observed from outside through recording
 * operators: how many customers an iteration removes, when a run without improvement stops, that the adaptive weights
 * of the destroy and the repair operators are fed with the scores and updated at the end of every segment, and that the
 * temperature falls.
 *
 * <p>The instance has room to spare (four vehicles of ten seats for twenty customers), so a working repair always
 * reinserts everything and the resource assignment never refuses.
 */
@Timeout(60)
class AlnsMainLoopTest {

    private static final int CAPACITY = 10;

    /**
     * Hot enough to accept every candidate, and never cooled.
     */
    private static final AlnsParameters ALWAYS_ACCEPTING = AlnsParameters.defaults()
            .withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 1e6, 1);

    @Test
    void anIterationRemovesACountWithinTheConfiguredBounds() {
        // 20 removable customers: lower = ceil(0.1 * 20) = 2, upper = min(floor(0.3 * 20), 4) = 4
        Recording run = new Recording(ALWAYS_ACCEPTING.withIterations(200, Integer.MAX_VALUE)
                .withRemoval(0.1, 0.3, 4).withDestroyOperators(AlnsDestroyOperator.RANDOM)).withoutWorkingRepair();

        run.apply();

        assertThat(run.failing.removedPerBatch).as("one repair call per iteration").hasSize(200);
        assertThat(run.failing.removedPerBatch).as("random removal takes exactly the drawn count")
                .containsOnly(2, 3, 4).contains(2, 3, 4);
    }

    @Test
    void theRunStopsAfterTheConfiguredIterationsWithoutImprovement() {
        // the only repair reinserts nothing, so no iteration yields a candidate, let alone a new best
        Recording run = new Recording(ALWAYS_ACCEPTING.withIterations(100, 7)
                .withDestroyOperators(AlnsDestroyOperator.RANDOM)).withoutWorkingRepair();
        List<List<String>> before = AlnsFixtures.routes(run.plans);

        List<TestPlan> result = run.apply();

        assertThat(run.failing.removedPerBatch).as("iterations run").hasSize(7);
        assertThat(AlnsFixtures.routes(result)).as("the input comes back").isEqualTo(before);
    }

    @Test
    void aDestroyOperatorThatNeverScoresLosesItsWeightAtTheEndOfItsSegment() {
        // Route removal is rigged to remove nothing, so its iterations score 0; random removal is always repaired and
        // accepted, so it scores at least the accepted score. With reaction factor 1 and segments of one iteration
        // the first use of route removal takes its weight to 0 for good.
        AlnsParameters parameters = ALWAYS_ACCEPTING.withIterations(300, Integer.MAX_VALUE).withRemoval(0.05, 0.1, 2)
                .withDestroyOperators(AlnsDestroyOperator.RANDOM, AlnsDestroyOperator.ROUTE);

        Recording adaptive = new Recording(parameters.withAdaptation(1, 1, 33, 9, 13)).withoutFailingRepair()
                .disarm(AlnsDestroyOperator.ROUTE);
        adaptive.apply();
        Recording fixed = new Recording(parameters.withAdaptation(1, 0, 33, 9, 13)).withoutFailingRepair()
                .disarm(AlnsDestroyOperator.ROUTE);
        fixed.apply();

        assertThat(adaptive.destroyCalls.get(AlnsDestroyOperator.ROUTE)).as("adaptive: at most its first use")
                .isLessThanOrEqualTo(1);
        assertThat(adaptive.destroyCalls.get(AlnsDestroyOperator.RANDOM)).isGreaterThanOrEqualTo(299);
        assertThat(fixed.destroyCalls.get(AlnsDestroyOperator.ROUTE)).as("fixed weights: about every second iteration")
                .isBetween(100, 200);
    }

    @Test
    void aDestroyOperatorKeepsItsWeightUntilItsSegmentEnds() {
        // segments of 50 iterations: the weights are still equal throughout the first segment
        AlnsParameters parameters = ALWAYS_ACCEPTING.withIterations(50, Integer.MAX_VALUE).withRemoval(0.05, 0.1, 2)
                .withDestroyOperators(AlnsDestroyOperator.RANDOM, AlnsDestroyOperator.ROUTE)
                .withAdaptation(50, 1, 33, 9, 13);
        Recording firstSegment = new Recording(parameters).withoutFailingRepair().disarm(AlnsDestroyOperator.ROUTE);
        firstSegment.apply();
        Recording twoSegments = new Recording(parameters.withIterations(100, Integer.MAX_VALUE))
                .withoutFailingRepair().disarm(AlnsDestroyOperator.ROUTE);
        twoSegments.apply();

        int inFirstSegment = firstSegment.destroyCalls.get(AlnsDestroyOperator.ROUTE);
        assertThat(inFirstSegment).as("equal weights within the first segment").isBetween(10, 40);
        assertThat(twoSegments.destroyCalls.get(AlnsDestroyOperator.ROUTE)).as("weight 0 from the second segment on")
                .isEqualTo(inFirstSegment);
    }

    @Test
    void aRepairOperatorThatNeverScoresLosesItsWeightAtTheEndOfItsSegment() {
        // repairs: [failing, working]; the failing one reinserts nothing, so its iterations score 0
        AlnsParameters parameters = ALWAYS_ACCEPTING.withIterations(300, Integer.MAX_VALUE).withRemoval(0.05, 0.1, 2)
                .withDestroyOperators(AlnsDestroyOperator.RANDOM);

        Recording adaptive = new Recording(parameters.withAdaptation(1, 1, 33, 9, 13));
        adaptive.apply();
        Recording fixed = new Recording(parameters.withAdaptation(1, 0, 33, 9, 13));
        fixed.apply();

        assertThat(adaptive.failing.removedPerBatch.size()).as("adaptive: at most its first use")
                .isLessThanOrEqualTo(1);
        assertThat(adaptive.working.removedPerBatch.size()).isGreaterThanOrEqualTo(299);
        assertThat(fixed.failing.removedPerBatch.size()).as("fixed weights: about every second iteration")
                .isBetween(100, 200);
    }

    @Test
    void theTemperatureFallsSoLateIterationsRarelyAccept() {
        // Both runs start so hot that every repaired candidate is accepted. Halved every iteration, the temperature
        // is below one cost unit after about 40 iterations: from then on only candidates that are no more expensive
        // are accepted, which is rare for a random removal of six to ten customers (measured: 19 of the last 200
        // iterations). Never cooled, every iteration that changes a route is accepted to the end (189 of 200).
        AlnsParameters parameters = AlnsParameters.defaults().withIterations(300, Integer.MAX_VALUE)
                .withRemoval(0.3, 0.5, 10).withDestroyOperators(AlnsDestroyOperator.RANDOM);
        Recording cooled = new Recording(parameters.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 1e6, 0.5))
                .withoutFailingRepair();
        final long before = PlanInvariants.referenceTotalCost(cooled.plans);
        final List<TestPlan> result = cooled.apply();
        Recording hot = new Recording(parameters.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 1e6, 1))
                .withoutFailingRepair();
        hot.apply();

        int hotLate = hot.acceptedIterations.tailSet(101).size();
        int cooledLate = cooled.acceptedIterations.tailSet(101).size();
        assertThat(hotLate).as("accepted after iteration 100, never cooled").isGreaterThan(150);
        assertThat(cooledLate).as("accepted after iteration 100, cooled").isLessThan(hotLate / 3);
        assertThat(PlanInvariants.referenceTotalCost(result)).as("never worse than the input")
                .isLessThanOrEqualTo(before);
    }

    /**
     * One ALNS run on a chunked start (four routes of five) with a failing repair (reinserts nothing) and a working
     * one, recording the destroy operators used, the customers each repair was handed and the iterations in which a
     * candidate with a changed route was accepted (the route gate is only asked for those).
     */
    private static final class Recording {

        private final Problems.Problem problem = Problems.randomClosed(3, 20, 4, CAPACITY, 200);
        private final MatrixCostCalculation calculation = problem.calculation();
        private final TestAssignment assignment = problem.assignment();
        private final List<TestPlan> plans = chunked(problem, assignment, 5);
        private final Map<AlnsDestroyOperator, Integer> destroyCalls = new EnumMap<>(AlnsDestroyOperator.class);
        private final RecordingInsertion failing = new RecordingInsertion(calculation, false);
        private final RecordingInsertion working = new RecordingInsertion(calculation, true);
        private final TreeSet<Integer> acceptedIterations = new TreeSet<>();
        private final AlnsParameters parameters;
        private boolean withFailingRepair = true;
        private boolean withWorkingRepair = true;
        private AlnsDestroyOperator disarmed;
        private int iteration;

        private Recording(AlnsParameters parameters) {
            this.parameters = parameters;
            for (AlnsDestroyOperator operator : AlnsDestroyOperator.values()) {
                destroyCalls.put(operator, 0);
            }
        }

        /**
         * Makes {@code operator} remove nothing.
         */
        private Recording disarm(AlnsDestroyOperator operator) {
            this.disarmed = operator;
            return this;
        }

        private Recording withoutFailingRepair() {
            this.withFailingRepair = false;
            return this;
        }

        private Recording withoutWorkingRepair() {
            this.withWorkingRepair = false;
            return this;
        }

        private List<TestPlan> apply() {
            List<AbstractInsertionAlgorithm<TestPlan, TestNode, ?>> repairs = new ArrayList<>();
            if (withFailingRepair) {
                repairs.add(failing);
            }
            if (withWorkingRepair) {
                repairs.add(working);
            }
            return new AbstractAlnsAlgorithm<TestPlan, TestNode>(calculation, assignment, new NoOpLocalSearch(),
                    repairs, parameters) {

                @Override
                protected List<TestNode> destroy(AlnsDestroyOperator operator, List<TestPlan> current, int count,
                        RandomGenerator random) {
                    iteration++;
                    destroyCalls.merge(operator, 1, Integer::sum);
                    return operator == disarmed ? new ArrayList<>() : super.destroy(operator, current, count, random);
                }

                @Override
                protected boolean isRouteFeasible(TestPlan plan) {
                    acceptedIterations.add(iteration);
                    return true;
                }
            }.apply(plans);
        }

    }

    /**
     * Cheapest insertion that records the size of every batch it is handed and, unless {@code working}, reinserts
     * nothing.
     */
    private static final class RecordingInsertion extends TestInsertion {

        private final List<Integer> removedPerBatch = new ArrayList<>();
        private final boolean working;

        private RecordingInsertion(MatrixCostCalculation calculation, boolean working) {
            super(calculation, new MaxCustomersFeasibilityChecker(CAPACITY), false);
            this.working = working;
        }

        @Override
        public List<TestNode> insert(List<TestPlan> plans, List<TestNode> customers, int... index) {
            removedPerBatch.add(customers.size());
            return working ? super.insert(plans, customers, index) : new ArrayList<>();
        }

    }

}
