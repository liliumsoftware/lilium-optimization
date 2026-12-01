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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.cluster.AbstractKMedoidsAlgorithm;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.split.ZoneSplitAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MaxCustomersFeasibilityChecker;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestNodeBalance;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import com.github.liliumsoftware.optimization.support.TestTwoOptStar;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;

/**
 * Exports actual library results for the website's route players, one story per algorithm, using the test support
 * domain. Every stage is a real plan set: each one is checked with {@link PlanInvariants} here and independently again
 * by {@code RenderSite} before it is drawn. The eighteen stops are the same as in the README demos (three districts:
 * stops 01–06 west, 07–12 east, 13–18 south), so every story shares one map.
 */
public final class ExportSiteDemos {

    private static final int[][] COORDINATES = {
            {-70, 35}, {-55, 65}, {-90, 62}, {-100, 25}, {-68, 7}, {-40, 40},
            {45, 55}, {75, 70}, {100, 40}, {68, 20}, {105, 5}, {40, 5},
            {-40, -45}, {-20, -80}, {10, -60}, {38, -85}, {55, -40}, {-5, -30}
    };
    private static final String[] ZONES = {"West", "East", "South"};

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode destination = TestNode.destination("D", 0, 0);
    private final List<TestNode> customers = IntStream.range(0, COORDINATES.length)
            .mapToObj(i -> TestNode.customer(code(i), ZONES[i / 6], COORDINATES[i][0], COORDINATES[i][1], 1))
            .toList();
    private final Map<String, TestNode> byCode = new LinkedHashMap<>();

    private ExportSiteDemos() {
        customers.forEach(customer -> byCode.put(customer.getCode(), customer));
    }

    public static void main(String[] args) throws Exception {
        ExportSiteDemos demos = new ExportSiteDemos();
        List<Story> stories = List.of(
                demos.clarkeWright(),
                demos.insertion(),
                demos.twoOpt(),
                demos.orOpt(),
                demos.exchange(),
                demos.relocate(),
                demos.twoOptStar(),
                demos.destroyRepair(),
                demos.merge(),
                demos.balance(),
                demos.kMedoids(),
                demos.alns(),
                demos.zones());
        Files.writeString(Path.of(args[0]), JsonMapper.builder().build()
                .writerWithDefaultPrettyPrinter().writeValueAsString(stories) + "\n");
        for (Story story : stories) {
            System.out.printf("%-16s %2d stages  %s%n", story.id(), story.stages().size(),
                    story.stages().stream().map(stage -> Long.toString(stage.cost())).toList());
        }
    }

    // ------------------------------------------------------------------ stories

    private static List<TestTrackable> fleet(int count, int capacity) {
        return IntStream.range(0, count).mapToObj(i -> new TestTrackable("V" + (i + 1), capacity)).toList();
    }

    private static String code(int index) {
        return "%02d".formatted(index + 1);
    }

    private static void recost(List<TestPlan> plans, MatrixCostCalculation calculation) {
        plans.forEach(calculation::calculateCost);
    }

    private static String vehicle(TestPlan plan) {
        return plan.getTrackable() == null ? plan.getCode() : plan.getTrackable().getCode();
    }

    private static Set<String> codes(TestPlan plan) {
        Set<String> codes = new HashSet<>();
        plan.getCustomers().forEach(customer -> codes.add(customer.getCode()));
        return codes;
    }

    private static Set<Set<String>> partition(List<TestPlan> plans) {
        Set<Set<String>> partition = new HashSet<>();
        plans.forEach(plan -> partition.add(codes(plan)));
        return partition;
    }

