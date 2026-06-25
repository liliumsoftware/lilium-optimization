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

package com.github.liliumsoftware.optimization.split;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that {@link ZoneSplitAlgorithm#groups(List)} places a plan by its own zone as well as by the zones of its
 * customers. The move gates of the inter-plan algorithms compare the plans' own zones, so two plans whose own zones
 * are neighbours can trade customers; grouping them by customer zones alone put them into different groups, and a
 * zone-grouped run then missed moves the ungrouped run makes.
 */
class ZoneSplitPlanZoneTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode a1 = TestNode.customer("a1", "Z1", 10, 0, 1);
    private final TestNode a2 = TestNode.customer("a2", "Z1", 100, 100, 1);
    private final TestNode b1 = TestNode.customer("b1", "Z3", 100, 90, 1);
    private final TestNode b2 = TestNode.customer("b2", "Z3", 100, 110, 1);

    private static Map<String, List<String>> ownZonesAreNeighbours() {
        return Map.of("Z1", List.of("Z1", "Z2"), "Z2", List.of("Z2", "Z1", "Z3"), "Z3", List.of("Z3"));
    }

    private TestPlan plan(String code, String zone, TestNode... customers) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        nodes.addAll(List.of(customers));
        return new TestPlan(code, nodes, zone);
    }

    private MatrixCostCalculation calculation(Map<String, List<String>> neighbours) {
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE, neighbours);
        calculation.initializeCostMatrix(List.of(origin, a1, a2, b1, b2));
        return calculation;
    }

    /**
     * Plan A (zone Z1) serves Z1 and plan B (zone Z2) serves Z3; the plan zones Z1 and Z2 are neighbours, the
     * customer zones Z1 and Z3 are not.
     */
    private List<TestPlan> plansWithNeighbouringOwnZones() {
        return new ArrayList<>(List.of(plan("A", "Z1", a1, a2), plan("B", "Z2", b1, b2)));
    }

    @Test
    void plansWhoseOwnZonesAreNeighboursShareAGroupWhateverTheirCustomerZones() {
        List<TestPlan> plans = plansWithNeighbouringOwnZones();

        List<List<TestPlan>> groups = new ZoneSplitAlgorithm<>(calculation(ownZonesAreNeighbours()), 4).groups(plans);

        assertThat(groups).hasSize(1);
        assertThat(groups.getFirst()).containsExactly(plans.get(0), plans.get(1));
    }

}
