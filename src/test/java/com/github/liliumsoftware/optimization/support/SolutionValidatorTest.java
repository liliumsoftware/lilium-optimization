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

import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The evaluation's validator accepts a valid solution and counts every kind of injected violation, each exactly as
 * often as it was injected, without mistaking unserved customers or empty routes for violations.
 */
class SolutionValidatorTest {

    /**
     * Eight customers, four vehicles of capacity 3: a valid solution is 3 + 3 + 2 customers on T0, T1, T2.
     */
    private final BenchmarkInstance instance = InstanceFamilies.generate(Family.UNIFORM, 1, 8);

    private List<TestPlan> valid() {
        List<TestNode> c = instance.customers();
        List<TestPlan> plans = new ArrayList<>();
        plans.add(withUnit(instance.plan("r0", c.subList(0, 3)), 0));
        plans.add(withUnit(instance.plan("r1", c.subList(3, 6)), 1));
        plans.add(withUnit(instance.plan("r2", c.subList(6, 8)), 2));
        return plans;
    }

    private TestPlan withUnit(TestPlan plan, int unit) {
        plan.setTrackable(instance.fleet().get(unit).copy());
        return plan;
    }

    private SolutionValidator.Report validate(List<TestPlan> plans) {
        return SolutionValidator.validate(instance, plans, instance.calculation());
    }

    @Test
    void validSolutionHasNoViolation() {
        SolutionValidator.Report report = validate(valid());

        assertThat(report.violations()).isZero();
        assertThat(report.counts()).isEmpty();
        assertThat(report.unserved()).isZero();
        assertThat(report.emptyRoutes()).isZero();
        assertThat(report.messages()).isEmpty();
    }

    @Test
    void countsDuplicateAndUnknownCustomers() {
        List<TestPlan> plans = valid();
        plans.get(2).getNodes().add(1, instance.customers().get(0).copy());
        plans.get(2).getNodes().add(1, TestNode.customer("X", 1, 1, 1));

        SolutionValidator.Report report = validate(plans);

        assertThat(report.count("duplicate")).isOne();
        assertThat(report.count("unknown")).isOne();
        // the route now holds 4 customers on a vehicle of 3
        assertThat(report.count("overCapacity")).isOne();
        assertThat(report.violations()).isEqualTo(3);
        assertThat(report.messages()).hasSize(3);
    }

    @Test
    void aCustomerWithAlteredDemandIsUnknown() {
        List<TestPlan> plans = valid();
        TestNode altered = plans.getFirst().getNodes().get(1).copy();
        altered.setDemand(5);
        plans.getFirst().getNodes().set(1, altered);

        SolutionValidator.Report report = validate(plans);

        assertThat(report.count("unknown")).isOne();
        assertThat(report.unserved()).isOne();
    }

    @Test
    void countsLayoutViolations() {
        List<TestPlan> plans = valid();
        plans.get(0).getNodes().removeLast();
        plans.get(1).getNodes().add(2, instance.origin().copy());
        plans.get(2).getNodes().removeFirst();

        assertThat(validate(plans).count("layout")).isEqualTo(3);
    }

    @Test
    void countsMissingForeignAndSharedVehicles() {
        List<TestPlan> plans = valid();
        plans.get(0).setTrackable(null);
        plans.get(1).setTrackable(new TestTrackable("Z", 10));
        plans.get(2).setTrackable(instance.fleet().get(0).copy());
        TestPlan fourth = withUnit(instance.plan("r3", List.of()), 0);
        plans.add(fourth);

        SolutionValidator.Report report = validate(plans);

        assertThat(report.count("noUnit")).isOne();
        assertThat(report.count("foreignUnit")).isOne();
        assertThat(report.count("sharedUnit")).isOne();
        assertThat(report.emptyRoutes()).isOne();
        assertThat(report.violations()).isEqualTo(3);
    }

    @Test
    void anExpandedUnitIndexOtherThanZeroIsForeign() {
        List<TestPlan> plans = valid();
        TestTrackable unit = instance.fleet().get(1).copy();
        unit.setIndex(1);
        plans.get(1).setTrackable(unit);

        assertThat(validate(plans).count("foreignUnit")).isOne();
    }

    @Test
    void capacityIsJudgedByTheFleetNotByThePlansCopyOfTheUnit() {
        List<TestPlan> plans = valid();
        plans.get(1).getNodes().add(1, plans.get(2).getNodes().remove(1));
        // a unit copy that claims a larger capacity does not hide the overload
        plans.get(1).setTrackable(new TestTrackable(instance.fleet().get(1).getCode(), 99));

        assertThat(validate(plans).count("overCapacity")).isOne();
    }

    @Test
    void unservedCustomersAndEmptyRoutesAreNotViolations() {
        List<TestPlan> plans = valid();
        plans.get(2).getNodes().remove(1);
        plans.add(withUnit(instance.plan("empty", List.of()), 3));

        SolutionValidator.Report report = validate(plans);

        assertThat(report.violations()).isZero();
        assertThat(report.unserved()).isOne();
        assertThat(report.emptyRoutes()).isOne();
    }

    @Test
    void demandCapacityIsJudgedInDemandUnits() {
        BenchmarkInstance demand = InstanceFamilies.generate(Family.DEMAND, 2, 8);
        int capacity = demand.fleet().getFirst().getCapacity();
        List<TestNode> all = new ArrayList<>(demand.customers());
        TestPlan plan = demand.plan("all", all);
        plan.setTrackable(demand.fleet().getFirst().copy());

        SolutionValidator.Report report = SolutionValidator.validate(demand, List.of(plan), null);

        assertThat(demand.totalLoad()).isGreaterThan(capacity);
        assertThat(report.count("overCapacity")).isOne();
        assertThat(report.violations()).isOne();
    }

    @Test
    void countsRoutesWhoseLibraryCostDiffersFromTheInstancesOwnCost() {
        BenchmarkInstance geographical = InstanceFamilies.generate(Family.GEOGRAPHICAL, 1, 8);
        List<TestNode> c = geographical.customers();
        TestPlan first = geographical.plan("a", c.subList(0, 3));
        first.setTrackable(geographical.fleet().get(0).copy());
        TestPlan second = geographical.plan("b", c.subList(3, 6));
        second.setTrackable(geographical.fleet().get(1).copy());
        TestPlan third = geographical.plan("c", c.subList(6, 8));
        third.setTrackable(geographical.fleet().get(2).copy());
        List<TestPlan> plans = List.of(first, second, third);
        MatrixCostCalculation manhattan = new MatrixCostCalculation();
        manhattan.initializeCostMatrix(geographical.allNodes());

        assertThat(SolutionValidator.validate(geographical, plans, geographical.calculation()).violations()).isZero();
        assertThat(SolutionValidator.validate(geographical, plans, manhattan).count("costMismatch")).isEqualTo(3);
    }

    @Test
    void keepsAtMostTwentyMessagesButCountsEverything() {
        List<TestPlan> plans = valid();
        for (int i = 0; i < 30; i++) {
            plans.getFirst().getNodes().add(1, TestNode.customer("X" + i, i, i, 1));
        }

        SolutionValidator.Report report = validate(plans);

        assertThat(report.count("unknown")).isEqualTo(30);
        assertThat(report.messages()).hasSize(20);
    }

}
