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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The pluggable edge cost model of {@link TestPlan} and {@link MatrixCostCalculation}, the model-aware
 * {@link ModelClarkeWright} and the demand {@link DemandAssignment}: without a model nothing changes; with one, the
 * plan's live cost, the library's matrix and the instance's own cost agree, copies keep the model, and the
 * edge-additive capability stays truthful.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class EdgeCostModelTest {

    private static final EdgeCostModel DOUBLE_MANHATTAN = (from, to) -> 2L * from.manhattanTo(to);

    @Test
    void withoutAModelThePlanCostsItsManhattanSum() {
        Problems.Problem problem = Problems.capacityConstrained();
        TestPlan plan = problem.plan("p", problem.customers());

        assertThat(plan.getEdgeCosts()).isNull();
        assertThat(plan.getCost()).isEqualTo(PlanInvariants.referenceCost(plan.getNodes()));
    }

    @Test
    void aModelReplacesTheEdgeCostAndTravelsWithCopiesButNotIntoEquality() {
        Problems.Problem problem = Problems.capacityConstrained();
        final TestPlan plain = problem.plan("p", problem.customers());
        TestPlan modelled = problem.plan("p", problem.customers());
        modelled.setEdgeCosts(DOUBLE_MANHATTAN);
        modelled.setCostMultiplier(3);

        assertThat(modelled.getCost()).isEqualTo(6 * PlanInvariants.referenceCost(modelled.getNodes()));
        assertThat(modelled.copy().getEdgeCosts()).isSameAs(DOUBLE_MANHATTAN);
        assertThat(modelled.withNodes(modelled.getNodes()).getEdgeCosts()).isSameAs(DOUBLE_MANHATTAN);
        assertThat(modelled.copy().getCost()).isEqualTo(modelled.getCost());
        assertThat(modelled).isEqualTo(plain).hasSameHashCodeAs(plain);
    }

    @Test
    void theDefaultCalculationKeepsItsIntegerManhattanCells() {
        Problems.Problem problem = Problems.capacityConstrained();
        MatrixCostCalculation calculation = problem.calculation();
        TestNode a = problem.customers().get(0);
        TestNode b = problem.customers().get(1);

        assertThat(calculation.edgeCosts()).isNull();
        assertThat(calculation.calculateCost(a, b)).isEqualTo(a.manhattanTo(b));
    }

    @Test
    void aModelCalculationCostsLikeTheModelInBothDirections() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.ASYMMETRIC, 2, 30);
        MatrixCostCalculation calculation = instance.calculation();
        List<TestNode> nodes = instance.allNodes();

        assertThat(calculation.edgeCosts()).isSameAs(instance.edgeCosts());
        for (TestNode a : nodes) {
            for (TestNode b : nodes) {
                assertThat(calculation.calculateCost(a, b)).isEqualTo(instance.edgeCost(a, b));
            }
        }
        TestPlan plan = instance.plan("p", instance.customers());
        assertThat(calculation.calculateCost(plan)).isEqualTo(plan.getCost())
                .isEqualTo(instance.cost(plan.getNodes()));
    }

    @Test
    void cellsBeyondTheIntRangeAreKept() {
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode far = TestNode.customer("F", 1, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation((from, to) ->
                from.getCode().equals(to.getCode()) ? 0 : 3L * Integer.MAX_VALUE);
        calculation.initializeCostMatrix(List.of(origin, far));

        assertThat(calculation.calculateCost(origin, far)).isEqualTo(3L * Integer.MAX_VALUE);
    }

    @Test
    void modelClarkeWrightWithoutAModelBuildsExactlyWhatTestClarkeWrightBuilds() {
        for (long seed = 1; seed <= 5; seed++) {
            Problems.Problem problem = Problems.randomClosed(seed, 60, 8, 10, 10_000);
            MatrixCostCalculation calculation = problem.calculation();
            List<TestPlan> expected = new TestClarkeWright(calculation, problem.assignment(),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination())
                    .plan(problem.origin(), problem.customers());
            List<TestPlan> actual = new ModelClarkeWright(calculation, problem.assignment(),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), problem.destination(),
                    OptimizationType.NO_RESTRICTION, null).plan(problem.origin(), problem.customers());

            assertThat(actual).as("seed %d", seed).isEqualTo(expected);
            assertThat(actual.stream().map(TestPlan::getTrackable).toList())
                    .isEqualTo(expected.stream().map(TestPlan::getTrackable).toList());
        }
    }

    @Test
    void modelClarkeWrightAttachesTheModelToEveryPlanAndCostsTruthfully() {
        for (Family family : List.of(Family.ASYMMETRIC, Family.GEOGRAPHICAL, Family.DEMAND)) {
            BenchmarkInstance instance = InstanceFamilies.generate(family, 3, 80);
            MatrixCostCalculation calculation = instance.calculation();
            List<TestPlan> plans = new ModelClarkeWright(calculation, instance.assignment(false),
                    new TestTwoOpt(calculation, new AlwaysFeasibleChecker()), instance.destination(),
                    OptimizationType.NO_RESTRICTION, instance.edgeCosts()).plan(instance.origin(),
                    instance.customers());

            assertThat(plans).allSatisfy(plan -> {
                assertThat(plan.getEdgeCosts()).isSameAs(instance.edgeCosts());
                assertThat(plan.getCost()).isEqualTo(instance.cost(plan.getNodes()));
            });
            SolutionValidator.Report report = SolutionValidator.validate(instance, plans, calculation);
            assertThat(report.violations()).as("%s: %s", family, report.messages()).isZero();
            assertThat(report.unserved()).isZero();
        }
    }

    @Test
    void declaringEdgeAdditiveOnAModelCalculationIsTruthful() {
        // the 2-opt delta evaluation fails loudly when the declared capability disagrees with a recost
        BenchmarkInstance instance = InstanceFamilies.generate(Family.ASYMMETRIC, 4, 40);
        List<TestNode> order = new ArrayList<>(instance.customers());
        Collections.shuffle(order, new Random(4));
        TestPlan route = instance.plan("route", order);

        TestPlan plain = new TestTwoOpt(instance.calculation(), new AlwaysFeasibleChecker()).apply(route);
        TestPlan additive = new TestTwoOpt(instance.calculation().declareEdgeAdditive(), new AlwaysFeasibleChecker())
                .apply(route);

        assertThat(additive.getNodes()).isEqualTo(plain.getNodes());
        assertThat(instance.cost(additive.getNodes())).isLessThan(instance.cost(route.getNodes()));
    }

    @Test
    void demandAssignmentFitsByDemandAndPrefersTheSmallestUnit() {
        TestNode heavy = TestNode.customer("H", 1, 1, 7);
        TestNode light = TestNode.customer("L", 2, 2, 2);
        TestPlan plan = new TestPlan("p", List.of(TestNode.origin("O", 0, 0), heavy, light,
                TestNode.destination("D", 0, 0)));
        TestTrackable small = new TestTrackable("S", 8);
        TestTrackable large = new TestTrackable("L", 12);

        assertThat(DemandAssignment.fits(plan, small)).isFalse();
        assertThat(DemandAssignment.fits(plan, large)).isTrue();
        DemandAssignment assignment = new DemandAssignment(List.of(large, new TestTrackable("M", 9), small));
        List<TestPlan> plans = new ArrayList<>(List.of(plan));
        assertThat(assignment.assign(plans)).isTrue();
        assertThat(plans.getFirst().getTrackable().getCode()).isEqualTo("M");
        TestPlan tooHeavy = new TestPlan("q", List.of(TestNode.origin("O", 0, 0), TestNode.customer("X", 1, 1, 20),
                TestNode.destination("D", 0, 0)));
        assertThat(new DemandAssignment(List.of(small)).withAugmentingPaths()
                .assign(new ArrayList<>(List.of(tooHeavy)))).isFalse();
    }

}