    private static List<String> sequence(TestPlan plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    private static boolean sameRoutes(List<TestPlan> first, List<TestPlan> second) {
        Function<List<TestPlan>, List<String>> key = plans -> plans.stream()
                .map(plan -> sequence(plan) + "@" + vehicle(plan)).toList();
        return key.apply(first).equals(key.apply(second));
    }

    /** The recorded candidates, in order, that lower the route's cost: for a first-improvement search, its moves. */
    private static List<TestPlan> improvingSteps(TestPlan start, List<TestPlan> recorded) {
        List<TestPlan> steps = new ArrayList<>();
        long cost = PlanInvariants.referenceCost(start);
        for (TestPlan candidate : recorded) {
            long candidateCost = PlanInvariants.referenceCost(candidate);
            if (candidateCost < cost) {
                steps.add(candidate);
                cost = candidateCost;
            }
        }
        return steps;
    }

    private static void requireSameStops(TestPlan last, TestPlan returned) {
        if (!sequence(last).equals(sequence(returned))) {
            throw new IllegalStateException("The recorded moves end at " + sequence(last) + ", the algorithm returned "
                    + sequence(returned));
        }
    }

    private static void requireImproving(List<Stage> stages) {
        for (int i = 1; i < stages.size(); i++) {
            if (stages.get(i).cost() >= stages.get(i - 1).cost()) {
                throw new IllegalStateException("Stage '" + stages.get(i).name() + "' must lower the cost: "
                        + stages.stream().map(Stage::cost).toList());
            }
        }
    }

    private static List<Stop> stops(List<TestNode> nodes) {
        return nodes.stream().map(ExportSiteDemos::stop).toList();
    }

    private static Stop stop(TestNode node) {
        return new Stop(node.getCode(), node.getX(), node.getY(), node.getZone());
    }

    // ------------------------------------------------------------------ helpers

    private static Stage stage(String name, String description, List<TestPlan> plans, List<TestNode> shown) {
        List<Route> routes = plans.stream().map(plan -> new Route(plan.getCode(),
                        plan.getTrackable() == null ? null : plan.getTrackable().getCode(),
                        plan.getTrackable() == null ? 0 : plan.getTrackable().getCapacity(),
                        PlanInvariants.referenceCost(plan),
                        plan.getNodes().stream().map(ExportSiteDemos::stop).toList()))
                .toList();
        return new Stage(name, description, PlanInvariants.referenceTotalCost(plans), stops(shown), routes);
    }

    private Story clarkeWright() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        TestAssignment assignment = new TestAssignment(fleet(3, 6));
        RecordingLocalSearch recorder = new RecordingLocalSearch(new TestTwoOpt(calculation,
                new MaxCustomersFeasibilityChecker(6)));
        List<TestPlan> result = new ArrayList<>(new TestClarkeWright(calculation, assignment, recorder, destination,
                OptimizationType.NO_RESTRICTION, List.of(1.0), List.of()).plan(origin, customers));
        List<Stage> stages = new ArrayList<>();
        stages.add(new Stage("Requests", "Eighteen stops and a depot; no routes yet.", 0, stops(customers),
                List.of()));
        List<TestPlan> state = new ArrayList<>(customers.stream().map(c -> plan("S" + c.getCode(), null, c)).toList());
        stages.add(lenient("One route per stop", "The savings method starts from a return trip to every stop.",
                state, calculation));
        int merge = 0;
        for (TestPlan recorded : recorder.recorded) {
            Set<String> codes = codes(recorded);
            int first = -1;
            List<TestPlan> next = new ArrayList<>();
            for (TestPlan plan : state) {
                if (Collections.disjoint(codes(plan), codes)) {
                    next.add(plan);
                } else if (first < 0) {
                    first = next.size();
                }
            }
            if (first < 0) {
                throw new IllegalStateException("A recorded route serves no known stop");
            }
            next.add(first, recorded);
            if (sameRoutes(state, next)) {
                continue;
            }
            long saving = PlanInvariants.referenceTotalCost(state) - PlanInvariants.referenceTotalCost(next);
            boolean joined = next.size() < state.size();
            if (joined) {
                merge++;
            }
            state = next;
            stages.add(lenient(joined ? "Merge " + merge : "Improve",
                    joined ? "Join two routes end to start; saves " + saving + "."
                            : "2-opt reorders the merged route; saves " + saving + ".",
                    state, calculation));
        }
        if (!partition(state).equals(partition(result))) {
            throw new IllegalStateException("The recorded merges do not rebuild the returned plans");
        }
        stages.add(snapshot("Routes", "Three routes, one vehicle each, every stop served.", result, calculation,
                customers));
        return new Story("clarke-wright", "Clarke-Wright savings", stages);
    }

