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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.InterRouteOracle;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the improvement searches stop: at a true local optimum of their own neighbourhood. Each search runs to its
 * fixed point on seeded random instances (open and closed routes, a capacity that binds, chains of one to three
 * stops), and {@link InterRouteOracle} then enumerates every move of that neighbourhood by brute force, with its own
 * move construction and the coordinate-based cost oracle: none may still lower the total cost while keeping every
 * plan within the fleet's capacity. A search that stops early, skips an orientation, a slot or a chain length, or
 * mis-costs a move leaves such a move behind.
 *
 * <p>Alongside, every result must be a valid solution that is no worse than the start, and the caller's plan objects
 * must be untouched. The neighbour limit is set beyond the number of nodes, so it prunes nothing.
 */
class InterRouteLocalOptimumTest {

    private static final int SEEDS = 8;
    private static final int ALL = 1_000;

    // ---------------------------------------------------------------- relocate

    @ParameterizedTest
    @EnumSource(value = ExchangeRelocateType.class, names = {"SIMPLE", "TWO_OPT"})
    void relocateStopsWhereNoRelocationImproves(ExchangeRelocateType type) {
        int notOptimalAtTheStart = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Instance instance = instance(seed);
            notOptimalAtTheStart += InterRouteOracle.improvingRelocation(instance.start, instance.chain,
                    instance.seats) == null ? 0 : 1;
            List<TestPlan> plans = instance.callersList();

            List<TestPlan> result = new TestRelocate(instance.calculation, instance.assignment,
                    new NoOpLocalSearch(), instance.insertion, type, ALL, instance.chain).apply(plans);

            assertThat(InterRouteOracle.improvingRelocation(result, instance.chain, instance.seats))
                    .as("%s, %s", instance.problem.name(), type).isNull();
            instance.assertSound(result);
        }
        assertThat(notOptimalAtTheStart).as("starts the search had to improve").isGreaterThan(SEEDS * 3 / 4);
    }

    // ---------------------------------------------------------------- exchange

    @ParameterizedTest
    @CsvSource({"SIMPLE, false", "SIMPLE, true", "TWO_OPT, false", "TWO_OPT, true"})
    void exchangeStopsWhereNoExchangeImproves(ExchangeRelocateType type, boolean cross) {
        int notOptimalAtTheStart = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Instance instance = instance(seed);
            notOptimalAtTheStart += InterRouteOracle.improvingExchange(instance.start, instance.chain, cross,
                    instance.seats) == null ? 0 : 1;
            List<TestPlan> plans = instance.callersList();

            List<TestPlan> result = new TestExchange(instance.calculation, instance.assignment,
                    new NoOpLocalSearch(), instance.insertion, type, ALL, instance.chain, cross).apply(plans);

            assertThat(InterRouteOracle.improvingExchange(result, instance.chain, cross, instance.seats))
                    .as("%s, %s, cross=%s", instance.problem.name(), type, cross).isNull();
            assertThat(result).as("an exchange never changes the number of plans").hasSameSizeAs(instance.start);
            instance.assertSound(result);
        }
        assertThat(notOptimalAtTheStart).as("starts the search had to improve").isGreaterThan(SEEDS * 3 / 4);
    }

    // ---------------------------------------------------------------- with a real 2-opt

    @Test
    void withARealTwoOptTheSearchesStopInALocalOptimumOfTheMoveAndOfTheTwoOpt() {
        // TWO_OPT judges a spliced candidate after the 2-opt has improved both plans, which can only make a candidate
        // cheaper: a plain splice that lowers the cost is therefore accepted as well, and at the fixed point none is
        // left. Every plan has been through the 2-opt (the start has, too), so no reversal improves either.
        for (long seed = 1; seed <= SEEDS / 2; seed++) {
            Instance instance = instance(seed);
            LocalSearchAlgorithm<TestPlan> twoOpt = new TestTwoOpt(instance.calculation, new AlwaysFeasibleChecker());
            instance.start.replaceAll(twoOpt::apply);
            instance.snapshot = PlanInvariants.deepCopy(instance.start);
            instance.before = PlanInvariants.referenceTotalCost(instance.start);
            assertThat(InterRouteOracle.improvingReversal(instance.start)).as("2-opt of the start").isNull();

            List<TestPlan> relocated = new TestRelocate(instance.calculation, instance.assignment, twoOpt,
                    instance.insertion, ExchangeRelocateType.TWO_OPT, ALL, instance.chain)
                    .apply(instance.callersList());

            assertThat(InterRouteOracle.improvingRelocation(relocated, instance.chain, instance.seats))
                    .as("%s, relocate", instance.problem.name()).isNull();
            assertThat(InterRouteOracle.improvingReversal(relocated)).as("%s, relocate", instance.problem.name())
                    .isNull();
            instance.assertSound(relocated);

            List<TestPlan> exchanged = new TestExchange(instance.calculation, instance.assignment, twoOpt,
                    instance.insertion, ExchangeRelocateType.TWO_OPT, ALL, instance.chain, true)
                    .apply(instance.callersList());

            assertThat(InterRouteOracle.improvingExchange(exchanged, instance.chain, true, instance.seats))
                    .as("%s, exchange", instance.problem.name()).isNull();
            assertThat(InterRouteOracle.improvingReversal(exchanged)).as("%s, exchange", instance.problem.name())
                    .isNull();
            instance.assertSound(exchanged);
        }
    }

    // ---------------------------------------------------------------- destroy-repair

    @Test
    void destroyRepairStopsWhereNoChainOfAnyPlanCanBeRepairedCheaper() {
        int notOptimalAtTheStart = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Instance instance = instance(seed);
            notOptimalAtTheStart += InterRouteOracle.improvingDestroy(instance.start, instance.chain, instance.seats,
                    instance.insertion) == null ? 0 : 1;
            List<TestPlan> plans = instance.callersList();

            List<TestPlan> result = new TestDestroyRepair(instance.calculation, instance.assignment,
                    new NoOpLocalSearch(), instance.insertion, instance.chain, 0).apply(plans);

            assertThat(InterRouteOracle.improvingDestroy(result, instance.chain, instance.seats, instance.insertion))
                    .as("%s", instance.problem.name()).isNull();
            instance.assertSound(result);
        }
        assertThat(notOptimalAtTheStart).as("starts the search had to improve").isGreaterThan(SEEDS * 3 / 4);
    }

    // ---------------------------------------------------------------- instances

    /**
     * Eight to eleven customers dealt out at random to plans of at most {@code seats} (four to six) customers, open
     * for odd seeds and closed for even ones, with a fleet of as many {@code seats}-seat units as there are plans.
     */
    private static Instance instance(long seed) {
        int customers = 8 + (int) (seed % 4);
        int seats = 4 + (int) (seed % 3);
        int planCount = (customers + seats - 1) / seats + 1;
        Problems.Problem open = Problems.random(seed, customers, planCount, seats, 200);
        Problems.Problem problem = seed % 2 == 0 ? InterRoutePlans.closed(open) : open;
        TestAssignment assignment = problem.assignment();
        MatrixCostCalculation calculation = problem.calculation();
        return new Instance(problem, calculation, assignment,
                new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                InterRoutePlans.random(problem, seed, planCount, seats, assignment), seats, 1 + (int) (seed % 3));
    }

    /**
     * One seeded instance with its collaborators, the starting plans and a snapshot of them.
     */
    private static final class Instance {

        private final Problems.Problem problem;
        private final MatrixCostCalculation calculation;
        private final TestAssignment assignment;
        private final TestInsertion insertion;
        private final List<TestPlan> start;
        private final int seats;
        private final int chain;
        private List<TestPlan> snapshot;
        private long before;

        private Instance(Problems.Problem problem, MatrixCostCalculation calculation, TestAssignment assignment,
                TestInsertion insertion, List<TestPlan> start, int seats, int chain) {
            this.problem = problem;
            this.calculation = calculation;
            this.assignment = assignment;
            this.insertion = insertion;
            this.start = start;
            this.seats = seats;
            this.chain = chain;
            this.snapshot = PlanInvariants.deepCopy(start);
            this.before = PlanInvariants.referenceTotalCost(start);
        }

        /**
         * A new list holding the very plan objects of the start: what a caller passes in, and what must come back
         * unmodified.
         */
        private List<TestPlan> callersList() {
            return new ArrayList<>(start);
        }

        private void assertSound(List<TestPlan> result) {
            PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
            PlanInvariants.assertEveryPlanHasTrackable(result);
            PlanInvariants.assertNoEmptyPlans(result);
            assertThat(PlanInvariants.referenceTotalCost(result)).as("%s: never worse than the start", problem.name())
                    .isLessThanOrEqualTo(before);
            Set<String> codes = new HashSet<>();
            result.forEach(plan -> assertThat(codes.add(plan.getCode())).as("plan code %s is unique", plan.getCode())
                    .isTrue());
            assertThat(start).as("%s: the caller's plan objects", problem.name()).isEqualTo(snapshot);
        }
    }

}
