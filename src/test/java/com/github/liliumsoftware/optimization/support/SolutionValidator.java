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

import com.github.liliumsoftware.optimization.calculation.CostCalculation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Counts the constraint violations of a solution against its {@link BenchmarkInstance}, independently of the library:
 * the expectations come from the instance (its customers, its fleet with its capacities, its {@link
 * BenchmarkInstance#load} rule and its own edge costs), never from what the plans or the algorithms report about
 * themselves. Unlike the assertion helpers of {@link PlanInvariants} it does not stop at the first problem: every
 * violation is counted, so an evaluation run can report how many there were (there should be none).
 *
 * <p>Checked, each counted per occurrence:
 * <ul>
 * <li>{@code duplicate}: a customer served a second time (in the same or another route);</li>
 * <li>{@code unknown}: a customer stop that is not a customer of the instance (or whose demand was altered);</li>
 * <li>{@code layout}: a route that does not start at the origin, does not end at the destination, or holds a depot
 *     between its ends;</li>
 * <li>{@code noUnit}: a route with customers but no vehicle;</li>
 * <li>{@code foreignUnit}: a vehicle that is not a unit of the fleet (unknown code or index other than 0);</li>
 * <li>{@code sharedUnit}: a vehicle that serves a second route;</li>
 * <li>{@code overCapacity}: a route whose load (unknown stops included, by their own demand) exceeds the capacity of
 *     the fleet's unit with that code;</li>
 * <li>{@code costMismatch}: a route whose cost by the library's matrix (when a calculation is given) differs from the
 *     instance's own edge costs (not asked for routes with an unknown customer, which the matrix cannot cost).</li>
 * </ul>
 * Customers that no route serves are not a violation (the library's contract lets an algorithm leave customers it
 * cannot place); they are reported as {@link Report#unserved()} and judged as solution quality. Empty routes (no
 * customer) are reported as {@link Report#emptyRoutes()}, also not a violation.
 */
public final class SolutionValidator {

    private SolutionValidator() {
    }

    /**
     * Validates {@code plans} against {@code instance}.
     *
     * @param instance    the instance the plans claim to solve
     * @param plans       the solution
     * @param calculation the library's cost model whose route cost is compared with the instance's, or {@code null}
     *                    to skip that check
     * @return the counts and the first messages
     */
    public static Report validate(BenchmarkInstance instance, List<TestPlan> plans,
            CostCalculation<TestPlan, TestNode> calculation) {
        Map<String, TestNode> customers = new HashMap<>();
        for (TestNode customer : instance.customers()) {
            customers.put(customer.getCode(), customer);
        }
        Map<String, TestTrackable> fleet = new HashMap<>();
        for (TestTrackable unit : instance.fleet()) {
            fleet.put(unit.getCode(), unit);
        }
        Counter counter = new Counter();
        Set<String> served = new HashSet<>();
        Set<String> units = new HashSet<>();
        int emptyRoutes = 0;
        for (TestPlan plan : plans) {
            List<TestNode> nodes = plan.getNodes();
            checkLayout(instance, plan, counter);
            long load = 0;
            int stops = 0;
            boolean unknown = false;
            for (TestNode node : nodes) {
                if (node.getType() != TestNode.Type.CUSTOMER) {
                    continue;
                }
                stops++;
                TestNode known = customers.get(node.getCode());
                if (known == null || known.getDemand() != node.getDemand()) {
                    counter.add("unknown", "route " + plan.getCode() + " serves unknown customer " + node);
                    unknown = true;
                    load += instance.load(node);
                    continue;
                }
                if (!served.add(node.getCode())) {
                    counter.add("duplicate", "customer " + node.getCode() + " served again by " + plan.getCode());
                }
                load += instance.load(known);
            }
            if (stops == 0) {
                emptyRoutes++;
            }
            checkUnit(plan, stops, load, fleet, units, counter);
            if (calculation != null && !unknown) {
                long library = calculation.calculateCost(plan);
                long own = instance.cost(nodes);
                if (library != own) {
                    counter.add("costMismatch", "route " + plan.getCode() + " costs " + library
                            + " by the library's matrix but " + own + " by the instance");
                }
            }
        }
        int unserved = 0;
        for (String code : customers.keySet()) {
            unserved += served.contains(code) ? 0 : 1;
        }
        return new Report(Map.copyOf(counter.counts), unserved, emptyRoutes, List.copyOf(counter.messages));
    }

    private static void checkLayout(BenchmarkInstance instance, TestPlan plan, Counter counter) {
        List<TestNode> nodes = plan.getNodes();
        boolean starts = !nodes.isEmpty() && nodes.getFirst().getType() == TestNode.Type.ORIGIN
                && nodes.getFirst().getCode().equals(instance.origin().getCode());
        boolean ends = nodes.size() > 1 && nodes.getLast().getType() == TestNode.Type.DESTINATION
                && nodes.getLast().getCode().equals(instance.destination().getCode());
        boolean interiorDepot = false;
        for (int i = 1; i < nodes.size() - 1; i++) {
            interiorDepot |= nodes.get(i).getType() != TestNode.Type.CUSTOMER;
        }
        if (!starts || !ends || interiorDepot) {
            counter.add("layout", "route " + plan.getCode() + " is not origin, customers…, destination: " + nodes);
        }
    }

    private static void checkUnit(TestPlan plan, int stops, long load, Map<String, TestTrackable> fleet,
            Set<String> units, Counter counter) {
        TestTrackable unit = plan.getTrackable();
        if (unit == null) {
            if (stops > 0) {
                counter.add("noUnit", "route " + plan.getCode() + " has customers but no vehicle");
            }
            return;
        }
        TestTrackable original = fleet.get(unit.getCode());
        if (original == null || unit.getIndex() != 0) {
            counter.add("foreignUnit", "route " + plan.getCode() + " uses " + unit + ", not a unit of the fleet");
            return;
        }
        if (!units.add(unit.getCode())) {
            counter.add("sharedUnit", "vehicle " + unit + " serves a second route, " + plan.getCode());
        }
        if (load > original.getCapacity()) {
            counter.add("overCapacity", "route " + plan.getCode() + " loads " + load + " on " + unit
                    + " of capacity " + original.getCapacity());
        }
    }

    /**
     * The outcome of a validation.
     *
     * @param counts      the number of violations per kind (only kinds that occurred)
     * @param unserved    the customers of the instance that no route serves
     * @param emptyRoutes the routes without a customer
     * @param messages    a description of the first violations (at most 20)
     */
    public record Report(Map<String, Integer> counts, int unserved, int emptyRoutes, List<String> messages) {

        /**
         * The total number of violations.
         *
         * @return the sum of {@link #counts()}
         */
        public int violations() {
            return counts.values().stream().mapToInt(Integer::intValue).sum();
        }

        /**
         * The number of violations of one kind.
         *
         * @param kind the kind, e.g. {@code overCapacity}
         * @return the count, {@code 0} if none
         */
        public int count(String kind) {
            return counts.getOrDefault(kind, 0);
        }
    }

    /**
     * Collects counts and the first messages.
     */
    private static final class Counter {
        private static final int MAX_MESSAGES = 20;
        private final Map<String, Integer> counts = new HashMap<>();
        private final List<String> messages = new ArrayList<>();

        void add(String kind, String message) {
            counts.merge(kind, 1, Integer::sum);
            if (messages.size() < MAX_MESSAGES) {
                messages.add(message);
            }
        }
    }

}