    private Story insertion() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestNode> initial = new ArrayList<>(customers);
        List<TestNode> arriving = List.of(byCode.get("01"), byCode.get("02"), byCode.get("05"), byCode.get("10"),
                byCode.get("14"));
        initial.removeAll(arriving);
        TestAssignment assignment = new TestAssignment(fleet(3, 6));
        List<TestPlan> start = new ArrayList<>(new TestClarkeWright(calculation, assignment,
                new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(6)), destination)
                .plan(origin, initial));
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("New requests", "Five stops arrive after three routes are planned.", start, calculation,
                initial, customers));
        List<TestPlan> cheapest = PlanInvariants.deepCopyMutable(start);
        if (new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(6), false)
                .insert(cheapest, arriving).size() != arriving.size()) {
            throw new IllegalStateException("Cheapest insertion must place every new stop");
        }
        stages.add(snapshot("Cheapest insertion", "Always place the stop whose best slot is cheapest.", cheapest,
                calculation, customers));
        List<TestPlan> regret = PlanInvariants.deepCopyMutable(start);
        if (new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(6), true)
                .insert(regret, arriving).size() != arriving.size()) {
            throw new IllegalStateException("Regret insertion must place every new stop");
        }
        stages.add(snapshot("Regret insertion", "Place first the stop that would lose most by waiting.", regret,
                calculation, customers));
        return new Story("insertion", "Cheapest and regret insertion", stages);
    }

    private Story twoOpt() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation()).declareEdgeAdditive();
        List<TestTrackable> fleet = fleet(3, 8);
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "04", "02", "05", "03", "06"),
                plan("R2", fleet.get(1), "07", "11", "08", "12", "09", "10"),
                plan("R3", fleet.get(2), "13", "16", "14", "17", "15", "18")));
        recost(plans, calculation);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Tangled routes", "Each district has one route, in a poor order.", plans, calculation,
                customers));
        RecordingChecker checker = new RecordingChecker(new MaxCustomersFeasibilityChecker(8));
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, checker);
        int move = 0;
        for (int i = 0; i < plans.size(); i++) {
            checker.recorded.clear();
            TestPlan improved = twoOpt.apply(plans.get(i));
            for (TestPlan step : improvingSteps(plans.get(i), checker.recorded)) {
                plans.set(i, step);
                stages.add(snapshot("Reversal " + ++move, "Reverse one segment of " + vehicle(step)
                        + "'s route; the two crossing edges disappear.", plans, calculation, customers));
            }
            requireSameStops(plans.get(i), improved);
        }
        requireImproving(stages);
        return new Story("two-opt", "2-opt", stages);
    }

    private Story orOpt() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation()).declareEdgeAdditive();
        List<TestTrackable> fleet = fleet(3, 8);
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "06", "02", "03", "04", "05", "01"),
                plan("R2", fleet.get(1), "12", "10", "11", "09", "07", "08"),
                plan("R3", fleet.get(2), "18", "13", "14", "15", "16", "17")));
        recost(plans, calculation);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Misplaced segments", "One or two stops of each route sit at the wrong place.", plans,
                calculation, customers));
        RecordingChecker checker = new RecordingChecker(new MaxCustomersFeasibilityChecker(8));
        TestOrOpt orOpt = new TestOrOpt(calculation, checker, 3, true);
        int move = 0;
        for (int i = 0; i < plans.size(); i++) {
            checker.recorded.clear();
            TestPlan improved = orOpt.apply(plans.get(i));
            for (TestPlan step : improvingSteps(plans.get(i), checker.recorded)) {
                plans.set(i, step);
                stages.add(snapshot("Move " + ++move, "Cut a short segment of " + vehicle(step)
                        + "'s route and splice it in where it fits best.", plans, calculation, customers));
            }
            requireSameStops(plans.get(i), improved);
        }
        requireImproving(stages);
        return new Story("or-opt", "Or-opt", stages);
    }

    private Story exchange() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 8);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(8));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "03", "04", "05", "12", "06"),
                plan("R2", fleet.get(1), "07", "08", "09", "11", "10", "15"),
                plan("R3", fleet.get(2), "13", "14", "02", "16", "17", "18")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Crossed districts", "Three stops are served by a route from another district.", plans,
                calculation, customers));
        plans = new ArrayList<>(new TestExchange(calculation, new TestAssignment(fleet), twoOpt,
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(8), false),
                ExchangeRelocateType.SIMPLE, 4, 1, true).apply(plans));
        stages.add(snapshot("Exchange", "Swap stops between routes while each keeps its size.", plans, calculation,
                customers));
        requireImproving(stages);
        return new Story("exchange", "Exchange", stages);
    }

    private Story relocate() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 8);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(8));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "02", "03", "04", "05", "06", "12", "18"),
                plan("R2", fleet.get(1), "07", "08", "09", "10", "11"),
                plan("R3", fleet.get(2), "13", "14", "15", "16", "17")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Overloaded route", "The west route also serves two stops far from its district.",
                plans, calculation, customers));
        plans = new ArrayList<>(new TestRelocate(calculation, new TestAssignment(fleet), twoOpt,
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(8), false),
                ExchangeRelocateType.SIMPLE, 4, 1).apply(plans));
        stages.add(snapshot("Relocate", "Move each stray stop to the route that serves it cheapest.", plans,
                calculation, customers));
        requireImproving(stages);
        return new Story("relocate", "Relocate", stages);
    }

    private Story twoOptStar() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(2, 8);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(8));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "06", "02", "03", "15", "16", "17"),
                plan("R2", fleet.get(1), "18", "13", "14", "04", "05", "01")));
        recost(plans, calculation);
        List<TestNode> served = PlanInvariants.customersOf(plans);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Crossing tails", "Each route starts in one district and ends in the other.", plans,
                calculation, served));
        plans = new ArrayList<>(new TestTwoOptStar(calculation, new TestAssignment(fleet), twoOpt,
                new MaxCustomersFeasibilityChecker(8), 0).apply(plans));
        stages.add(snapshot("2-opt*", "Cut both routes and swap their tails; each keeps its depot.", plans,
                calculation, served));
        requireImproving(stages);
        return new Story("two-opt-star", "2-opt*", stages);
    }

    private Story destroyRepair() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 9);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(9));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "02", "06"),
                plan("R2", fleet.get(1), "07", "08", "09", "10", "11", "12"),
                plan("R3", fleet.get(2), "13", "14", "05", "04", "03", "15", "16", "17", "18")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Three uneven routes", "A short west route beside two long ones.", plans,
                calculation, customers));
        plans = new ArrayList<>(new TestDestroyRepair(calculation, new TestAssignment(fleet), twoOpt,
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(9), false), 3, 0).apply(plans));
        stages.add(snapshot("Destroy & repair",
                "The short route is destroyed and its stops reinserted: one vehicle fewer.",
                plans, calculation, customers));
        requireImproving(stages);
        return new Story("destroy-repair", "Destroy and repair", stages);
    }

    private Story merge() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(6, 6);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(6));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "05", "04"),
                plan("R2", fleet.get(1), "06", "02", "03"),
                plan("R3", fleet.get(2), "07", "08", "09"),
                plan("R4", fleet.get(3), "12", "10", "11"),
                plan("R5", fleet.get(4), "18", "13", "14"),
                plan("R6", fleet.get(5), "15", "16", "17")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Six short routes", "Two half-empty vehicles in every district.", plans, calculation,
                customers));
        plans = new ArrayList<>(new TestMerge(calculation, new TestAssignment(fleet), twoOpt).apply(plans));
        stages.add(snapshot("Merge", "Fuse pairs of routes while a vehicle can still take the result.", plans,
                calculation, customers));
        requireImproving(stages);
        return new Story("merge", "Merge", stages);
    }

    private Story balance() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 10);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(10));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "02", "03", "04", "05", "06", "13", "14", "18", "15"),
                plan("R2", fleet.get(1), "07", "08", "09", "10", "11", "12"),
                plan("R3", fleet.get(2), "16", "17")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Uneven workload", "One driver has ten stops, another only two.", plans, calculation,
                customers));
        plans = new ArrayList<>(new TestNodeBalance(calculation, new TestAssignment(fleet),
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(10), false), 2).apply(plans));
        stages.add(snapshot("Balance", "Hand stops to the smaller route until counts differ by less than two.",
                plans, calculation, customers));
        List<Integer> counts = plans.stream().map(TestPlan::getCustomerCount).toList();
        if (Collections.max(counts) - Collections.min(counts) >= 2) {
            throw new IllegalStateException("Balancing must even out the stop counts: " + counts);
        }
        return new Story("balance", "Balance", stages);
    }

    private Story kMedoids() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 8);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(8));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "08", "15", "04", "11", "18"),
                plan("R2", fleet.get(1), "02", "09", "16", "05", "12", "13"),
                plan("R3", fleet.get(2), "03", "10", "17", "06", "07", "14")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Scattered clusters", "Every route visits all three districts.", plans, calculation,
                customers));
        plans = new ArrayList<>(new ClosedKMedoids(calculation, new TestAssignment(fleet),
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(8), false))
                .apply(origin, List.of(), plans));
        plans.replaceAll(twoOpt::apply);
        stages.add(snapshot("K-medoids", "Re-seed each route at its medoid and reinsert every other stop.", plans,
                calculation, customers));
        requireImproving(stages);
        return new Story("k-medoids", "K-medoids", stages);
    }

    private Story alns() {
        MatrixCostCalculation calculation = calculation(new MatrixCostCalculation());
        List<TestTrackable> fleet = fleet(3, 7);
        TestTwoOpt twoOpt = new TestTwoOpt(calculation, new MaxCustomersFeasibilityChecker(7));
        List<TestPlan> plans = new ArrayList<>(List.of(
                plan("R1", fleet.get(0), "01", "02", "07", "08", "09", "13"),
                plan("R2", fleet.get(1), "03", "04", "10", "11", "14", "15"),
                plan("R3", fleet.get(2), "05", "06", "12", "16", "17", "18")));
        plans.replaceAll(twoOpt::apply);
        List<Stage> stages = new ArrayList<>();
        stages.add(snapshot("Poor start", "A feasible but badly mixed plan set.", plans, calculation, customers));
        List<TestInsertion> repairs = List.of(
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(7), false),
                new TestInsertion(calculation, new MaxCustomersFeasibilityChecker(7), true));
        plans = new ArrayList<>(new TestAlns(calculation, new TestAssignment(fleet), twoOpt, repairs,
                AlnsParameters.defaults().withSeed(7).withIterations(1500, 1500)).apply(plans));
        stages.add(snapshot("ALNS", "1,500 seeded destroy-and-repair iterations; the best plan set is kept.", plans,
                calculation, customers));
        requireImproving(stages);
        return new Story("alns", "Adaptive large neighbourhood search", stages);
    }

    private Story zones() {
        MatrixCostCalculation free = calculation(new MatrixCostCalculation());
        Map<String, List<String>> neighbours = Map.of("West", List.of("West"), "East", List.of("East"),
                "South", List.of("South"));
        MatrixCostCalculation zoned = calculation(new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                neighbours));
        List<Stage> stages = new ArrayList<>();
        stages.add(new Stage("Three districts", "Every stop belongs to the West, East or South zone.", 0,
                stops(customers), List.of()));
        List<TestPlan> unrestricted = new ArrayList<>(new TestClarkeWright(free, new TestAssignment(fleet(6, 5)),
                new TestTwoOpt(free, new MaxCustomersFeasibilityChecker(5)), destination).plan(origin, customers));
        stages.add(snapshot("No zone rules", "Vehicles of five: four routes, crossing district borders.", unrestricted,
                free, customers));
        List<TestPlan> confined = new ArrayList<>(new TestClarkeWright(zoned, new TestAssignment(fleet(6, 5)),
                new TestTwoOpt(zoned, new MaxCustomersFeasibilityChecker(5)), destination,
                OptimizationType.LOCATION_ZONE).plan(origin, customers));
        for (TestPlan plan : confined) {
            if (plan.getCustomers().stream().map(TestNode::getZone).distinct().count() != 1) {
                throw new IllegalStateException("A zoned route must stay in one zone: " + plan);
            }
        }
        int groups = new ZoneSplitAlgorithm<>(zoned, 3).groups(confined).size();
        if (groups != 3) {
            throw new IllegalStateException("The zoned routes must form three independent groups, not " + groups);
        }
        stages.add(snapshot("Zone rules", "Under LOCATION_ZONE no route leaves its district: two per zone, in three "
                + "independent groups.", confined, zoned, customers));
        return new Story("zones", "Zones", stages);
    }

    private MatrixCostCalculation calculation(MatrixCostCalculation calculation) {
        List<TestNode> nodes = new ArrayList<>(customers);
        nodes.add(origin);
        nodes.add(destination);
        calculation.initializeCostMatrix(nodes);
        return calculation;
    }

    private TestPlan plan(String code, TestTrackable vehicle, TestNode... stops) {
        List<TestNode> nodes = new ArrayList<>();
        nodes.add(origin);
        nodes.addAll(List.of(stops));
        nodes.add(destination);
        TestPlan plan = new TestPlan(code, nodes);
        plan.setTrackable(vehicle);
        return plan;
    }

    private TestPlan plan(String code, TestTrackable vehicle, String... stops) {
        return plan(code, vehicle, java.util.Arrays.stream(stops).map(byCode::get).toArray(TestNode[]::new));
    }

    private Stage snapshot(String name, String description, List<TestPlan> plans,
            MatrixCostCalculation calculation, List<TestNode> shown) {
        return snapshot(name, description, plans, calculation, shown, shown);
    }

    /** A complete, validated plan set: every served stop once, a distinct vehicle within capacity on every route. */
    private Stage snapshot(String name, String description, List<TestPlan> plans,
            MatrixCostCalculation calculation, List<TestNode> served, List<TestNode> shown) {
        PlanInvariants.assertValidSolution(plans, origin, destination, served);
        PlanInvariants.assertEveryPlanHasTrackable(plans);
        PlanInvariants.assertLibraryCostMatchesIndependentCost(plans, calculation::calculateCost);
        return stage(name, description, plans, shown);
    }

    /** An intermediate Clarke-Wright state: routes may still wait for a vehicle. */
    private Stage lenient(String name, String description, List<TestPlan> plans, MatrixCostCalculation calculation) {
        PlanInvariants.assertNodeLayout(plans);
        PlanInvariants.assertStartsAndEndsAtDepot(plans, origin, destination);
        PlanInvariants.assertAllCustomersVisitedExactlyOnce(plans, customers);
        for (TestPlan plan : plans) {
            if (calculation.calculateCost(plan.copy()) != PlanInvariants.referenceCost(plan)) {
                throw new IllegalStateException("Library and reference cost differ for " + plan);
            }
        }
        return stage(name, description, plans, customers);
    }

    /** Records a copy of every route its delegate improves (Clarke-Wright runs it on every route a merge changes). */
    private static final class RecordingLocalSearch extends LocalSearchAlgorithm<TestPlan> {

        private final List<TestPlan> recorded = Collections.synchronizedList(new ArrayList<>());
        private final LocalSearchAlgorithm<TestPlan> delegate;

        RecordingLocalSearch(LocalSearchAlgorithm<TestPlan> delegate) {
            this.delegate = delegate;
        }

        @Override
        public TestPlan apply(TestPlan plan) {
            TestPlan result = delegate.apply(plan);
            recorded.add(result.copy());
            return result;
        }
    }

    /** Records a copy of every candidate route it is asked about, then answers like its delegate. */
    private static final class RecordingChecker implements FeasibilityChecker<TestPlan> {

        private final List<TestPlan> recorded = new ArrayList<>();
        private final FeasibilityChecker<TestPlan> delegate;

        RecordingChecker(FeasibilityChecker<TestPlan> delegate) {
            this.delegate = delegate;
        }

        @Override
        public FeasibilityResult getResult(TestPlan plan) {
            recorded.add(plan.copy());
            return delegate.getResult(plan);
        }

        @Override
        public String getMessage(String key, Object... params) {
            return delegate.getMessage(key, params);
        }
    }

    public record Stop(String code, int x, int y, String zone) {
    }

    public record Route(String code, String vehicle, int capacity, long cost, List<Stop> stops) {
    }

    public record Stage(String name, String description, long cost, List<Stop> customers, List<Route> routes) {
    }

    public record Story(String id, String title, List<Stage> stages) {
    }

    /** K-medoids seeding closed routes: the test support version seeds open ones. */
    private final class ClosedKMedoids extends AbstractKMedoidsAlgorithm<TestPlan, TestNode> {

        ClosedKMedoids(PathCostCalculation<TestPlan, TestNode, ?> costCalculation,
                TrackableAssignment<TestPlan, ?> trackableAssignment,
                AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertionAlgorithm) {
            super(costCalculation, trackableAssignment, insertionAlgorithm);
        }

        @Override
        protected TestPlan getNewPlan(TestNode seedOrigin, TestNode customer) {
            return new TestPlan("K" + customer.getCode(), new ArrayList<>(List.of(seedOrigin, customer, destination)));
        }
    }
}
