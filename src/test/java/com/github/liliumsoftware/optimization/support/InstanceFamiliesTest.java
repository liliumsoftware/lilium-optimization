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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The evaluation's instance generators are deterministic and produce what their documentation claims: fleet sizes and
 * capacities, demand totals, asymmetric costs, the geographical structure, and instances the fleet can serve.
 */
class InstanceFamiliesTest {

    @ParameterizedTest
    @EnumSource(Family.class)
    void sameSeedGivesTheSameInstanceAndAnotherSeedAnotherOne(Family family) {
        BenchmarkInstance first = InstanceFamilies.generate(family, 7, 120);
        BenchmarkInstance again = InstanceFamilies.generate(family, 7, 120);
        BenchmarkInstance other = InstanceFamilies.generate(family, 8, 120);

        assertThat(again.customers()).isEqualTo(first.customers());
        assertThat(again.fleet().stream().map(u -> u.getCode() + ":" + u.getCapacity()).toList())
                .isEqualTo(first.fleet().stream().map(u -> u.getCode() + ":" + u.getCapacity()).toList());
        assertThat(again.edgeCosts()).isEqualTo(first.edgeCosts());
        assertThat(other.customers()).isNotEqualTo(first.customers());
    }

    @ParameterizedTest
    @EnumSource(Family.class)
    void instancesAreWellFormedAndTheFleetCanCarryTheLoad(Family family) {
        for (int n : new int[] {1, 5, 8, 9, 100, 333}) {
            BenchmarkInstance instance = InstanceFamilies.generate(family, 3, n);

            assertThat(instance.family()).isEqualTo(family.label());
            assertThat(instance.customers()).hasSize(n);
            assertThat(instance.customers()).allSatisfy(c -> assertThat(c.getType()).isEqualTo(TestNode.Type.CUSTOMER));
            Set<String> codes = new HashSet<>();
            instance.customers().forEach(c -> codes.add(c.getCode()));
            assertThat(codes).as("distinct customer codes").hasSize(n);
            Set<String> units = new HashSet<>();
            instance.fleet().forEach(u -> units.add(u.getCode()));
            assertThat(units).as("distinct vehicle codes").hasSize(instance.fleet().size());
            assertThat(instance.totalCapacity()).as("capacity covers the load, n=%d", n)
                    .isGreaterThanOrEqualTo(instance.totalLoad());
            assertThat(instance.customers()).as("every customer fits a vehicle")
                    .allSatisfy(c -> assertThat(instance.load(c)).isLessThanOrEqualTo(instance.maxCapacity()));
            assertThat(instance.origin().getType()).isEqualTo(TestNode.Type.ORIGIN);
            assertThat(instance.destination().getType()).isEqualTo(TestNode.Type.DESTINATION);
        }
    }

    @Test
    void tightFleetCapacityEqualsTheDemandExactly() {
        for (int n : new int[] {8, 100, 105, 1000}) {
            BenchmarkInstance instance = InstanceFamilies.generate(Family.TIGHT, 1, n);

            assertThat(instance.totalCapacity()).as("n=%d", n).isEqualTo(n);
            assertThat(instance.demandCapacity()).isFalse();
        }
        assertThat(InstanceFamilies.generate(Family.TIGHT, 1, 105).fleet()).hasSize(11)
                .last().extracting(TestTrackable::getCapacity).isEqualTo(5);
    }

    @Test
    void uniformAndSpareFleetsHaveTheDocumentedSize() {
        // 100 customers, capacity 10: 10 vehicles needed, uniform adds max(1, ceil(10 / 10)) = 1, spare 1.5x = 15
        assertThat(InstanceFamilies.generate(Family.UNIFORM, 1, 100).fleet()).hasSize(11)
                .allSatisfy(u -> assertThat(u.getCapacity()).isEqualTo(10));
        assertThat(InstanceFamilies.generate(Family.SPARE, 1, 100).fleet()).hasSize(15);
        assertThat(InstanceFamilies.generate(Family.UNIFORM, 1, 1000).fleet()).hasSize(110);
        // tiny instances use capacity 3
        assertThat(InstanceFamilies.generate(Family.UNIFORM, 1, 8).fleet()).hasSize(4)
                .allSatisfy(u -> assertThat(u.getCapacity()).isEqualTo(3));
    }

