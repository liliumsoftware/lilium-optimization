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

package com.github.liliumsoftware.optimization.integration;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The usage examples of the README, verbatim, so that they keep compiling and keep doing what the README says. If a
 * statement has to change here, change the README in the same commit.
 */
class ReadmeExampleTest {

    @Test
    void theReadmePipelineRunsAndTheNewOperatorsKeepTheRouteRule() {
        Problems.Problem problem = Problems.capacityConstrained();          // depot, customers, fleet
        MatrixCostCalculation calculation = problem.calculation();          // initializeCostMatrix(...) already called
        TestAssignment assignment = problem.assignment();

        // 1. Construct routes with Clarke-Wright, improving each merged route with 2-opt.
        List<TestPlan> plans = new ArrayList<>(new TestClarkeWright(calculation, assignment,
                new TestTwoOpt(calculation, new AlwaysFeasibleChecker()),
                problem.destination(), OptimizationType.NO_RESTRICTION)
                .plan(problem.origin(), problem.customers()));

        // 2. Improve between routes.
        TestInsertion insertion = new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
        plans = new ArrayList<>(new TestExchange(calculation, assignment, new RecostingLocalSearch(calculation),
                insertion, ExchangeRelocateType.SIMPLE, 4, 2, true).apply(plans));
        plans = new ArrayList<>(new TestRelocate(calculation, assignment, new RecostingLocalSearch(calculation),
                insertion, ExchangeRelocateType.TWO_OPT, 4, 2).apply(plans));
        plans = new ArrayList<>(new TestDestroyRepair(calculation, assignment, new RecostingLocalSearch(calculation),
                insertion, 2, 0).apply(plans));
        plans = new ArrayList<>(new TestMerge(calculation, assignment, new RecostingLocalSearch(calculation))
                .apply(plans));
        PlanInvariants.assertValidSolution(plans, problem.origin(), problem.destination(), problem.customers());
        final long descentCost = PlanInvariants.referenceTotalCost(plans);

        FeasibilityChecker<TestPlan> twoPerRoute = new MaxCustomersFeasibilityChecker(2);   // your route rule
        MatrixCostCalculation additive = problem.calculation().declareEdgeAdditive();      // cost = sum of matrix edges

        // Intra-route: 2-opt, then Or-opt (segments of up to 3 customers, also reversed).
        TestTwoOpt twoOpt = new TestTwoOpt(additive, twoPerRoute);
        TestOrOpt orOpt = new TestOrOpt(additive, twoPerRoute, 3, true);
        plans.replaceAll(plan -> orOpt.apply(twoOpt.apply(plan)));

        // Inter-route: 2-opt* tail exchange (each route keeps its depots), then relocate with the gate wired.
        plans = new ArrayList<>(new TestTwoOptStar(additive, assignment, twoOpt, twoPerRoute, 0).apply(plans));
        plans = new ArrayList<>(new TestRelocate(additive, assignment, twoOpt,
                new TestInsertion(additive, twoPerRoute, false), ExchangeRelocateType.SIMPLE, 4, 2)
                .withRouteFeasibility(twoPerRoute).apply(plans));

        // Metaheuristic: ALNS from the improved plan set, cheapest and regret insertion as repair operators.
        plans = new TestAlns(additive, assignment, twoOpt,
                List.of(new TestInsertion(additive, twoPerRoute, false),
                        new TestInsertion(additive, twoPerRoute, true)),
                AlnsParameters.defaults().withSeed(42).withIterations(500, 500)).apply(plans);

        PlanInvariants.assertValidSolution(plans, problem.origin(), problem.destination(), problem.customers());
        PlanInvariants.assertEveryPlanHasTrackable(plans);
        PlanInvariants.assertLibraryCostMatchesIndependentCost(plans, additive::calculateCost);
        assertThat(plans).allSatisfy(plan -> assertThat(plan.getCustomerCount()).isLessThanOrEqualTo(2));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isLessThanOrEqualTo(descentCost);
    }

}
