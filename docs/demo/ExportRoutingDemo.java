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

import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/** Exports actual library results for the README animations, using the test support domain. */
public final class ExportRoutingDemo {

    private ExportRoutingDemo() {
    }

    public static void main(String[] args) throws Exception {
        int[][] coordinates = {
                {-70, 35}, {-55, 65}, {-90, 62}, {-100, 25}, {-68, 7}, {-40, 40},
                {45, 55}, {75, 70}, {100, 40}, {68, 20}, {105, 5}, {40, 5},
                {-40, -45}, {-20, -80}, {10, -60}, {38, -85}, {55, -40}, {-5, -30}
        };
        TestNode origin = TestNode.origin("O", 0, 0);
        TestNode destination = TestNode.destination("D", 0, 0);
        List<TestNode> customers = IntStream.range(0, coordinates.length)
                .mapToObj(i -> TestNode.customer("%02d".formatted(i + 1),
                        coordinates[i][0], coordinates[i][1], 1)).toList();
        List<TestNode> nodes = new ArrayList<>(customers);
        nodes.add(origin);
        nodes.add(destination);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        List<Story> stories = List.of(
                improve(calculation, origin, destination, customers),
                construct(calculation, origin, destination, customers));
        Files.writeString(Path.of(args[0]), JsonMapper.builder().build()
                .writerWithDefaultPrettyPrinter().writeValueAsString(stories) + "\n");
    }

    private static Story improve(MatrixCostCalculation calculation, TestNode origin, TestNode destination,
            List<TestNode> customers) {
        List<TestTrackable> fleet = fleet(6, 8);
        TestAssignment assignment = new TestAssignment(fleet);
        var feasibility = new MaxCustomersFeasibilityChecker(8);
        var twoOpt = new TestTwoOpt(calculation, feasibility);
        var insertion = new TestInsertion(calculation, feasibility, false);
        List<TestNode> shuffled = new ArrayList<>(customers);
        Collections.shuffle(shuffled, new Random(0));
        List<TestPlan> plans = new ArrayList<>();
        for (int route = 0; route < 6; route++) {
            List<TestNode> stops = new ArrayList<>();
            stops.add(origin);
            stops.addAll(shuffled.subList(route * 3, route * 3 + 3));
            stops.add(destination);
            TestPlan plan = new TestPlan("R" + (route + 1), stops);
            plan.setTrackable(fleet.get(route));
            plans.add(plan);
        }
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Initial plans", "A feasible starting point.",
                "Six vehicles, three stops each.", plans, calculation, origin, destination, customers));
        plans = new ArrayList<>(plans.stream().map(twoOpt::apply).toList());
        stages.add(snapshot("2-opt", "Reorder stops within each route.",
                "Reverse segments when cost improves.", plans, calculation, origin, destination, customers));
        plans = new ArrayList<>(new TestMerge(calculation, assignment, twoOpt).apply(plans));
        stages.add(snapshot("Merge", "Combine compatible routes.",
                "Consolidate six vehicles into three.", plans, calculation, origin, destination, customers));
        plans = new ArrayList<>(new TestExchange(calculation, assignment, twoOpt, insertion,
                ExchangeRelocateType.SIMPLE, 3, 1, true).apply(plans));
        stages.add(snapshot("Exchange", "Swap stops between routes.",
                "Find a better division of the work.", plans, calculation, origin, destination, customers));
        plans = new ArrayList<>(new TestRelocate(calculation, assignment, twoOpt, insertion,
                ExchangeRelocateType.SIMPLE, 4, 1).apply(plans));
        stages.add(snapshot("Relocate", "Move stops to another route.",
                "Keep every vehicle within capacity.", plans, calculation, origin, destination, customers));
        plans = new ArrayList<>(new TestDestroyRepair(calculation, assignment, twoOpt, insertion, 3, 0).apply(plans));
        stages.add(snapshot("Destroy & repair", "Remove and reinsert stop chains.",
                "Search a larger neighbourhood.", plans, calculation, origin, destination, customers));
        for (int i = 1; i < stages.size(); i++) {
            if (stages.get(i).cost() >= stages.get(i - 1).cost()) {
                throw new IllegalStateException("Each improvement stage must improve this demonstration fixture");
            }
        }
        return new Story("routing-demo", "A better route. A lighter fleet.",
                "Five improvement heuristics, one continuous planning run.", stages);
    }

    private static Story construct(MatrixCostCalculation calculation, TestNode origin, TestNode destination,
            List<TestNode> customers) {
        List<TestNode> initial = customers.subList(0, 13);
        TestAssignment assignment = new TestAssignment(fleet(3, 6));
        List<Stage> stages = new ArrayList<>();
        stages.add(new Stage("Requests", "Start with thirteen delivery stops.",
                "The depot is ready; routes are not built yet.", 0,
                initial.stream().map(ExportRoutingDemo::stop).toList(), List.of()));
        List<TestPlan> plans = new ArrayList<>(new TestClarkeWright(calculation, assignment,
                new RecostingLocalSearch(calculation), destination).plan(origin, initial));
        stages.add(snapshot("Clarke-Wright", "Construct routes using savings.",
                "Assign a vehicle to every route.", plans, calculation, origin, destination, initial));
        new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(6), false)
                .insert(plans, customers.subList(13, 18));
        stages.add(snapshot("Cheapest insertion", "Five more stops arrive.",
                "Insert each at its cheapest feasible slot.", plans, calculation, origin, destination, customers));
        if (plans.size() != 3 || PlanInvariants.customersOf(plans).size() != 18) {
            throw new IllegalStateException("Construction must serve all eighteen stops on three routes");
        }
        return new Story("routing-construction", "From delivery stops to dispatch.",
                "Build the first routes, then make room for new requests.", stages);
    }

    private static List<TestTrackable> fleet(int count, int capacity) {
        return IntStream.range(0, count)
                .mapToObj(i -> new TestTrackable("V" + (i + 1), capacity)).toList();
    }

    private static Stop stop(TestNode node) {
        return new Stop(node.getCode(), node.getX(), node.getY());
    }

    private static Stage snapshot(String name, String description, String detail, List<TestPlan> plans,
            MatrixCostCalculation calculation, TestNode origin, TestNode destination, List<TestNode> customers) {
        PlanInvariants.assertValidSolution(plans, origin, destination, customers);
        PlanInvariants.assertEveryPlanHasTrackable(plans);
        PlanInvariants.assertLibraryCostMatchesIndependentCost(plans, calculation::calculateCost);
        List<Route> routes = plans.stream().map(plan -> new Route(plan.getCode(), plan.getTrackable().getCode(),
                plan.getTrackable().getCapacity(), plan.getCost(),
                plan.getNodes().stream().map(ExportRoutingDemo::stop).toList())).toList();
        return new Stage(name, description, detail, PlanInvariants.referenceTotalCost(plans),
                customers.stream().map(ExportRoutingDemo::stop).toList(), routes);
    }

    public record Stop(String code, int x, int y) {
    }

    public record Route(String code, String vehicle, int capacity, long cost, List<Stop> stops) {
    }

    public record Stage(String name, String description, String detail, long cost,
                        List<Stop> customers, List<Route> routes) {
    }

    public record Story(String id, String title, String subtitle, List<Stage> stages) {
    }
}
