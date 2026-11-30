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

package com.github.liliumsoftware.optimization.website;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.clarkewright.AbstractClarkeWrightAlgorithm;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.domain.Trackable;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.localsearch.AbstractTwoOptAlgorithm;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The quick start of the website (docs/getting-started/quick-start.md), compiled and run: a minimal, self-contained
 * domain (stops, routes, vehicles, distances, a fleet) and a Clarke-Wright construction improved by 2-opt. The page
 * includes the sections between the {@code --8<--} markers verbatim, so every line shown there compiles here.
 */
class QuickStartExampleTest {

    @Test
    void plansEveryStopOnTheFleet() {
        // --8<-- [start:run]
        Stop depot = new Stop("depot", Nodeable.Type.ORIGIN, 0, 0);
        Stop end = new Stop("depot-end", Nodeable.Type.DESTINATION, 0, 0);
        List<Stop> customers = List.of(
                new Stop("A", Nodeable.Type.CUSTOMER, -40, 30), new Stop("B", Nodeable.Type.CUSTOMER, -25, 55),
                new Stop("C", Nodeable.Type.CUSTOMER, -60, 50), new Stop("D", Nodeable.Type.CUSTOMER, 35, 40),
                new Stop("E", Nodeable.Type.CUSTOMER, 60, 25), new Stop("F", Nodeable.Type.CUSTOMER, 45, 65),
                new Stop("G", Nodeable.Type.CUSTOMER, 10, -50), new Stop("H", Nodeable.Type.CUSTOMER, -15, -35));

        Distances costs = new Distances();
        List<Stop> everyNode = new ArrayList<>(customers);
        everyNode.add(depot);
        everyNode.add(end);
        costs.initializeCostMatrix(everyNode); // every node, once, before any algorithm runs

        List<Vehicle> vehicles = List.of(new Vehicle("van-1", 3), new Vehicle("van-2", 3), new Vehicle("van-3", 3));
        FitsVehicle rule = new FitsVehicle();
        Savings savings = new Savings(costs, new Fleet(vehicles), new TwoOpt(costs, rule), end);
        List<Route> routes = savings.plan(depot, customers);

        for (Route route : routes) {
            System.out.printf("%s on %s: %s, cost %d%n", route.getCode(), route.getTrackable().code(),
                    route.getCustomers().stream().map(Stop::code).toList(), route.getCost());
        }
        // --8<-- [end:run]

        assertThat(routes).hasSize(3);
        assertThat(routes).allSatisfy(route -> {
            assertThat(route.getTrackable()).isNotNull();
            assertThat(route.getCustomerCount()).isLessThanOrEqualTo(route.getTrackable().capacity());
            assertThat(route.getNodes().getFirst()).isEqualTo(depot);
            assertThat(route.getNodes().getLast()).isEqualTo(end);
            assertThat(costs.calculateCost(route.copy())).isEqualTo(route.getCost());
        });
        assertThat(routes.stream().flatMap(route -> route.getCustomers().stream()))
                .containsExactlyInAnyOrderElementsOf(customers);
        assertThat(routes.stream().map(Route::getTrackable).distinct()).hasSize(3);
    }

    // --8<-- [start:stop]

    /** A stop: the depot's start (ORIGIN), its end (DESTINATION) or a customer. */
    record Stop(String code, Type type, int x, int y) implements Nodeable<Stop> {

        @Override
        public String getCode() {
            return code;
        }

        @Override
        public Type getType() {
            return type;
        }

        @Override
        public Stop copy() {
            return new Stop(code, type, x, y); // a record is immutable; a copy is equal to its source
        }

        long distanceTo(Stop other) {
            return Math.abs((long) x - other.x) + Math.abs((long) y - other.y); // any integral unit: metres, ms, ...
        }
    }
    // --8<-- [end:stop]

    // --8<-- [start:vehicle]

    /** A vehicle with room for {@code capacity} stops. */
    record Vehicle(String code, int capacity) implements Trackable<Vehicle> {

        @Override
        public String getCode() {
            return code;
        }

        @Override
        public Vehicle copy() {
            return new Vehicle(code, capacity);
        }
    }
    // --8<-- [end:vehicle]

    // --8<-- [start:route]

    /** A route: the depot, its customers in visiting order, the depot again; and the vehicle driving it. */
    static final class Route implements Planable<Route, Stop, Vehicle> {

        private final String code;
        private final List<Stop> stops;
        private Vehicle vehicle;

        Route(String code, List<Stop> stops) {
            this.code = code;
            this.stops = new ArrayList<>(stops); // mutable: the algorithms reorder the stops of their copies
        }

        @Override
        public String getCode() {
            return code;
        }

        @Override
        public List<Stop> getNodes() {
            return stops;
        }

        @Override
        public Vehicle getTrackable() {
            return vehicle;
        }

