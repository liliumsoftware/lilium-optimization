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

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;

import java.util.ArrayList;
import java.util.List;

/**
 * The algorithm configurations the benchmarks and the quality report share, so both measure the same thing. Every
 * method builds fresh algorithm instances (the cancel/interrupt flags of an instance are never reset) and returns a
 * list it owns.
 */
public final class Algorithms {

    /**
     * Nearest neighbours an exchange/relocate move may target.
     */
    public static final int NEIGHBORS = 5;
    /**
     * Longest customer segment an inter-route move carries.
     */
    public static final int CHAIN = 2;

    private Algorithms() {
    }

    /**
     * The closed-tour 2-opt every benchmark uses as its local search.
     *
     * @param calculation the cost model
     * @return a fresh 2-opt
     */
    public static LocalSearchAlgorithm<TestPlan> twoOpt(MatrixCostCalculation calculation) {
        return new TestTwoOpt(calculation, new AlwaysFeasibleChecker());
    }

    /**
     * Clarke-Wright with the classic saving (λ = 1), one customer pool, the given local search.
     *
     * @param problem     the instance
     * @param calculation its initialized cost model
     * @param localSearch the local search applied to merged routes
     * @return the constructed plans
     */
    public static List<TestPlan> clarkeWright(Problems.Problem problem, MatrixCostCalculation calculation,
            LocalSearchAlgorithm<TestPlan> localSearch) {
        return new ArrayList<>(configured(new TestClarkeWright(calculation, problem.assignment(), localSearch,
                problem.destination(), OptimizationType.NO_RESTRICTION)).plan(problem.origin(), problem.customers()));
    }

    /**
     * Applies the {@code lilium.singleWalk} system property: when it is {@code true} the construction walks the savings
     * once, as releases before 3.2.0 did, so that its solutions can be compared with theirs. The switch is looked up
     * reflectively because the same harness is compiled against those releases, whose fixture does not have it.
     *
     * @param clarkeWright the construction to configure
     * @return {@code clarkeWright}
     */
    public static TestClarkeWright configured(TestClarkeWright clarkeWright) {
        if (Boolean.getBoolean("lilium.singleWalk")) {
            try {
                TestClarkeWright.class.getMethod("singleWalk").invoke(clarkeWright);
            } catch (NoSuchMethodException e) {
                // a release that only knows the single walk
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return clarkeWright;
    }

    /**
     * Applies the {@code lilium.costFirst} system property: when it is {@code true} the exchange or relocate search
     * judges a candidate by cost before re-assigning the fleet
     * ({@code AbstractExchangeRelocateAlgorithm#isCostIndependentOfResources}), which is valid for these fixtures
     * because their cost does not depend on the vehicle. Looked up reflectively, like {@link #configured}, so the
     * harness also compiles against releases without the switch.
     *
     * @param <A>       the algorithm type
     * @param algorithm the exchange or relocate fixture to configure
     * @return {@code algorithm}
     */
    public static <A> A costFirst(A algorithm) {
        if (Boolean.getBoolean("lilium.costFirst")) {
            try {
                algorithm.getClass().getMethod("costFirst").invoke(algorithm);
            } catch (NoSuchMethodException e) {
                // a release without the switch
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return algorithm;
    }

    /**
     * Cheapest (or regret) insertion without a feasibility limit of its own.
     *
     * @param calculation the cost model
     * @param regret      whether batches use regret insertion
     * @return a fresh insertion algorithm
     */
    public static TestInsertion insertion(MatrixCostCalculation calculation, boolean regret) {
        return new TestInsertion(calculation, new AlwaysFeasibleChecker(), regret);
    }

    /**
     * Segment exchange between routes ({@link ExchangeRelocateType#SIMPLE}, crossing allowed).
     *
     * @param problem     the instance
     * @param calculation its cost model
     * @param plans       the plans to improve; not modified
     * @return the improved plans
     */
    public static List<TestPlan> exchange(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        TestAssignment assignment = problem.assignment();
        return new ArrayList<>(costFirst(new TestExchange(calculation, assignment, twoOpt(calculation),
                insertion(calculation, false), ExchangeRelocateType.SIMPLE, NEIGHBORS, CHAIN, true))
                .apply(new ArrayList<>(plans)));
    }

    /**
     * Segment relocation between routes ({@link ExchangeRelocateType#SIMPLE}).
     *
     * @param problem     the instance
     * @param calculation its cost model
     * @param plans       the plans to improve; not modified
     * @return the improved plans
     */
    public static List<TestPlan> relocate(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        TestAssignment assignment = problem.assignment();
        return new ArrayList<>(costFirst(new TestRelocate(calculation, assignment, twoOpt(calculation),
                insertion(calculation, false), ExchangeRelocateType.SIMPLE, NEIGHBORS, CHAIN))
                .apply(new ArrayList<>(plans)));
    }

    /**
     * Destroy-and-repair with cheapest reinsertion.
     *
     * @param problem     the instance
     * @param calculation its cost model
     * @param plans       the plans to improve; not modified
     * @return the improved plans
     */
    public static List<TestPlan> destroyRepair(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        TestAssignment assignment = problem.assignment();
        return new ArrayList<>(new TestDestroyRepair(calculation, assignment, twoOpt(calculation),
                insertion(calculation, false), CHAIN, 0).apply(new ArrayList<>(plans)));
    }

    /**
     * Route merging.
     *
     * @param problem     the instance
     * @param calculation its cost model
     * @param plans       the plans to improve; not modified
     * @return the improved plans
     */
    public static List<TestPlan> merge(Problems.Problem problem, MatrixCostCalculation calculation,
            List<TestPlan> plans) {
        TestAssignment assignment = problem.assignment();
        return new ArrayList<>(new TestMerge(calculation, assignment, twoOpt(calculation))
                .apply(new ArrayList<>(plans)));
    }

    /**
     * The canonical pipeline: Clarke-Wright with 2-opt, then exchange, relocate, destroy-repair and merge.
     *
     * @param problem     the instance
     * @param calculation its initialized cost model
     * @return the final plans
     */
    public static List<TestPlan> pipeline(Problems.Problem problem, MatrixCostCalculation calculation) {
        List<TestPlan> plans = clarkeWright(problem, calculation, twoOpt(calculation));
        plans = exchange(problem, calculation, plans);
        plans = relocate(problem, calculation, plans);
        plans = destroyRepair(problem, calculation, plans);
        return merge(problem, calculation, plans);
    }

}
