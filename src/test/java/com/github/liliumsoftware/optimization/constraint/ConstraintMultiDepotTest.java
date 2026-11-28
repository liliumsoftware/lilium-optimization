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
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Three depots with their own units (mixed capacities) and closed routes: a unit may only drive a route that starts at
 * its depot, a route must return to its own origin's depot, and the load must fit the unit. The binding lives in the
 * {@code assign} hooks (unit to depot) and, through the gate, in the checkers (origin to destination). Clarke-Wright
 * runs once per depot, each run layered on the plans of the previous depots; the zone-free algorithms see all depots at
 * once. See {@link ConstraintSweepTest}.
 */
class ConstraintMultiDepotTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.MULTI_DEPOT;
    }

    /**
     * The local searches keep a route's depots, load and unit.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT);
    }

    /**
     * Reversing a stretch of these short routes never shortens their worst order (Or-opt does find moves).
     */
    @Override
    Set<Algorithm> unchangedWhenWired() {
        return Set.of(Algorithm.TWO_OPT);
    }

    private static boolean returnsToAnotherDepot(TestPlan plan) {
        return !plan.getDestination().getCode().substring(1).equals(plan.getOrigin().getCode().substring(1));
    }

    /**
     * 2-opt* hands only customers between routes; every route keeps its own origin and destination, so even unwired it
     * never builds a route that returns to another depot (it may still overload a unit or break the unit binding).
     */
    @Test
    void twoOptStarKeepsEveryRouteBetweenItsOwnDepotsEvenUnwired() {
        for (long seed = 1; seed <= SEEDS; seed++) {
            ConstraintInstances.Instance instance = ConstraintInstances.generate(kind(), seed, CUSTOMERS, true);
            List<TestPlan> plans = ConstraintAlgorithms.runAndValidate(Algorithm.TWO_OPT_STAR, instance, Wiring.NONE,
                    false, seed).plans();
            assertThat(plans).noneMatch(ConstraintMultiDepotTest::returnsToAnotherDepot);
        }
    }

    /**
     * Merge concatenates two routes and keeps the first one's origin and the second one's destination: unwired it
     * builds routes that leave one depot and return to another, which only the rule (assignment or gate) refuses.
     */
    @Test
    void mergeUnwiredJoinsRoutesOfTwoDepots() {
        long mixed = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            ConstraintInstances.Instance instance = ConstraintInstances.generate(kind(), seed, CUSTOMERS, true);
            mixed += ConstraintAlgorithms.runAndValidate(Algorithm.MERGE, instance, Wiring.NONE, false, seed).plans()
                    .stream().filter(ConstraintMultiDepotTest::returnsToAnotherDepot).count();
        }
        assertThat(mixed).isPositive();
    }

}
