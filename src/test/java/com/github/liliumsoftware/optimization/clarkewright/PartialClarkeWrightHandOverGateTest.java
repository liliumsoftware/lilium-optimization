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
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPartialClarkeWright;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The route gate on the hand-over path of partial Clarke-Wright: a hand-over keeps the stops of the plan it moves but
 * changes its unit, and a route rule may depend on the unit. T1 is the only refrigerated unit and B a cold customer, so
 * B can only be served once the plan on T1 moves to T2; the domain rule (not part of the assignment) is that T2, a
 * small van, drives no route longer than 50, and the plan on T1 is a 100-long trip to A.
 */
class PartialClarkeWrightHandOverGateTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);
    private static final TestNode A = TestNode.customer("A", 0, 100, 1);
    private static final TestNode B = TestNode.customer("B", 0, 10, 1);

    private final TestTrackable t1 = new TestTrackable("T1", 2);
    private final TestTrackable t2 = new TestTrackable("T2", 2);

    private RuleAssignment assignment() {
        return RuleAssignment.coldChain(List.of(t1, t2), Set.of("T1"), Set.of("B"));
    }

    private List<TestPlan> onT1(RuleAssignment assignment) {
        TestPlan plan = new TestPlan("p1", List.of(ORIGIN, A));
        assertThat(assignment.assignWithTrackable(plan, t1)).isTrue();
        return new ArrayList<>(List.of(plan));
    }

    private static MatrixCostCalculation calculation() {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, A, B));
        return calculation;
    }

    private static TestPartialClarkeWright partial(MatrixCostCalculation calculation, RuleAssignment assignment) {
        return new TestPartialClarkeWright(calculation, assignment, new NoOpLocalSearch(), null,
                OptimizationType.NO_RESTRICTION);
    }

    @Test
    void ungatedTheHandOverPutsTheLongTripOnTheSmallVan() {
        RuleAssignment assignment = assignment();
        VanRule rule = new VanRule();

        List<TestPlan> result = partial(calculation(), assignment).apply(ORIGIN, List.of(A, B), onT1(assignment));

        assertThat(result).extracting(TestPlan::getTrackable).containsExactly(t2, t1);
        assertThat(result).filteredOn(rule::violates).extracting(TestPlan::getCode).containsExactly("p1");
    }

    @Test
    void gatedTheHandOverIsRefusedAndTheColdCustomerStaysUnplanned() {
        RuleAssignment assignment = assignment();
        VanRule rule = new VanRule();
        List<TestPlan> input = onT1(assignment);
        List<TestPlan> snapshot = PlanInvariants.deepCopy(input);

        List<TestPlan> result = partial(calculation(), assignment).withRouteFeasibility(rule)
                .apply(ORIGIN, List.of(A, B), input);

        assertThat(result).isEqualTo(snapshot);
        assertThat(result).noneMatch(rule::violates);
        // asked once on T2: the handed-over plan, once the re-planning had served B on the freed T1
        assertThat(rule.askedOnT2).isEqualTo(1);
    }

    /**
     * T2 drives no route longer than 50 (independent Manhattan length).
     */
    private static final class VanRule implements FeasibilityChecker<TestPlan> {

        private int askedOnT2;

        boolean violates(TestPlan plan) {
            return plan.getTrackable() != null && "T2".equals(plan.getTrackable().getCode())
                    && PlanInvariants.referenceCost(plan) > 50;
        }

        @Override
        public FeasibilityResult getResult(TestPlan plan) {
            if (plan.getTrackable() != null && "T2".equals(plan.getTrackable().getCode())) {
                askedOnT2++;
            }
            return violates(plan) ? new FeasibilityResult() {
                @Override
                public String getCause() {
                    return "van.too.far";
                }

                @Override
                public Object[] getParams() {
                    return new Object[0];
                }
            } : FeasibilityResult.FEASIBLE;
        }

        @Override
        public String getMessage(String key, Object... params) {
            return key;
        }
    }

}
