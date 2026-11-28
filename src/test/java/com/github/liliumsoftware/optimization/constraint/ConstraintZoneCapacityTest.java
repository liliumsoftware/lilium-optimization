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
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Zone restrictions ({@code LOCATION_ZONE}, quadrant zones Z1 with Z2 and Z3 with Z4) combined with demand capacity on
 * the mixed fleet. The input routes take the zone of their first customer and only customers that zone lists; the
 * un-merges and the zone-grouped entry points ({@code apply(plans, maxSplitCount)}, run in parallel) apply here only.
 * See {@link ConstraintSweepTest}.
 */
class ConstraintZoneCapacityTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.ZONED_CAPACITY;
    }

    /**
     * The local searches only reorder a route.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT);
    }

    /**
     * With the zone rule the node balance finds no admissible transfer that also fits a unit.
     */
    @Override
    Set<Algorithm> unchangedWhenWired() {
        return Set.of(Algorithm.NODE_BALANCE);
    }

    /**
     * Under {@code LOCATION_ZONE} Clarke-Wright computes savings per zone and never across zones, so with capacity
     * wired every constructed route serves a single zone and fits its unit.
     */
    @Test
    void clarkeWrightBuildsSingleZoneRoutesWithinCapacity() {
        for (boolean closed : shapes()) {
            for (long seed = 1; seed <= SEEDS; seed++) {
                ConstraintInstances.Instance instance = ConstraintInstances.generate(kind(), seed, CUSTOMERS, closed);
                List<TestPlan> plans = ConstraintAlgorithms.runAndValidate(Algorithm.CLARKE_WRIGHT, instance,
                        Wiring.GATE, false, seed).plans();
                assertThat(plans).allMatch(plan -> plan.getCustomers().stream().map(TestNode::getZone).distinct()
                        .count() == 1);
            }
        }
    }

}
