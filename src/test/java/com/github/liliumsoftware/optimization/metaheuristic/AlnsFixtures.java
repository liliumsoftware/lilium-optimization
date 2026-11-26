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
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared set-up of the ALNS tests: instances, start solutions and configured searches.
 */
final class AlnsFixtures {

    /**
     * The default parameters with 100 iterations, enough for small instances.
     */
    static final AlnsParameters PARAMETERS = AlnsParameters.defaults().withIterations(100, Integer.MAX_VALUE);

    private AlnsFixtures() {
    }

    /**
     * Twenty customers in a 200-wide square around a closed-tour depot, four vehicles of six seats.
     */
    static Problems.Problem problem(long seed) {
        return Problems.randomClosed(seed, 20, 4, 6, 200);
    }

    /**
     * Clarke-Wright with 2-opt, the usual start of an improvement run.
     */
    static List<TestPlan> clarkeWright(Problems.Problem problem, MatrixCostCalculation calculation,
            TestAssignment assignment) {
        return new ArrayList<>(new TestClarkeWright(calculation, assignment, new TestTwoOpt(calculation,
                new AlwaysFeasibleChecker()), problem.destination()).plan(problem.origin(), problem.customers()));
    }

    /**
     * A deliberately poor start: the customers in input order, cut into routes of {@code size}, with resources
     * assigned.
     */
    static List<TestPlan> chunked(Problems.Problem problem, TestAssignment assignment, int size) {
        List<TestPlan> plans = new ArrayList<>();
        List<TestNode> customers = problem.customers();
        for (int from = 0; from < customers.size(); from += size) {
            plans.add(problem.plan("r" + plans.size(), customers.subList(from, Math.min(customers.size(),
                    from + size))));
        }
        assertThat(assignment.assign(plans)).as("the start is assignable").isTrue();
        return plans;
    }

    /**
     * A search with a cheapest and a regret insertion limited to {@code capacity} customers per route.
     */
    static TestAlns alns(MatrixCostCalculation calculation, TestAssignment assignment, int capacity,
            LocalSearchAlgorithm<TestPlan> localSearch, AlnsParameters parameters) {
        return new TestAlns(calculation, assignment, localSearch, List.of(
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(capacity), false),
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(capacity), true)), parameters);
    }

    /**
     * {@link #alns(MatrixCostCalculation, TestAssignment, int, LocalSearchAlgorithm, AlnsParameters)} with 2-opt.
     */
    static TestAlns alns(MatrixCostCalculation calculation, TestAssignment assignment, int capacity,
            AlnsParameters parameters) {
        return alns(calculation, assignment, capacity, new TestTwoOpt(calculation, new AlwaysFeasibleChecker()),
                parameters);
    }

    /**
     * Every plan as {@code [code, resource, stop codes…]}, for comparing whole solutions.
     */
    static List<List<String>> routes(List<TestPlan> plans) {
        return plans.stream().map(plan -> {
            List<String> route = new ArrayList<>(List.of(plan.getCode(), String.valueOf(plan.getTrackable())));
            plan.getNodes().forEach(node -> route.add(node.getCode()));
            return route;
        }).toList();
    }

}
