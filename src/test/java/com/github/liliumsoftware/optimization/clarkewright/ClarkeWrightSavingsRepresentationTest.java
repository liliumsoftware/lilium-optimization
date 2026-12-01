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
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

/**
 * The savings list kept in primitive arrays and sorted by a primitive merge sort must give exactly the order of the
 * documented stable sort: value descending, plain saving descending, origin code ascending, then generation order
 * (pool by pool, origins in pool order, each with its destinations in pool order). An independent reference builds
 * every saving as an object and sorts it with a stable comparator chain; both are compared element by element on
 * seeded instances full of ties (customers on a coarse grid, shared locations), with mixed route starts and ends
 * (origin, none, separate depot), plain and blended savings, one pool and per-zone pools with per-zone parameters, the
 * depot itself among the customers, and lists long enough for the sort to split its work between threads. The list
 * must also behave as the modifiable {@code List} {@code getSavings} documents.
 */
class ClarkeWrightSavingsRepresentationTest {

    private static final String[] ZONES = {null, "A", "B", "C"};
    private static final double[][] PARAMETERS = {{1.0, 0}, {1.3, 0.5}, {0.7, 1.0}, {1.0, -1}, {1.1, 2.0}};

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode depot = TestNode.destination("D", 20, -10);

    private static List<TestNode> customersOnACoarseGrid(Random random, int count) {
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            // codes not in index order, so the code rank differs from the generation order
            customers.add(TestNode.customer("C" + random.nextInt(1_000_000) + "-" + i,
                    ZONES[random.nextInt(ZONES.length)], 10 * (random.nextInt(7) - 3), 10 * (random.nextInt(7) - 3),
                    1));
        }
        return customers;
    }

    /**
     * The customers grouped as the template groups them: one {@code HashMap} entry per zone, filled in customer order
     * (so the iteration order of the zones is the same).
     */
    private static Map<String, List<TestNode>> byZone(List<TestNode> customers) {
        Map<String, List<TestNode>> zones = new HashMap<>();
        for (TestNode customer : customers) {
            zones.computeIfAbsent(customer.getZone(), zone -> new ArrayList<>()).add(customer);
        }
        return zones;
    }

    private static long assertSameOrder(List<Saving> actual, List<Ranked> expected, String instance) {
        assertThat(actual).as(instance).hasSize(expected.size());
        long ties = 0;
        for (int i = 0; i < expected.size(); i++) {
            Saving saving = actual.get(i);
            Ranked ranked = expected.get(i);
            if (saving.origin() != ranked.from() || saving.destination() != ranked.to()
                    || Double.compare(saving.value(), ranked.value()) != 0) {
                fail("saving %s of %s; expected %s", i, instance, ranked);
            }
            if (i > 0 && ranked.tiesWith(expected.get(i - 1))) {
                ties++;
            }
        }
        return ties;
    }

    private Probe probe(List<TestNode> customers, OptimizationType type) {
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        List<TestNode> nodes = new ArrayList<>(List.of(origin, depot));
        for (TestNode customer : customers) {
            if (customer != origin) {
                nodes.add(customer);
            }
        }
        calculation.initializeCostMatrix(nodes);
        return new Probe(calculation, type);
    }

    /**
     * The reference: every saving of every pool as an object, in generation order, then a stable sort by the three
     * documented keys.
     */
    private List<Ranked> expected(Probe probe, List<List<TestNode>> pools, List<double[]> parameters,
            Function<TestNode, TestNode> starts, Function<TestNode, TestNode> ends) {
        List<Ranked> ranked = new ArrayList<>();
        for (int p = 0; p < pools.size(); p++) {
            double lambda = parameters.get(p)[0];
            double beta = parameters.get(p)[1];
            for (TestNode from : pools.get(p)) {
                for (TestNode to : pools.get(p)) {
                    if (!from.equals(to) && !from.equals(origin) && !to.equals(origin)) {
                        double plain = probe.plain(starts.apply(to), ends.apply(from), from, to, lambda);
                        double value = beta <= 0 ? plain : probe.blended(starts.apply(from), starts.apply(to),
                                ends.apply(from), ends.apply(to), from, to, lambda, beta);
                        ranked.add(new Ranked(from, to, value, plain));
                    }
                }
            }
        }
        ranked.sort(Comparator.comparingDouble(Ranked::value).reversed()
                .thenComparing(Comparator.comparingDouble(Ranked::plain).reversed())
                .thenComparing(r -> r.from().getCode()));
        return ranked;
    }

    @Test
    void primitiveSortGivesTheReferenceOrderOnSeededInstancesWithTies() {
        long ties = 0;
        long compared = 0;
        int[] fixedSizes = {0, 1, 2, 3, 150, 260};
        for (int seed = 1; seed <= 70; seed++) {
            Random random = new Random(seed);
            int count = seed <= fixedSizes.length ? fixedSizes[seed - 1] : 2 + random.nextInt(45);
            List<TestNode> customers = customersOnACoarseGrid(random, count);
            if (seed % 9 == 0 && count > 0) {
                // the depot itself among the customers: never paired
                customers.add(random.nextInt(customers.size()), origin);
            }
            Map<String, TestNode> startOf = new HashMap<>();
            Map<String, TestNode> endOf = new HashMap<>();
            TestNode[] ends = {origin, null, depot};
            for (TestNode customer : customers) {
                startOf.put(customer.getCode(), random.nextInt(4) == 0 ? null : origin);
                endOf.put(customer.getCode(), ends[random.nextInt(ends.length)]);
            }
            Function<TestNode, TestNode> starts = node -> startOf.get(node.getCode());
            Function<TestNode, TestNode> endFunction = node -> endOf.get(node.getCode());
            double[] parameters = PARAMETERS[random.nextInt(PARAMETERS.length)];
            boolean zoned = random.nextBoolean();
            Probe probe = probe(customers, zoned ? OptimizationType.LOCATION_ZONE : OptimizationType.NO_RESTRICTION);
            String instance = "seed " + seed + ", " + count + " customers, zoned " + zoned + ", lambda "
                    + parameters[0] + ", beta " + parameters[1];

            List<List<TestNode>> pools = zoned ? new ArrayList<>(byZone(customers).values()) : List.of(customers);
            List<double[]> samePerPool = new ArrayList<>();
            pools.forEach(pool -> samePerPool.add(parameters));
            List<Saving> actual = probe.savings(origin, customers, starts, endFunction, parameters[0], parameters[1]);
            ties += assertSameOrder(actual, expected(probe, pools, samePerPool, starts, endFunction), instance);
            compared += actual.size();

            // the zone overload: every zone with parameters of its own
            Map<String, List<TestNode>> zones = byZone(customers);
            Map<String, LambdaBeta> zoneParameters = new HashMap<>();
            List<double[]> perZone = new ArrayList<>();
            for (String zone : zones.keySet()) {
                double[] chosen = PARAMETERS[random.nextInt(PARAMETERS.length)];
                zoneParameters.put(zone, new LambdaBeta(chosen[0], chosen[1]));
                perZone.add(chosen);
            }
            List<Saving> zoneSavings = probe.zoneSavings(origin, customers, starts, endFunction, zoneParameters);
            ties += assertSameOrder(zoneSavings, expected(probe, new ArrayList<>(zones.values()), perZone, starts,
                    endFunction), instance + ", per-zone parameters");
            compared += zoneSavings.size();
        }
        // the instances must keep exercising the last key, and lists long enough for the parallel sort
        assertThat(ties).as("neighbouring savings equal in value, plain saving and origin code").isGreaterThan(10_000);
        assertThat(compared).isGreaterThan(100_000);
    }

    @Test
    void valueKeysOrderLikeDescendingDoubleCompareAndDecodeExactly() {
        Random random = new Random(11);
        List<Double> values = new ArrayList<>(List.of(Double.NEGATIVE_INFINITY, -Double.MAX_VALUE, -1.5,
                -Double.MIN_VALUE, -0.0, 0.0, Double.MIN_VALUE, 1.0, 1.5, Double.MAX_VALUE, Double.POSITIVE_INFINITY,
                Double.NaN));
        for (int i = 0; i < 200; i++) {
            values.add(random.nextBoolean() ? random.nextGaussian() * 1e6 : (double) (random.nextInt(21) - 10));
        }
        for (double first : values) {
            assertThat(Double.doubleToLongBits(SavingsList.value(SavingsList.key(first))))
                    .isEqualTo(Double.doubleToLongBits(first));
            for (double second : values) {
                assertThat(Long.signum(Long.compare(SavingsList.key(first), SavingsList.key(second))))
                        .as("%s vs %s", first, second).isEqualTo(Integer.signum(Double.compare(second, first)));
            }
        }
    }

    @Test
    void zoneOverloadRejectsAZoneWithoutParameters() {
        List<TestNode> customers = List.of(TestNode.customer("A", "Z1", 0, 10, 1),
                TestNode.customer("B", "Z2", 0, 20, 1));
        Probe probe = probe(customers, OptimizationType.LOCATION_ZONE);

        assertThatThrownBy(() -> probe.zoneSavings(origin, customers, node -> origin, node -> origin,
                Map.of("Z1", new LambdaBeta(1))))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void savingsListIsAModifiableList() {
        List<TestNode> customers = customersOnACoarseGrid(new Random(5), 12);
        Probe probe = probe(customers, OptimizationType.NO_RESTRICTION);
        List<Saving> savings = probe.savings(origin, customers, node -> origin, node -> origin, 1, 0);
        List<Saving> copy = new ArrayList<>(savings);

        assertThat(savings).hasSize(132).isEqualTo(copy).hasSameHashCodeAs(copy);
        assertThatThrownBy(() -> savings.get(132)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThatThrownBy(() -> savings.get(-1)).isInstanceOf(IndexOutOfBoundsException.class);

        Iterator<Saving> iterator = savings.iterator();
        iterator.next();
        savings.removeFirst();
        assertThatThrownBy(iterator::next).isInstanceOf(ConcurrentModificationException.class);
        copy.removeFirst();
        assertThat(savings).isEqualTo(copy);

        Saving replacement = new Saving(customers.get(0), customers.get(1), -1);
        assertThat(savings.set(0, replacement)).isEqualTo(copy.set(0, replacement));
        savings.add(3, replacement);
        copy.add(3, replacement);
        assertThat(savings.remove(5)).as("the removed saving").isEqualTo(copy.remove(5));
        savings.subList(10, 20).clear();
        copy.subList(10, 20).clear();
        savings.removeIf(s -> s.value() < 0);
        copy.removeIf(s -> s.value() < 0);
        savings.sort(Saving.reversedValueComparator().reversed());
        copy.sort(Saving.reversedValueComparator().reversed());
        assertThat(savings).isEqualTo(copy);

        savings.clear();
        assertThat(savings).isEmpty();
        savings.add(replacement);
        assertThat(savings).containsExactly(replacement);
    }

    @Test
    void clearReleasesAnUnmodifiedListAndMergingClearsTheListItIsGiven() {
        List<TestNode> customers = customersOnACoarseGrid(new Random(6), 8);
        Probe probe = probe(customers, OptimizationType.NO_RESTRICTION);
        List<Saving> savings = probe.savings(origin, customers, node -> origin, node -> origin, 1, 0);
        Iterator<Saving> iterator = savings.iterator();

        savings.clear();

        assertThat(savings).isEmpty();
        assertThat(iterator.hasNext()).isFalse();
        assertThatThrownBy(() -> savings.get(0)).isInstanceOf(IndexOutOfBoundsException.class);

        List<Saving> walked = probe.savings(origin, customers, node -> origin, node -> origin, 1, 0);
        List<TestPlan> seeds = new ArrayList<>();
        for (TestNode customer : customers) {
            seeds.add(new TestPlan("cw-" + customer.getCode(), new ArrayList<>(List.of(origin, customer))));
        }
        probe.merge(seeds, walked);
        assertThat(walked).isEmpty();
    }

    @Test
    void generationChecksCancellation() {
        List<TestNode> customers = customersOnACoarseGrid(new Random(7), 5);
        Probe probe = probe(customers, OptimizationType.NO_RESTRICTION);
        probe.cancel();

        assertThatThrownBy(() -> probe.savings(origin, customers, node -> origin, node -> origin, 1, 0))
                .isInstanceOf(CancelException.class);
        assertThat(probe.savings(origin, List.of(), node -> origin, node -> origin, 1, 0)).isEmpty();
    }

    /**
     * A saving with the plain saving it is ranked by.
     */
    private record Ranked(TestNode from, TestNode to, double value, double plain) {

        private boolean tiesWith(Ranked other) {
            return value == other.value && plain == other.plain && from.getCode().equals(other.from.getCode());
        }

    }

    /**
     * Clarke-Wright that only exposes its savings and merge walk.
     */
    private static final class Probe extends AbstractClarkeWrightAlgorithm<TestPlan, TestNode> {

        private Probe(MatrixCostCalculation calculation, OptimizationType type) {
            super(calculation, new TestAssignment(List.of(new TestTrackable("T", 100, 100, true))),
                    new NoOpLocalSearch(), type);
        }

        private List<Saving> savings(TestNode origin, List<TestNode> customers, Function<TestNode, TestNode> starts,
                Function<TestNode, TestNode> ends, double lambda, double beta) {
            return getSavings(origin, customers, starts, ends, lambda, beta);
        }

        private List<Saving> zoneSavings(TestNode origin, List<TestNode> customers,
                Function<TestNode, TestNode> starts, Function<TestNode, TestNode> ends,
                Map<String, LambdaBeta> parameters) {
            return getSavings(origin, customers, starts, ends, parameters);
        }

        private List<TestPlan> merge(List<TestPlan> plans, List<Saving> savings) {
            return mergePlans(plans, savings);
        }

        private double plain(TestNode start, TestNode end, TestNode from, TestNode to, double lambda) {
            return getSavingValue(start, end, from, to, lambda);
        }

        private double blended(TestNode startFrom, TestNode startTo, TestNode endFrom, TestNode endTo, TestNode from,
                TestNode to, double lambda, double beta) {
            return getSavingValue(startFrom, startTo, endFrom, endTo, from, to, lambda, beta);
        }

        @Override
        protected Comparator<TestPlan> planComparator() {
            return Comparator.comparing(TestPlan::getCode);
        }

        @Override
        protected List<TestPlan> getInitialPlans(TestNode node, List<TestNode> customers) {
            return new ArrayList<>();
        }

        @Override
        protected TestPlan getNewPlan(TestPlan plan, List<TestNode> nodes) {
            return new TestPlan(plan.getCode(), nodes);
        }

    }

}
