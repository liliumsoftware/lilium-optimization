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

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.PARAMETERS;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.alns;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.chunked;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.clarkeWright;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.problem;
import static com.github.liliumsoftware.optimization.metaheuristic.AlnsFixtures.routes;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Result guarantees of {@link AbstractAlnsAlgorithm} through the {@code TestAlns} reference fixture: valid solutions
 * that serve exactly the input's customers and are never more expensive than the input by an independent cost oracle,
 * untouched caller plans, the trivial cases, and determinism for a seed.
 */
@Timeout(30)
class AlnsAlgorithmTest {

    // ---------------------------------------------------------------- validity and quality

    @Test
    void returnsAValidSolutionServingTheSameCustomersThatIsNeverMoreExpensive() {
        int improved = 0;
        for (long seed : new long[] {3, 11}) {
            Problems.Problem problem = problem(seed);
            MatrixCostCalculation calculation = problem.calculation();
            TestAssignment assignment = problem.assignment();
            List<TestPlan> plans = clarkeWright(problem, calculation, assignment);
            List<TestNode> served = PlanInvariants.customersOf(plans);
            final long before = PlanInvariants.referenceTotalCost(plans);

            List<TestPlan> result = alns(calculation, assignment, 6, PARAMETERS.withSeed(seed)).apply(plans);

            assertThat(result).isSameAs(plans);
            PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), served);
            PlanInvariants.assertEveryPlanHasTrackable(result);
            PlanInvariants.assertNoEmptyPlans(result);
            PlanInvariants.assertLibraryCostMatchesIndependentCost(result, calculation::calculateCost);
            long after = PlanInvariants.referenceTotalCost(result);
            assertThat(after).as("seed %d", seed).isLessThanOrEqualTo(before);
            if (after < before) {
                improved++;
            }
        }
        // Clarke-Wright with 2-opt is not a local optimum of destroy-and-repair on these instances
        assertThat(improved).isPositive();
    }

    @Test
    void aPoorStartIsImprovedIntoAValidSolution() {
        Problems.Problem problem = problem(1);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        final long before = PlanInvariants.referenceTotalCost(plans);

        List<TestPlan> result = alns(calculation, assignment, 6, PARAMETERS).apply(plans);

        PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
        PlanInvariants.assertEveryPlanHasTrackable(result);
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(before * 3 / 4);
    }

    @Test
    void theCallersPlanObjectsAreNeverModified() {
        Problems.Problem problem = problem(3);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        List<TestPlan> originals = List.copyOf(plans);
        List<TestPlan> snapshots = PlanInvariants.deepCopy(plans);

        List<TestPlan> result = alns(calculation, assignment, 6, PARAMETERS.withIterations(40, Integer.MAX_VALUE))
                .apply(plans);

        for (int i = 0; i < originals.size(); i++) {
            assertThat(originals.get(i).getNodes()).containsExactlyElementsOf(snapshots.get(i).getNodes());
            assertThat(originals.get(i).getTrackable()).isEqualTo(snapshots.get(i).getTrackable());
        }
        assertThat(PlanInvariants.referenceTotalCost(result)).isLessThan(PlanInvariants.referenceTotalCost(originals));
        for (TestPlan plan : result) {
            assertThat(originals).noneMatch(original -> original == plan);
        }
    }

    @Test
    void zeroIterationsReturnTheInputUnchanged() {
        Problems.Problem problem = problem(4);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = chunked(problem, assignment, 5);
        List<TestPlan> originals = List.copyOf(plans);
        LocalSearchAlgorithm<TestPlan> neverCalled = new LocalSearchAlgorithm<>() {
            @Override
            public TestPlan apply(TestPlan plan) {
                throw new AssertionError("no iteration may run");
            }
        };

        List<TestPlan> result = alns(calculation, assignment, 6, neverCalled, PARAMETERS.withIterations(0, 1))
                .apply(plans);

        assertThat(result).isSameAs(plans);
        assertThat(result).hasSize(originals.size());
        for (int i = 0; i < originals.size(); i++) {
            assertThat(result.get(i)).isSameAs(originals.get(i));
        }
    }

    @Test
    void plansWithoutRemovableCustomersAreReturnedUnchanged() {
        Problems.Problem problem = Problems.twoCustomers();
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> plans = new ArrayList<>(List.of(problem.plan("p", problem.customer("A"),
                problem.customer("B"))));
        assertThat(assignment.assign(plans)).isTrue();
        TestPlan only = plans.getFirst();

        List<TestPlan> result = alns(calculation, assignment, 10, PARAMETERS).pin(Set.of("A", "B")).apply(plans);

        assertThat(result).containsExactly(only);
        assertThat(result.getFirst()).isSameAs(only);
        assertThat(alns(calculation, assignment, 10, PARAMETERS).apply(new ArrayList<>())).isEmpty();
    }

    // ---------------------------------------------------------------- determinism

    @Test
    void theSameSeedGivesTheSameSolutionAndOtherSeedsMayDiffer() {
        Problems.Problem problem = problem(11);
        MatrixCostCalculation calculation = problem.calculation();
        Set<List<List<String>>> distinct = new HashSet<>();
        AlnsParameters brief = PARAMETERS.withIterations(40, Integer.MAX_VALUE);
        for (long seed = 1; seed <= 3; seed++) {
            TestAssignment assignment = problem.assignment();
            List<List<String>> first = routes(alns(calculation, assignment, 6, brief.withSeed(seed))
                    .apply(chunked(problem, assignment, 5)));
            TestAssignment again = problem.assignment();
            List<List<String>> second = routes(alns(calculation, again, 6, brief.withSeed(seed))
                    .apply(chunked(problem, again, 5)));
            assertThat(second).as("seed %d, second run", seed).isEqualTo(first);
            distinct.add(first);
        }
        assertThat(distinct).as("distinct solutions over three seeds").hasSizeGreaterThan(1);
    }

    @Test
    void judgingTheCostBeforeTheAssignmentGivesTheSameSolution() {
        Problems.Problem problem = problem(11);
        MatrixCostCalculation calculation = problem.calculation();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> start = chunked(problem, assignment, 5);
        AlnsParameters brief = PARAMETERS.withIterations(60, Integer.MAX_VALUE).withSeed(11);

        List<TestPlan> plain = alns(calculation, assignment, 6, brief).apply(PlanInvariants.deepCopyMutable(start));
        List<TestPlan> costFirst = alns(calculation, assignment, 6, brief).costFirst()
                .apply(PlanInvariants.deepCopyMutable(start));

        assertThat(routes(costFirst)).isEqualTo(routes(plain));
        assertThat(PlanInvariants.referenceTotalCost(plain)).isLessThan(PlanInvariants.referenceTotalCost(start));
    }

    @Test
    void anEdgeAdditiveCostGivesTheSameSolutionAsRecosting() {
        // The capability only changes how worst removal computes a saving, never its value.
        Problems.Problem problem = problem(11);
        MatrixCostCalculation recosting = problem.calculation();
        MatrixCostCalculation additive = problem.calculation().declareEdgeAdditive();
        TestAssignment assignment = problem.assignment();
        List<TestPlan> start = chunked(problem, assignment, 5);
        AlnsParameters worstOnly = PARAMETERS.withIterations(60, Integer.MAX_VALUE).withSeed(11)
                .withDestroyOperators(AlnsDestroyOperator.WORST);

        List<TestPlan> viaRecost = alns(recosting, assignment, 6, worstOnly)
                .apply(PlanInvariants.deepCopyMutable(start));
        List<TestPlan> viaEdges = alns(additive, assignment, 6, worstOnly)
                .apply(PlanInvariants.deepCopyMutable(start));

        assertThat(routes(viaEdges)).isEqualTo(routes(viaRecost));
        assertThat(PlanInvariants.referenceTotalCost(viaEdges)).isLessThan(PlanInvariants.referenceTotalCost(start));
    }

    // ---------------------------------------------------------------- acceptance

    @Test
    void improvementOnlyAcceptanceIsAlsoValidAndNeverWorse() {
        for (long seed : new long[] {3, 11}) {
            Problems.Problem problem = problem(seed);
            MatrixCostCalculation calculation = problem.calculation();
            TestAssignment assignment = problem.assignment();
            List<TestPlan> plans = clarkeWright(problem, calculation, assignment);
            List<TestNode> served = PlanInvariants.customersOf(plans);
            final long before = PlanInvariants.referenceTotalCost(plans);

            List<TestPlan> result = alns(calculation, assignment, 6, PARAMETERS.withSeed(seed)
                    .withAcceptance(AlnsAcceptance.IMPROVEMENT, 0, 1)).apply(plans);

            PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), served);
            assertThat(PlanInvariants.referenceTotalCost(result)).isLessThanOrEqualTo(before);
        }
    }

}