    @Test
    void mixedFleetIsHeterogeneousWithFifteenPercentSlack() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.MIXED, 2, 500);
        Set<Integer> capacities = new HashSet<>();
        instance.fleet().forEach(u -> capacities.add(u.getCapacity()));

        assertThat(capacities).hasSizeGreaterThan(1).isSubsetOf(5, 8, 12, 16);
        assertThat(instance.totalCapacity()).isBetween(575L, 575L + 16);
    }

    @Test
    void demandFamilyUsesDemandUnitsAndAFleetThatAnyNextFitPackingFits() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.DEMAND, 4, 400);
        List<TestNode> customers = instance.customers();

        assertThat(instance.demandCapacity()).isTrue();
        assertThat(customers).allSatisfy(c -> assertThat(c.getDemand()).isBetween(1, InstanceFamilies.MAX_DEMAND));
        assertThat(customers.stream().filter(c -> c.getDemand() > 1).count()).isGreaterThan(300);
        long demand = customers.stream().mapToLong(TestNode::getDemand).sum();
        assertThat(instance.totalLoad()).isEqualTo(demand);
        assertThat(instance.fleet()).allSatisfy(u -> assertThat(u.getCapacity()).isEqualTo(100));
        assertThat(instance.fleet()).hasSize((int) ((demand + 80) / 81) + 1);
        // the claim behind the fleet size: next fit in input order needs no more vehicles than that
        int bins = 1;
        long load = 0;
        for (TestNode customer : customers) {
            if (load + customer.getDemand() > 100) {
                bins++;
                load = 0;
            }
            load += customer.getDemand();
        }
        assertThat(bins).isLessThanOrEqualTo(instance.fleet().size());
    }

    @Test
    void longRouteFamilyHasFewLargeVehicles() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.LONG_ROUTES, 1, 1000);

        assertThat(instance.fleet()).hasSize(5)
                .allSatisfy(u -> assertThat(u.getCapacity()).isEqualTo(InstanceFamilies.LONG_ROUTE_CAPACITY));
    }

    @Test
    void asymmetricCostsAreDirectedButZeroOnTheDiagonal() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.ASYMMETRIC, 5, 60);
        List<TestNode> nodes = instance.allNodes();
        int asymmetric = 0;
        int pairs = 0;
        for (TestNode a : nodes) {
            assertThat(instance.edgeCost(a, a)).isZero();
            for (TestNode b : nodes) {
                if (a != b) {
                    pairs++;
                    asymmetric += instance.edgeCost(a, b) != instance.edgeCost(b, a) ? 1 : 0;
                    assertThat(instance.edgeCost(a, b)).isGreaterThanOrEqualTo(PlanInvariants.edgeCost(a, b));
                }
            }
        }
        assertThat(asymmetric).as("directed pairs whose reverse costs differently").isGreaterThan(pairs * 9 / 10);
    }

    @Test
    void slopeCostsFollowTheDocumentedFormula() {
        TestNode west = TestNode.customer("W", -1000, 0);
        TestNode east = TestNode.customer("E", 1000, 0);
        int climb = InstanceFamilies.SlopeCosts.height(1000, 0) - InstanceFamilies.SlopeCosts.height(-1000, 0);
        InstanceFamilies.SlopeCosts costs = new InstanceFamilies.SlopeCosts();

        assertThat(climb).isEqualTo(100);
        assertThat(costs.cost(west, east)).isEqualTo(2000 + 4 * 100);
        assertThat(costs.cost(east, west)).isEqualTo(2000 + 2000 / 4);
    }

    @Test
    void geographicalInstancesHaveADenseCentreSuburbsAndSeparateTowns() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.GEOGRAPHICAL, 6, 2000);
        int centre = 0;
        int suburbs = 0;
        int towns = 0;
        int quadrantsWithTowns = 0;
        boolean[] quadrant = new boolean[4];
        for (TestNode customer : instance.customers()) {
            double radius = Math.hypot(customer.getX(), customer.getY());
            if (radius < 4_000) {
                centre++;
            } else if (radius < 12_000) {
                suburbs++;
            } else if (radius > 16_000) {
                towns++;
                double angle = Math.toDegrees(Math.atan2(customer.getY(), customer.getX()));
                quadrant[(int) Math.floorMod(Math.round(angle / 90), 4)] = true;
            }
        }
        for (boolean q : quadrant) {
            quadrantsWithTowns += q ? 1 : 0;
        }

        assertThat(centre).as("dense centre").isBetween(700, 1100);
        assertThat(suburbs).as("suburbs").isBetween(500, 900);
        assertThat(towns).as("towns").isBetween(300, 500);
        assertThat(quadrantsWithTowns).as("four towns in four directions").isEqualTo(4);
        assertThat(instance.edgeCosts()).isEqualTo(new InstanceFamilies.RoadDistance(13, 10));
        TestNode a = TestNode.customer("A", 0, 0);
        TestNode b = TestNode.customer("B", 3000, 4000);
        assertThat(instance.edgeCost(a, b)).isEqualTo(6500).isEqualTo(instance.edgeCost(b, a));
    }

    @Test
    void manhattanFamiliesHaveNoModelAndCostByCoordinates() {
        BenchmarkInstance instance = InstanceFamilies.generate(Family.UNIFORM, 1, 10);
        TestNode a = instance.customers().get(0);
        TestNode b = instance.customers().get(1);

        assertThat(instance.edgeCosts()).isNull();
        assertThat(instance.edgeCost(a, b)).isEqualTo(a.manhattanTo(b));
    }

    @Test
    void rejectsEmptyInstancesAndUnknownLabels() {
        assertThatThrownBy(() -> InstanceFamilies.generate(Family.UNIFORM, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Family.of("nope")).isInstanceOf(IllegalArgumentException.class);
        assertThat(Family.of("long-routes")).isEqualTo(Family.LONG_ROUTES);
    }

}
