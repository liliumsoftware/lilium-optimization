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

package com.github.liliumsoftware.optimization.constraint;

import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Wiring;
import com.github.liliumsoftware.optimization.support.ConstraintAssignment;
import com.github.liliumsoftware.optimization.support.ConstraintChecker;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import com.github.liliumsoftware.optimization.support.ConstraintModel;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestKMedoids;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Demand-based vehicle capacity on a mixed fleet (10, 15 and 25 demand units, demands 1 to 9): a route's summed demand
 * must fit the capacity of the unit it holds, so the rule depends on the resource. The consumer enforces it in the
 * {@code assign} hooks ({@code ConstraintAssignment}, smallest fitting unit first) and, wired through the gate, also in
 * the checkers and gates ({@code ConstraintChecker}, judged with the unit the route holds). See
 * {@link ConstraintSweepTest} for the three sweeps.
 */
class ConstraintCapacityTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.CAPACITY;
    }

    /**
     * The local searches only reorder a route: its load and unit stay as they are.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT);
    }

    /**
     * The rule depends on the unit: the constructed routes use the larger vehicles beyond the smallest capacity (10),
     * each within its own unit's capacity.
     */
    @Test
    void theMixedFleetCarriesMoreThanTheSmallestVehicle() {
        long heaviest = 0;
        for (boolean closed : new boolean[] {false, true}) {
            ConstraintInstances.Instance instance = ConstraintInstances.generate(kind(), 1, CUSTOMERS, closed);
            List<TestPlan> plans = ConstraintAlgorithms.runAndValidate(Algorithm.CLARKE_WRIGHT, instance, Wiring.GATE,
                    false, 1).plans();
            assertThat(plans).allMatch(plan -> ConstraintModel.load(plan) <= plan.getTrackable().getCapacity());
            heaviest = Math.max(heaviest, plans.stream().mapToLong(ConstraintModel::load).max().orElse(0));
        }
        assertThat(heaviest).isGreaterThan(10);
    }

    /**
     * K-medoids is documented to return its best round, which may serve fewer customers than its input. With a
     * resource-dependent rule part of that comes from its nested insertion judging the small unit a seed received
     * first: an insertion checker that judges any unit ({@link ConstraintChecker#ofAnyUnit}) leaves the exact unit to
     * the re-assignment and the gate that follow, keeps every rule and serves more customers on these seeds.
     */
    @Test
    void kMedoidsServesMoreWhenItsNestedInsertionJudgesAnyUnit() {
        long missingExact = 0;
        long missingAnyUnit = 0;
        for (ConstraintInstances.Kind instanceKind : List.of(ConstraintInstances.Kind.CAPACITY,
                ConstraintInstances.Kind.COMBINED)) {
            for (long seed = 1; seed <= 6; seed++) {
                ConstraintInstances.Instance instance = ConstraintInstances.generate(instanceKind, seed, CUSTOMERS,
                        false);
                missingExact += kMedoidsMissing(instance, ConstraintChecker.forPlans(instance.model()));
                missingAnyUnit += kMedoidsMissing(instance, ConstraintChecker.ofAnyUnit(instance.model()));
            }
        }
        assertThat(missingAnyUnit).isLessThan(missingExact);
    }

    private static long kMedoidsMissing(ConstraintInstances.Instance instance,
            ConstraintChecker<TestPlan> insertionChecker) {
        MatrixCostCalculation calculation = instance.calculation();
        List<TestPlan> result = new TestKMedoids(calculation,
                ConstraintAssignment.forPlans(instance.fleet(), instance.model(), ConstraintAssignment.Scope.UNIT),
                new TestInsertion(calculation, insertionChecker, false))
                .withRouteFeasibility(ConstraintChecker.forPlans(instance.model()))
                .apply(instance.origin(), List.of(), instance.input());
        instance.model().assertSatisfied(result);
        PlanInvariants.assertTrackablesAreDistinct(result);
        PlanInvariants.assertNoDuplicateCustomers(result);
        return instance.customers().size() - PlanInvariants.customersOf(result).size();
    }

}
