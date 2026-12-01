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

package com.github.liliumsoftware.optimization.merge;

import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.InterRouteOracle;
import com.github.liliumsoftware.optimization.support.InterRoutePlans;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the merge search stops: when no plan can absorb another one more cheaply. The merge runs to its fixed point on
 * seeded random instances (open and closed routes, a capacity that leaves room for some merges and forbids others),
 * and {@link InterRouteOracle#improvingMerge} then tries every ordered pair by brute force, building the concatenation
 * itself and costing it from the coordinates. With a real 2-opt as the local search the merged route is judged after
 * it has been improved, which can only make it cheaper, so a concatenation that pays as it stands must have been taken
 * as well.
 */
class MergeLocalOptimumTest {

    private static final int SEEDS = 24;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void mergeStopsWhereNoPlanCanAbsorbAnotherMoreCheaply(boolean realTwoOpt) {
        int notOptimalAtTheStart = 0;
        int fewerPlans = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            int customers = 9 + (int) (seed % 5);
            int seats = 4 + (int) (seed % 3);
            int planCount = (customers + seats - 1) / seats + 2;
            Problems.Problem open = Problems.random(seed, customers, planCount, seats, 200);
            Problems.Problem problem = seed % 2 == 0 ? InterRoutePlans.closed(open) : open;
            MatrixCostCalculation calculation = problem.calculation();
            TestAssignment assignment = problem.assignment();
            List<TestPlan> start = InterRoutePlans.random(problem, seed, planCount, seats, assignment);
            final List<TestPlan> snapshot = PlanInvariants.deepCopy(start);
            final long before = PlanInvariants.referenceTotalCost(start);
            notOptimalAtTheStart += InterRouteOracle.improvingMerge(start, seats) == null ? 0 : 1;
            LocalSearchAlgorithm<TestPlan> localSearch = realTwoOpt
                    ? new TestTwoOpt(calculation, new AlwaysFeasibleChecker()) : new NoOpLocalSearch();

            List<TestPlan> result = new TestMerge(calculation, assignment, localSearch).apply(new ArrayList<>(start));

            assertThat(InterRouteOracle.improvingMerge(result, seats)).as("%s", problem.name()).isNull();
            PlanInvariants.assertValidSolution(result, problem.origin(), problem.destination(), problem.customers());
            PlanInvariants.assertEveryPlanHasTrackable(result);
            PlanInvariants.assertNoEmptyPlans(result);
            assertThat(PlanInvariants.referenceTotalCost(result)).as("%s: never worse", problem.name())
                    .isLessThanOrEqualTo(before);
            Set<String> codes = new HashSet<>();
            result.forEach(plan -> assertThat(codes.add(plan.getCode())).as("unique plan code").isTrue());
            assertThat(start).as("%s: the caller's plan objects", problem.name()).isEqualTo(snapshot);
            fewerPlans += result.size() < start.size() ? 1 : 0;
        }
        // Not vacuous: most starts have a merge that pays, and the search takes it.
        assertThat(notOptimalAtTheStart).as("starts with an improving merge").isGreaterThan(SEEDS / 2);
        assertThat(fewerPlans).as("runs that merged").isEqualTo(notOptimalAtTheStart);
    }

}
