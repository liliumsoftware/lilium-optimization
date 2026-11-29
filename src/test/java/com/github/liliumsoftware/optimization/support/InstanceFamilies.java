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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Seeded generators of the evaluation's instance families. The family label, the seed and the customer count fully
 * determine an instance (one {@link Random} seeded with {@code 31 * seed + label.hashCode()}, drawn in a fixed order),
 * so every build and every machine sees identical data. All instances have one depot at {@code (0, 0)} that is both the
 * origin ({@code O}) and the destination ({@code D}) of every route (closed tours), customers {@code C0 … C(n-1)} in
 * zone {@code NoZone}, and a fleet of single units {@code T0, T1, …}. Every instance is feasible: the fleet can serve
 * every customer.
 *
 * <p>Common parameters: the square families draw integer coordinates uniformly from {@code [-5 000, 5 000)} (side
 * {@link #SPAN}); the capacity counts customers, {@code c = 10} ({@code c = 3} when {@code n <= 8}, so that the tiny
 * instances used for optimality gaps need several routes); a customer's demand is {@code 1} unless stated.
 *
 * <ul>
 * <li>{@link Family#UNIFORM uniform}: uniform square, Manhattan costs, {@code m = ceil(n / c)} vehicles of capacity
 *     {@code c} plus {@code max(1, ceil(m / 10))} spare ones.</li>
 * <li>{@link Family#CLUSTERED clustered}: {@code k = max(3, n / 50)} centres uniform in the square; each customer picks
 *     a centre uniformly and lies uniformly within {@code ±500} of it on both axes; Manhattan costs; fleet as uniform.
 *     </li>
 * <li>{@link Family#GEOGRAPHICAL geographical}: a synthetic metropolitan region in metres. 45 % of the customers in the
 *     dense centre (normal around the depot, σ = 2 000 m per axis), 35 % in the suburbs (uniform angle, radius
 *     uniform in [4 000, 12 000) m), 20 % in four separated towns (town {@code t} centred at angle
 *     {@code 90° t + U(-20°, 20°)}, radius uniform in [20 000, 28 000) m; customers normal around the town,
 *     σ = 800 m). Costs are road distances
 *     ({@link RoadDistance}): {@code round(1.3 × euclidean distance)} metres, symmetric. Fleet as uniform.</li>
 * <li>{@link Family#ASYMMETRIC asymmetric}: uniform square, directed costs ({@link SlopeCosts}): the Manhattan distance
 *     plus a climbing penalty and a westbound penalty, so {@code c(i, j) != c(j, i)}. Fleet as uniform.</li>
 * <li>{@link Family#TIGHT tight}: uniform square, Manhattan costs, {@code floor(n / c)} vehicles of capacity {@code c}
 *     plus one of capacity {@code n mod c} when that is not zero: the capacity equals the demand exactly.</li>
 * <li>{@link Family#SPARE spare}: uniform square, Manhattan costs, {@code ceil(1.5 × ceil(n / c))} vehicles of
 *     capacity {@code c}.</li>
 * <li>{@link Family#MIXED mixed}: uniform square, Manhattan costs, a heterogeneous fleet: capacities drawn uniformly
 *     from {5, 8, 12, 16} ({2, 3, 4} when {@code n <= 8}) until the fleet holds at least {@code 1.15 n}.</li>
 * <li>{@link Family#DEMAND demand}: uniform square, Manhattan costs, demands uniform in [1, 20], capacities in demand
 *     units, {@code Q = 100} ({@code Q = 30} when {@code n <= 8}); {@code ceil(D / (Q - 19)) + 1} vehicles for a total
 *     demand {@code D}, enough for any next-fit packing (every closed bin holds more than {@code Q - 20}).</li>
 * <li>{@link Family#LONG_ROUTES long-routes}: uniform square, Manhattan costs, few large vehicles: {@code ceil(n / L)}
 *     vehicles of capacity {@code L = 250} customers plus one spare, so routes hold 100 to 250 stops for
 *     {@code n >= 500}.</li>
 * </ul>
 */
public final class InstanceFamilies {

    /**
     * Side of the square the square families draw from.
     */
    public static final int SPAN = 10_000;
    /**
     * Customer count up to which an instance is "tiny" (smaller capacities, optimality gaps by enumeration).
     */
    public static final int TINY = 8;
    /**
     * Stops per vehicle of the long-route family.
     */
    public static final int LONG_ROUTE_CAPACITY = 250;
    /**
     * Largest demand of the demand family.
     */
    public static final int MAX_DEMAND = 20;

    private static final int CAPACITY = 10;
    private static final int TINY_CAPACITY = 3;
    private static final int[] MIXED_CAPACITIES = {5, 8, 12, 16};
    private static final int[] TINY_MIXED_CAPACITIES = {2, 3, 4};
    private static final int DEMAND_CAPACITY = 100;
    private static final int TINY_DEMAND_CAPACITY = 30;

    private InstanceFamilies() {
    }

    /**
     * Generates an instance.
     *
     * @param family the family
     * @param seed   the seed
     * @param n      the number of customers, at least 1
     * @return the instance
     */
    public static BenchmarkInstance generate(Family family, long seed, int n) {
        if (n < 1) {
            throw new IllegalArgumentException("At least one customer, got " + n);
        }
        Random random = new Random(31 * seed + family.label().hashCode());
        int capacity = n <= TINY ? TINY_CAPACITY : CAPACITY;
        return switch (family) {
            case UNIFORM -> instance(family, seed, square(random, n, false), homogeneous(capacity,
                    withSpare(vehicles(n, capacity))), null, false);
            case CLUSTERED -> instance(family, seed, clustered(random, n), homogeneous(capacity,
                    withSpare(vehicles(n, capacity))), null, false);
            case GEOGRAPHICAL -> instance(family, seed, metropolitan(random, n), homogeneous(capacity,
                    withSpare(vehicles(n, capacity))), new RoadDistance(13, 10), false);
            case ASYMMETRIC -> instance(family, seed, square(random, n, false), homogeneous(capacity,
                    withSpare(vehicles(n, capacity))), new SlopeCosts(), false);
            case TIGHT -> instance(family, seed, square(random, n, false), tight(n, capacity), null, false);
            case SPARE -> instance(family, seed, square(random, n, false), homogeneous(capacity,
                    (vehicles(n, capacity) * 3 + 1) / 2), null, false);
            case MIXED -> {
                List<TestNode> customers = square(random, n, false);
                yield instance(family, seed, customers, mixed(random, n), null, false);
            }
            case DEMAND -> {
                List<TestNode> customers = square(random, n, true);
                int q = n <= TINY ? TINY_DEMAND_CAPACITY : DEMAND_CAPACITY;
                long demand = customers.stream().mapToLong(TestNode::getDemand).sum();
                int count = (int) ((demand + q - MAX_DEMAND) / (q - MAX_DEMAND + 1)) + 1;
                yield instance(family, seed, customers, homogeneous(q, count), null, true);
            }
            case LONG_ROUTES -> instance(family, seed, square(random, n, false), homogeneous(LONG_ROUTE_CAPACITY,
                    vehicles(n, LONG_ROUTE_CAPACITY) + 1), null, false);
        };
    }

    // ---------------------------------------------------------------- customers

    private static List<TestNode> square(Random random, int n, boolean demands) {
        List<TestNode> customers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int x = random.nextInt(SPAN) - SPAN / 2;
            int y = random.nextInt(SPAN) - SPAN / 2;
            int demand = demands ? 1 + random.nextInt(MAX_DEMAND) : 1;
            customers.add(TestNode.customer("C" + i, x, y, demand));
        }
        return customers;
    }

    private static List<TestNode> clustered(Random random, int n) {
        int k = Math.max(3, n / 50);
        int[][] centres = new int[k][2];
        for (int[] centre : centres) {
            centre[0] = random.nextInt(SPAN) - SPAN / 2;
            centre[1] = random.nextInt(SPAN) - SPAN / 2;
        }
        int spread = SPAN / 10;
        List<TestNode> customers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int[] centre = centres[random.nextInt(k)];
            customers.add(TestNode.customer("C" + i, centre[0] + random.nextInt(spread) - spread / 2,
                    centre[1] + random.nextInt(spread) - spread / 2, 1));
        }
        return customers;
    }

    private static List<TestNode> metropolitan(Random random, int n) {
        int towns = 4;
        double[][] townCentres = new double[towns][2];
        for (int t = 0; t < towns; t++) {
            double angle = Math.toRadians(90.0 * t + random.nextDouble() * 40 - 20);
            double radius = 20_000 + random.nextDouble() * 8_000;
            townCentres[t][0] = radius * Math.cos(angle);
            townCentres[t][1] = radius * Math.sin(angle);
        }
        List<TestNode> customers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double area = random.nextDouble();
            double x;
            double y;
            if (area < 0.45) {
                x = random.nextGaussian() * 2_000;
                y = random.nextGaussian() * 2_000;
            } else if (area < 0.80) {
                double angle = random.nextDouble() * 2 * Math.PI;
                double radius = 4_000 + random.nextDouble() * 8_000;
                x = radius * Math.cos(angle);
                y = radius * Math.sin(angle);
            } else {
                double[] town = townCentres[random.nextInt(towns)];
                x = town[0] + random.nextGaussian() * 800;
                y = town[1] + random.nextGaussian() * 800;
            }
            customers.add(TestNode.customer("C" + i, (int) Math.round(x), (int) Math.round(y), 1));
        }
        return customers;
    }

    // ---------------------------------------------------------------- fleets

    private static int vehicles(int n, int capacity) {
        return (n + capacity - 1) / capacity;
    }

    private static int withSpare(int vehicles) {
        return vehicles + Math.max(1, (vehicles + 9) / 10);
    }

    private static List<TestTrackable> homogeneous(int capacity, int count) {
        List<TestTrackable> fleet = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            fleet.add(new TestTrackable("T" + i, capacity));
        }
        return fleet;
    }

    private static List<TestTrackable> tight(int n, int capacity) {
        List<TestTrackable> fleet = homogeneous(capacity, n / capacity);
        if (n % capacity != 0) {
            fleet.add(new TestTrackable("T" + fleet.size(), n % capacity));
        }
        return fleet;
    }

    private static List<TestTrackable> mixed(Random random, int n) {
        int[] capacities = n <= TINY ? TINY_MIXED_CAPACITIES : MIXED_CAPACITIES;
        List<TestTrackable> fleet = new ArrayList<>();
        long total = 0;
        while (total * 100 < 115L * n) {
            int capacity = capacities[random.nextInt(capacities.length)];
            fleet.add(new TestTrackable("T" + fleet.size(), capacity));
            total += capacity;
        }
        return fleet;
    }

    private static BenchmarkInstance instance(Family family, long seed, List<TestNode> customers,
            List<TestTrackable> fleet, EdgeCostModel edgeCosts, boolean demandCapacity) {
        return new BenchmarkInstance(family.label(), seed, TestNode.origin("O", 0, 0), TestNode.destination("D", 0, 0),
                Collections.unmodifiableList(customers), Collections.unmodifiableList(fleet), edgeCosts,
                demandCapacity);
    }

    // ---------------------------------------------------------------- model

    /**
     * The instance families.
     */
    public enum Family {
        UNIFORM, CLUSTERED, GEOGRAPHICAL, ASYMMETRIC, TIGHT, SPARE, MIXED, DEMAND, LONG_ROUTES;

        /**
         * The family with the given label.
         *
         * @param label a label as returned by {@link #label()}
         * @return the family
         */
        public static Family of(String label) {
            for (Family family : values()) {
                if (family.label().equals(label)) {
                    return family;
                }
            }
            throw new IllegalArgumentException("Unknown family " + label);
        }

        /**
         * The label used in reports and on the command line: the lower-case name with {@code -} for {@code _}.
         *
         * @return the label
         */
        public String label() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /**
     * Road distance in metres: the euclidean distance of the coordinates times a constant detour factor
     * {@code numerator / denominator}, rounded half up to an integer ({@code Math.round}). Symmetric, zero on the
     * diagonal, and metric up to that rounding. IEEE arithmetic makes it identical on every JVM.
     *
     * @param numerator   the detour factor's numerator, e.g. {@code 13}
     * @param denominator the detour factor's denominator, e.g. {@code 10}
     */
    public record RoadDistance(int numerator, int denominator) implements EdgeCostModel {

        @Override
        public long cost(TestNode from, TestNode to) {
            double dx = (double) from.getX() - to.getX();
            double dy = (double) from.getY() - to.getY();
            return Math.round(Math.sqrt(dx * dx + dy * dy) * numerator / denominator);
        }
    }

    /**
     * Directed costs on a sloped terrain with a one-way grid, all in integer arithmetic:
     * {@code c(i, j) = |xi - xj| + |yi - yj| + 4 · max(0, h(j) - h(i)) + max(0, xi - xj) / 4} with the terrain height
     * {@code h(x, y) = (x + 5 000) / 20 + 150 · |((y + 5 000) mod 2 500) - 1 250| / 1 250} (integer divisions; a slope
     * rising eastward by 0 to 500 plus east-west ridges of 150 every 2 500). Climbing costs four times its height, and
     * driving westward costs a quarter of the westward distance extra. Zero on the diagonal; {@code c(i, j) != c(j, i)}
     * whenever the endpoints differ in height or in {@code x}; the triangle inequality holds up to the rounding of the
     * westward term (a quasi-metric), so tours are not reversible at equal cost.
     */
    public record SlopeCosts() implements EdgeCostModel {

        /**
         * The terrain height at a position.
         *
         * @param x the x coordinate
         * @param y the y coordinate
         * @return the height
         */
        public static int height(int x, int y) {
            return (x + SPAN / 2) / 20 + 150 * Math.abs(Math.floorMod(y + SPAN / 2, 2_500) - 1_250) / 1_250;
        }

        @Override
        public long cost(TestNode from, TestNode to) {
            long distance = Math.abs((long) from.getX() - to.getX()) + Math.abs((long) from.getY() - to.getY());
            long climb = Math.max(0, height(to.getX(), to.getY()) - height(from.getX(), from.getY()));
            long westward = Math.max(0, (long) from.getX() - to.getX());
            return distance + 4 * climb + westward / 4;
        }
    }

}