        void setVehicle(Vehicle vehicle) {
            this.vehicle = vehicle;
        }

        @Override
        public long getCost() {
            long cost = 0; // always the cost of the current stops, never a cached value
            for (int i = 0; i + 1 < stops.size(); i++) {
                cost += stops.get(i).distanceTo(stops.get(i + 1));
            }
            return cost;
        }

        @Override
        public Route copy() {
            Route copy = new Route(code, stops.stream().map(Stop::copy).toList());
            copy.vehicle = vehicle == null ? null : vehicle.copy();
            return copy;
        }
    }
    // --8<-- [end:route]

    // --8<-- [start:costs]

    /** The cost source: here straight distances; in production an OSRM table, a database, a formula. */
    static final class Distances extends PathCostCalculation<Route, Stop, Long> {

        Distances() {
            super(OptimizationType.NO_RESTRICTION, Map.of());
        }

        @Override
        protected Long[][] getCostMatrix(List<Stop> stops) {
            Long[][] matrix = new Long[stops.size()][stops.size()];
            for (int i = 0; i < stops.size(); i++) {
                for (int j = 0; j < stops.size(); j++) {
                    matrix[i][j] = stops.get(i).distanceTo(stops.get(j));
                }
            }
            return matrix;
        }
    }
    // --8<-- [end:costs]

    // --8<-- [start:fleet]

    /** Which vehicle may drive which route: here, enough room for its customers. */
    static final class Fleet extends TrackableAssignment<Route, Vehicle> {

        Fleet(List<Vehicle> vehicles) {
            super(vehicles);
        }

        @Override
        protected boolean assign(Route route, Vehicle vehicle) {
            boolean fits = route.getCustomerCount() <= vehicle.capacity();
            route.setVehicle(fits ? vehicle : null);
            return fits;
        }

        @Override
        protected boolean assign(Route route, List<Vehicle> vehicles) {
            for (Vehicle vehicle : vehicles) { // offered in comparator order: smallest first
                if (assign(route, vehicle)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        protected Comparator<Vehicle> comparator(Route route) {
            return Comparator.comparingInt(Vehicle::capacity).thenComparing(Vehicle::code);
        }

        @Override
        protected TrackableCategory getCategory(Vehicle vehicle) {
            return new Size(vehicle.capacity()); // vehicles of one size are interchangeable
        }

        record Size(int capacity) implements TrackableCategory {
        }
    }
    // --8<-- [end:fleet]

    // --8<-- [start:checker]

    /** A route rule, judged on a route's final stop order: here, the vehicle's capacity. */
    static final class FitsVehicle implements FeasibilityChecker<Route> {

        @Override
        public FeasibilityResult getResult(Route route) {
            if (route.getTrackable() == null || route.getCustomerCount() <= route.getTrackable().capacity()) {
                return FeasibilityResult.FEASIBLE;
            }
            return new FeasibilityResult() {
                @Override
                public String getCause() {
                    return "capacity.exceeded";
                }

                @Override
                public Object[] getParams() {
                    return new Object[] {route.getTrackable().capacity()};
                }
            };
        }

        @Override
        public String getMessage(String key, Object... params) {
            return key + " " + List.of(params);
        }
    }
    // --8<-- [end:checker]

    // --8<-- [start:algorithms]

    /** 2-opt: the library searches, you build the reversed route. */
    static final class TwoOpt extends AbstractTwoOptAlgorithm<Route, Stop> {

        TwoOpt(Distances costs, FeasibilityChecker<Route> checker) {
            super(costs, checker);
        }

        @Override
        protected Route twoOptSwap(Route route, int i, int j) {
            List<Stop> reversed = calculateTwoOptSwap(route, i, j);
            route.getNodes().clear();
            route.getNodes().addAll(reversed);
            return route;
        }
    }

    /** Clarke-Wright savings: you create the routes, the library decides which ones to merge. */
    static final class Savings extends AbstractClarkeWrightAlgorithm<Route, Stop> {

        private final Stop end;

        Savings(Distances costs, Fleet fleet, TwoOpt twoOpt, Stop end) {
            super(costs, fleet, twoOpt, OptimizationType.NO_RESTRICTION);
            this.end = end;
        }

        @Override
        protected List<Route> getInitialPlans(Stop depot, List<Stop> customers) {
            List<Route> routes = new ArrayList<>(); // mutable: the library merges these routes in place
            for (Stop customer : customers) {
                routes.add(new Route("R-" + customer.code(), List.of(depot, customer, end)));
            }
            return routes;
        }

        @Override
        protected Route getNewPlan(Route route, List<Stop> stops) {
            return new Route(route.getCode(), stops);
        }

        @Override
        protected Comparator<Route> planComparator() {
            return Comparator.comparingLong(Route::getCost).thenComparing(Route::getCode);
        }
    }
    // --8<-- [end:algorithms]

}
