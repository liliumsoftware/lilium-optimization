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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Seeded instances on which a consumer-defined constraint binds, for the constraint tests. Each instance holds its
 * depots, customers, fleet and {@link ConstraintModel}, and a feasible, assigned input plan set for the improvement
 * algorithms, built by a test-local sequential nearest-neighbour construction (not by the library) that only appends a
 * customer when the model accepts the longer route with the route's unit, and closes a route after three to five
 * customers, so routes are feasible but improvable and merges are sometimes feasible. Customers lie in a 200 × 200
 * square around the first depot; costs, distances and travel times are Manhattan. Fleets: {@code n / 2} units of
 * mixed capacity (10, 15, 25) for the kinds with a demand capacity, {@code n / 4 + 1} such units per depot for
 * {@link Kind#MULTI_DEPOT}, and {@code n} units of capacity 1000 for the pure route rules.
 */
public final class ConstraintInstances {

    private static final int HALF_SPAN = 100;
    private static final int[] MIXED_CAPACITIES = {10, 15, 25};

    private ConstraintInstances() {
    }

    /**
     * An instance of {@code kind} with {@code n} customers; {@code closed} routes return to a destination at the
     * origin's position ({@link Kind#MULTI_DEPOT} is always closed).
     */
    public static Instance generate(Kind kind, long seed, int n, boolean closed) {
        Random random = new Random(seed * 31 + kind.ordinal());
        boolean returns = closed || kind == Kind.MULTI_DEPOT;
        List<TestNode> origins = new ArrayList<>();
        Map<String, TestNode> destinations = new LinkedHashMap<>();
        if (kind == Kind.MULTI_DEPOT) {
            origins.add(TestNode.origin("O1", -60, -60));
            origins.add(TestNode.origin("O2", 60, -60));
            origins.add(TestNode.origin("O3", 0, 70));
        } else {
            origins.add(TestNode.origin("O", 0, 0));
        }
        if (returns) {
            for (TestNode origin : origins) {
                destinations.put(origin.getCode(), TestNode.destination("D" + origin.getCode().substring(1),
                        origin.getX(), origin.getY()));
            }
        }
        List<TestNode> customers = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int x = random.nextInt(2 * HALF_SPAN) - HALF_SPAN;
            int y = random.nextInt(2 * HALF_SPAN) - HALF_SPAN;
            int demand = switch (kind) {
                case CAPACITY, MULTI_DEPOT, ZONED_CAPACITY, COMBINED -> 1 + random.nextInt(9);
                default -> 1 + random.nextInt(3);
            };
            String zone = kind == Kind.ZONED_CAPACITY ? quadrant(x, y) : "NoZone";
            customers.add(TestNode.customer(String.format("C%02d", i), zone, x, y, demand));
        }
        List<TestTrackable> fleet = fleet(kind, origins, n);
        ConstraintModel model = model(kind, random, origins, destinations, customers, fleet);
        Instance draft = new Instance(kind + "(seed=" + seed + (returns ? ", closed" : ", open") + ")", kind,
                List.copyOf(origins), Map.copyOf(destinations), List.copyOf(customers), List.copyOf(fleet), model,
                List.of());
        return new Instance(draft.name(), kind, draft.origins(), draft.destinations(), draft.customers(),
                draft.fleet(), model, List.copyOf(construct(draft, random)));
    }

    /**
     * Quadrant zones Z1 (x, y ≥ 0), Z2 (x &lt; 0 ≤ y), Z3 (x, y &lt; 0), Z4 (y &lt; 0 ≤ x).
     */
    public static String quadrant(int x, int y) {
        if (x >= 0) {
            return y >= 0 ? "Z1" : "Z4";
        }
        return y >= 0 ? "Z2" : "Z3";
    }

    /**
     * The neighbours of the quadrant zones under {@link OptimizationType#LOCATION_ZONE}: Z1 with Z2, Z3 with Z4, each
     * zone with itself.
     */
    public static Map<String, List<String>> quadrantNeighbors() {
        return Map.of("Z1", List.of("Z1", "Z2"), "Z2", List.of("Z2", "Z1"), "Z3", List.of("Z3", "Z4"),
                "Z4", List.of("Z4", "Z3"));
    }

    private static List<TestTrackable> fleet(Kind kind, List<TestNode> origins, int n) {
        List<TestTrackable> fleet = new ArrayList<>();
        switch (kind) {
            case CAPACITY, ZONED_CAPACITY, COMBINED -> {
                for (int i = 0; i < n / 2; i++) {
                    fleet.add(new TestTrackable(String.format("T%02d", i), MIXED_CAPACITIES[i % 3]));
                }
            }
            case MULTI_DEPOT -> {
                for (TestNode origin : origins) {
                    for (int i = 0; i < n / 4 + 1; i++) {
                        fleet.add(new TestTrackable(origin.getCode() + "-T" + i, MIXED_CAPACITIES[i % 3]));
                    }
                }
            }
            default -> {
                for (int i = 0; i < n; i++) {
                    fleet.add(new TestTrackable(String.format("T%02d", i), 1000));
                }
            }
        }
        return fleet;
    }

    private static ConstraintModel model(Kind kind, Random random, List<TestNode> origins,
            Map<String, TestNode> destinations, List<TestNode> customers, List<TestTrackable> fleet) {
        ConstraintModel model = new ConstraintModel();
        TestNode origin = origins.getFirst();
        TestNode destination = destinations.get(origin.getCode());
        switch (kind) {
            case CAPACITY, ZONED_CAPACITY -> model.withDemandCapacity(fleet);
            case DISTANCE -> {
                long longest = customers.stream().mapToLong(c -> model.distance(seed(origin, c, destination)))
                        .max().orElse(0);
                model.withMaxDistance(longest + HALF_SPAN / 2);
            }
            case DURATION -> {
                model.withServiceTimes(serviceTimes(random, customers, 10, 40));
                long longest = customers.stream().mapToLong(c -> model.duration(seed(origin, c, destination)))
                        .max().orElse(0);
                model.withMaxDuration(longest + HALF_SPAN);
            }
            case TIME_WINDOWS -> timeWindows(model, random, origin, destination, customers);
            case COMBINED -> {
                model.withDemandCapacity(fleet);
                timeWindows(model, random, origin, destination, customers);
                long longest = customers.stream().mapToLong(c -> model.duration(seed(origin, c, destination)))
                        .max().orElse(0);
                model.withMaxDuration(longest + 3 * HALF_SPAN);
            }
            case MULTI_DEPOT -> {
                Map<String, String> unitDepots = new HashMap<>();
                for (TestTrackable unit : fleet) {
                    unitDepots.put(unit.getCode(), unit.getCode().substring(0, unit.getCode().indexOf('-')));
                }
                Map<String, String> returnDepots = new HashMap<>();
                destinations.forEach((from, to) -> returnDepots.put(from, to.getCode()));
                model.withDemandCapacity(fleet).withDepots(unitDepots, returnDepots);
            }
            default -> throw new IllegalArgumentException(kind.name());
        }
        return model;
    }

    /**
     * Time windows every customer can meet on its own: service 5 to 20, an earliest start in {@code [0, 600]}, a width
     * of 60 to 200, moved later when the customer cannot be reached in time; depot horizon 1000.
     */
    private static void timeWindows(ConstraintModel model, Random random, TestNode origin, TestNode destination,
            List<TestNode> customers) {
        final long horizon = 1000;
        model.withServiceTimes(serviceTimes(random, customers, 5, 20)).withHorizon(horizon);
        Map<String, long[]> windows = new HashMap<>();
        for (TestNode customer : customers) {
            long earliest = random.nextInt(601);
            long latest = earliest + 60 + random.nextInt(141);
            long reach = model.travel(origin, customer);
            if (latest < reach) {
                latest = reach + 60;
            }
            windows.put(customer.getCode(), new long[] {earliest, latest});
        }
        model.withTimeWindows(windows);
        for (TestNode customer : customers) {
            assertThat(model.schedule(seed(origin, customer, destination)).violation())
                    .as("customer %s can be served alone", customer).isNull();
        }
    }

    private static Map<String, Long> serviceTimes(Random random, List<TestNode> customers, int min, int max) {
        Map<String, Long> times = new HashMap<>();
        for (TestNode customer : customers) {
            times.put(customer.getCode(), (long) (min + random.nextInt(max - min + 1)));
        }
        return times;
    }

    private static List<TestNode> seed(TestNode origin, TestNode customer, TestNode destination) {
        List<TestNode> nodes = new ArrayList<>(List.of(origin, customer));
        if (destination != null) {
            nodes.add(destination);
        }
        return nodes;
    }

    /**
     * The sequential construction: per depot (each customer belongs to its nearest depot), routes are opened on the
     * depot's units in fleet order and grown by the feasible customer nearest to the last stop (under time windows,
     * the one whose service can start first), up to three to five customers.
     */
    private static List<TestPlan> construct(Instance instance, Random random) {
        List<TestPlan> plans = new ArrayList<>();
        List<TestTrackable> units = new ArrayList<>(instance.fleet());
        boolean timed = instance.kind() == Kind.TIME_WINDOWS || instance.kind() == Kind.COMBINED;
        for (TestNode origin : instance.origins()) {
            List<TestNode> remaining = new ArrayList<>(instance.customers().stream()
                    .filter(c -> instance.nearestOrigin(c) == origin).toList());
            while (!remaining.isEmpty()) {
                TestTrackable unit = units.stream().filter(u -> instance.model().depotOf(u) == null
                        || instance.model().depotOf(u).equals(origin.getCode())).findFirst().orElseThrow();
                units.remove(unit);
                TestPlan plan = instance.plan("P" + plans.size(), origin, List.of());
                plan.setTrackable(unit);
                if (instance.kind() == Kind.ZONED_CAPACITY) {
                    // the route takes the zone of its first customer and only customers that zone lists
                    TestNode first = next(instance, plan, remaining, timed);
                    plan = instance.plan(plan.getCode(), origin, List.of(), first.getZone());
                    plan.setTrackable(unit);
                }
                int cap = 3 + random.nextInt(3);
                while (plan.getCustomerCount() < cap) {
                    TestNode next = next(instance, plan, remaining, timed);
                    if (next == null) {
                        break;
                    }
                    plan = append(instance, plan, next);
                    remaining.remove(next);
                }
                assertThat(plan.getCustomerCount()).as("a customer no route can serve: %s", remaining).isPositive();
                plans.add(plan);
            }
        }
        instance.model().assertSatisfied(plans);
        return plans;
    }

    private static TestNode next(Instance instance, TestPlan plan, List<TestNode> remaining, boolean timed) {
        TestNode last = plan.getCustomerCount() == 0 ? plan.getOrigin() : plan.getCustomers().getLast();
        Comparator<TestNode> order = timed
                ? Comparator.comparingLong(c -> start(instance, append(instance, plan, c)))
                : Comparator.comparingLong(c -> PlanInvariants.edgeCost(last, c));
        List<String> zones = quadrantNeighbors().get(plan.getZone());
        return remaining.stream().filter(c -> zones == null || zones.contains(c.getZone()))
                .filter(c -> instance.model().isFeasible(append(instance, plan, c)))
                .min(order.thenComparing(TestNode::getCode)).orElse(null);
    }

    private static long start(Instance instance, TestPlan plan) {
        return instance.model().schedule(plan.getNodes()).starts().getLast();
    }

    private static TestPlan append(Instance instance, TestPlan plan, TestNode customer) {
        List<TestNode> customers = new ArrayList<>(plan.getCustomers());
        customers.add(customer);
        TestPlan longer = instance.plan(plan.getCode(), plan.getOrigin(), customers, plan.getZone());
        longer.setTrackable(plan.getTrackable());
        return longer;
    }

    /**
     * What an instance's constraint is.
     */
    public enum Kind {
        /** Demand capacity on a mixed fleet (10, 15 and 25 demand units; demands 1 to 9). */
        CAPACITY,
        /** Maximum route distance: the longest single-customer route plus a quarter of the span. */
        DISTANCE,
        /** Maximum route duration (travel plus service times of 10 to 40). */
        DURATION,
        /** Time windows with waiting, service times and a depot horizon. */
        TIME_WINDOWS,
        /** Three depots, each with its own units (mixed capacities), closed routes back to their origin. */
        MULTI_DEPOT,
        /** {@link #CAPACITY} with customers zoned by quadrant ({@link #quadrantNeighbors()}). */
        ZONED_CAPACITY,
        /** Demand capacity, time windows and a maximum duration at once. */
        COMBINED;

        /**
         * Whether a rule of this kind depends on the unit a route holds (capacity, depot binding).
         */
        public boolean hasResourceRules() {
            return this == CAPACITY || this == MULTI_DEPOT || this == ZONED_CAPACITY || this == COMBINED;
        }
    }

    /**
     * One instance.
     *
     * @param name         a readable name with kind, seed and shape
     * @param kind         the constraint
     * @param origins      the depots routes start from
     * @param destinations the return depot of each origin, by origin code; empty for open routes
     * @param customers    the customers
     * @param fleet        the resources, one unit each
     * @param model        the constraints
     * @param plans        a feasible, assigned input; never handed to an algorithm (use {@link #input()})
     */
    public record Instance(String name, Kind kind, List<TestNode> origins, Map<String, TestNode> destinations,
                           List<TestNode> customers, List<TestTrackable> fleet, ConstraintModel model,
                           List<TestPlan> plans) {

        public boolean closed() {
            return !destinations.isEmpty();
        }

        public TestNode origin() {
            return origins.getFirst();
        }

        /**
         * The destination of the first origin, or {@code null} for open routes.
         */
        public TestNode destination() {
            return destinations.get(origin().getCode());
        }

        public TestNode destinationOf(TestNode origin) {
            return destinations.get(origin.getCode());
        }

        public List<TestNode> allNodes() {
            List<TestNode> nodes = new ArrayList<>(origins);
            nodes.addAll(customers);
            nodes.addAll(destinations.values().stream().sorted(Comparator.comparing(TestNode::getCode)).toList());
            return nodes;
        }

        /**
         * A cost calculation over every node, unrestricted.
         */
        public MatrixCostCalculation calculation() {
            return calculation(OptimizationType.NO_RESTRICTION, Map.of());
        }

        public MatrixCostCalculation calculation(OptimizationType type, Map<String, List<String>> neighbors) {
            MatrixCostCalculation calculation = new MatrixCostCalculation(type, neighbors);
            calculation.initializeCostMatrix(allNodes());
            return calculation;
        }

        /**
         * A fresh deep copy of the feasible input in a mutable list.
         */
        public List<TestPlan> input() {
            return PlanInvariants.deepCopyMutable(plans);
        }

        public TestNode nearestOrigin(TestNode customer) {
            return origins.stream().min(Comparator.comparingLong((TestNode o) -> PlanInvariants.edgeCost(o, customer))
                    .thenComparing(TestNode::getCode)).orElseThrow();
        }

        /**
         * The customers whose nearest depot is {@code origin}.
         */
        public List<TestNode> customersOf(TestNode origin) {
            return customers.stream().filter(c -> nearestOrigin(c) == origin).toList();
        }

        /**
         * A route {@code origin, customers…[, destination of origin]}, without a unit.
         */
        public TestPlan plan(String code, TestNode origin, List<TestNode> planCustomers) {
            return plan(code, origin, planCustomers, "NoZone");
        }

        /**
         * A route {@code origin, customers…[, destination of origin]} in {@code zone}, without a unit.
         */
        public TestPlan plan(String code, TestNode origin, List<TestNode> planCustomers, String zone) {
            List<TestNode> nodes = new ArrayList<>();
            nodes.add(origin);
            nodes.addAll(planCustomers);
            TestNode destination = destinationOf(origin);
            if (destination != null) {
                nodes.add(destination);
            }
            return new TestPlan(code, nodes, zone);
        }
    }

}
