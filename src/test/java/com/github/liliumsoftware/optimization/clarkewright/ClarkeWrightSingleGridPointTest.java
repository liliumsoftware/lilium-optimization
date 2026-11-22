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

package com.github.liliumsoftware.optimization.clarkewright;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that under {@link OptimizationType#LOCATION_ZONE} a sweep with a single (λ, β) combination is not run zone by
 * zone: each zone's sweep exists to choose the zone's combination, and with one candidate there is nothing to choose.
 * The plans are those of the full path, shown by forcing that path to make the same choice.
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightSingleGridPointTest {

    private static final int ZONES = 3;
    private static final Map<String, List<String>> NEIGHBOURS = Map.of("Z1", List.of("Z1", "Z2"),
            "Z2", List.of("Z2", "Z1"), "Z3", List.of("Z3"));

    private static Problems.Problem zoned(long seed) {
        Problems.Problem random = Problems.random(seed, 45, 0, 0, 3000);
        List<TestNode> customers = new ArrayList<>();
        for (TestNode customer : random.customers()) {
            customers.add(TestNode.customer(customer.getCode(), "Z" + (1 + customers.size() % ZONES), customer.getX(),
                    customer.getY(), customer.getDemand()));
        }
        List<TestTrackable> fleet = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            fleet.add(new TestTrackable("T" + i, 5 + i % 3));
        }
        return new Problems.Problem("zoned " + random.name(), random.origin(), null, customers, fleet);
    }

    private static ZoneSweepSpy construction(Problems.Problem problem, List<Double> lambdas, List<Double> betas,
            LambdaBeta forcedChoice) {
        MatrixCostCalculation calculation = problem.calculation(OptimizationType.LOCATION_ZONE, NEIGHBOURS);
        return new ZoneSweepSpy(calculation, problem.assignment(), lambdas, betas, forcedChoice);
    }

    @Test
    void aSingleCombinationSkipsTheSweepOfEveryZone() {
        Problems.Problem problem = zoned(1);
        ZoneSweepSpy oneLambda = construction(problem, List.of(1.0), List.of(), null);
        ZoneSweepSpy oneLambdaListedTwice = construction(problem, List.of(1.0, 1.0), List.of(), null);
        ZoneSweepSpy oneLambdaOneBeta = construction(problem, List.of(0.9, 0.9), List.of(0.5), null);
        ZoneSweepSpy twoLambdas = construction(problem, List.of(1.0, 1.4), List.of(), null);
        ZoneSweepSpy twoBetas = construction(problem, List.of(1.0), List.of(0.5, 1.0), null);

        for (ZoneSweepSpy single : List.of(oneLambda, oneLambdaListedTwice, oneLambdaOneBeta)) {
            List<TestPlan> plans = single.plan(problem.origin(), problem.customers());

            PlanInvariants.assertValidSolution(plans, problem.origin(), null, problem.customers());
            assertThat(single.sweeps).as("zone sweeps with one combination").hasValue(0);
        }
        for (ZoneSweepSpy several : List.of(twoLambdas, twoBetas)) {
            several.plan(problem.origin(), problem.customers());

            assertThat(several.sweeps).as("zone sweeps with two combinations").hasValue(ZONES);
        }
    }

    @Test
    void thePlansAreThoseOfTheZoneSweepsThatChooseTheSameCombination() {
        for (long seed = 1; seed <= 3; seed++) {
            Problems.Problem problem = zoned(seed);
            assertSameAsForcedSweep(problem, List.of(1.0), List.of(), List.of(1.0, 2.5), new LambdaBeta(1.0));
            assertSameAsForcedSweep(problem, List.of(0.9), List.of(0.5), List.of(0.9, 1.6),
                    new LambdaBeta(0.9, 0.5));
        }
    }

    /**
     * Compares the construction with the one combination {@code only} to a construction that sweeps
     * {@code widerLambdas} in every zone but is made to choose {@code only} each time.
     */
    private static void assertSameAsForcedSweep(Problems.Problem problem, List<Double> lambdas, List<Double> betas,
            List<Double> widerLambdas, LambdaBeta only) {
        ZoneSweepSpy single = construction(problem, lambdas, betas, null);
        ZoneSweepSpy swept = construction(problem, widerLambdas, betas, only);

        List<TestPlan> plans = single.plan(problem.origin(), problem.customers());
        List<TestPlan> sweptPlans = swept.plan(problem.origin(), problem.customers());

        assertThat(swept.sweeps).as("the reference really swept every zone").hasValue(ZONES);
        assertThat(single.sweeps).hasValue(0);
        assertThat(plans).as("%s with %s", problem.name(), only).hasSizeGreaterThan(ZONES).isEqualTo(sweptPlans);
    }

    /**
     * Clarke-Wright over {@link TestPlan}s, like {@code TestClarkeWright}, that counts the sweeps and can be told
     * which combination every sweep has to choose.
     */
    private static final class ZoneSweepSpy extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

        private final AtomicInteger sweeps = new AtomicInteger();
        private final LambdaBeta forcedChoice;

        private ZoneSweepSpy(MatrixCostCalculation calculation, TestAssignment assignment, List<Double> lambdas,
                List<Double> betas, LambdaBeta forcedChoice) {
            super(calculation, assignment, new TestTwoOpt(calculation, new AlwaysFeasibleChecker()),
                    OptimizationType.LOCATION_ZONE, lambdas, betas);
            this.forcedChoice = forcedChoice;
        }

        @Override
        protected List<PlanList<TestPlan>> getPlans(TestNode origin, List<TestNode> customers, List<TestPlan> plans) {
            sweeps.incrementAndGet();
            return super.getPlans(origin, customers, plans);
        }

        @Override
        protected PlanList<TestPlan> getBestPlans(List<PlanList<TestPlan>> plans) {
            if (forcedChoice == null) {
                return super.getBestPlans(plans);
            }
            return plans.stream().filter(p -> p.lambdaBeta().equals(forcedChoice)).findFirst().orElseThrow();
        }

        @Override
        protected Comparator<TestPlan> planComparator() {
            return Comparator.comparingLong(TestPlan::getCost).thenComparing(TestPlan::getCode);
        }

        @Override
        protected List<TestPlan> getInitialPlans(TestNode origin, List<TestNode> customers) {
            List<TestPlan> plans = new ArrayList<>();
            for (TestNode customer : customers) {
                plans.add(new TestPlan("cw-" + customer.getCode(), List.of(origin, customer), customer.getZone()));
            }
            return plans;
        }

        @Override
        protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
            return new TestPlan(plan.getCode(), nodes, plan.getZone());
        }

    }

}
