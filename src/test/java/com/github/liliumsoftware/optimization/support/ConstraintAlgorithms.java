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
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every route-changing algorithm of the library, wired to a {@link ConstraintModel} the way a consumer does it, and the
 * independent validation of a result. A {@link Wiring} says which hooks carry the rules:
 * <ul>
 *   <li>{@link Wiring#GATE}: the unit rules (demand capacity, depot) in the {@code assign} hooks, every rule in the
 *       {@code FeasibilityChecker} of the checker-holding templates, of the nested local search and insertion, and in
 *       the {@code isRouteFeasible} gate of every other template;</li>
 *   <li>{@link Wiring#ASSIGNMENT}: every rule in the {@code assign} hooks and in the checkers, the gates left at their
 *       default (the way a rule had to be enforced before 3.2.0, and still a documented way);</li>
 *   <li>{@link Wiring#GATE_ONLY}: every rule in the checkers and the gates, none in the assignment: the gate's own
 *       guarantee, put to the test by the resource-dependent rules;</li>
 *   <li>{@link Wiring#GATE_UNCHECKED_LOCAL_SEARCH}: {@link Wiring#GATE} with a nested local search that is given no
 *       checker, the documented hand-off outside the gate;</li>
 *   <li>{@link Wiring#NONE}: no rule anywhere (every unit fits, every checker accepts): the contrast that shows a rule
 *       binds.</li>
 * </ul>
 * Each algorithm runs on a fresh copy of the instance's input (or on its customers, for the constructions) and reports
 * which customers it had to serve and whether it is documented to leave some unserved.
 */
public final class ConstraintAlgorithms {

    private static final int NEIGHBORS = 3;
    private static final int CHAIN = 2;
    private static final int ALNS_ITERATIONS = 120;
    private static final int ZONE_GROUPS = 2;

    private ConstraintAlgorithms() {
    }

    /**
     * Runs {@code algorithm} on {@code instance} and validates the result: node layout, no duplicate customers, every
     * customer served unless the algorithm documents dropping (then the served ones are a subset and the missing ones
     * are returned), every route holds a unit, no unit twice, and, when the wiring
     * {@linkplain Wiring#promisesFeasibility() promises it}, no route breaks a rule with the unit it holds.
     *
     * @return the outcome, for further assertions
     */
    public static Outcome runAndValidate(Algorithm algorithm, ConstraintInstances.Instance instance, Wiring wiring,
            boolean augmentingPaths, long seed) {
        Outcome outcome = run(algorithm, instance, wiring, augmentingPaths, seed);
        List<TestPlan> plans = outcome.plans();
        PlanInvariants.assertNodeLayout(plans);
        for (TestPlan plan : plans) {
            assertThat(instance.origins()).as("%s starts at a depot", plan).contains(plan.getOrigin());
            assertThat(plan.getDestination() != null).as("%s keeps the route shape", plan)
                    .isEqualTo(instance.closed());
        }
        PlanInvariants.assertNoDuplicateCustomers(plans);
        List<String> served = PlanInvariants.customersOf(plans).stream().map(TestNode::getCode).toList();
        List<String> required = outcome.required().stream().map(TestNode::getCode).toList();
        if (outcome.mayDrop()) {
            assertThat(required).as("%s on %s: served customers are required ones", algorithm, instance.name())
                    .containsAll(served);
        } else {
            assertThat(served).as("%s on %s: customers conserved", algorithm, instance.name())
                    .containsExactlyInAnyOrderElementsOf(required);
        }
        PlanInvariants.assertEveryPlanHasTrackable(plans);
        PlanInvariants.assertTrackablesAreDistinct(plans);
        Set<String> fleet = new HashSet<>(instance.fleet().stream().map(TestTrackable::getCode).toList());
        assertThat(plans).allMatch(plan -> fleet.contains(plan.getTrackable().getCode()), "units of the fleet");
        if (wiring.promisesFeasibility()) {
            instance.model().assertSatisfied(plans);
        }
        return outcome;
    }

    /**
     * Runs {@code algorithm} on {@code instance} without validating the result, for inputs that are infeasible on
     * purpose.
     */
    public static Outcome run(Algorithm algorithm, ConstraintInstances.Instance instance, Wiring wiring,
            boolean augmentingPaths, long seed) {
        return algorithm.run(new Run(instance, wiring, augmentingPaths, seed));
    }

    /**
     * Runs {@code algorithm} with {@code wiring} on the seeded instances {@code 1..seeds} of {@code kind} that it
     * applies to, validating every result with {@link #runAndValidate}, and sums up what happened.
     */
    public static Stats sweep(Algorithm algorithm, ConstraintInstances.Kind kind, boolean closed, int seeds, int n,
            Wiring wiring, boolean augmentingPaths) {
        Stats stats = new Stats(0, 0, 0, 0);
        for (long seed = 1; seed <= seeds; seed++) {
            ConstraintInstances.Instance instance = ConstraintInstances.generate(kind, seed, n, closed);
            if (!algorithm.appliesTo(instance)) {
                continue;
            }
            Outcome outcome = runAndValidate(algorithm, instance, wiring, augmentingPaths, seed);
            stats = new Stats(stats.runs() + 1, stats.violations() + instance.model().violatingRoutes(outcome.plans()),
                    stats.changed() + (sameRoutes(instance.plans(), outcome.plans()) ? 0 : 1),
                    stats.missing() + outcome.missing().size());
        }
        return stats;
    }

    /**
     * Whether {@code result} holds exactly the routes of {@code input}: the same stops in the same order (units are
     * not compared).
     */
    public static boolean sameRoutes(List<TestPlan> input, List<TestPlan> result) {
        return input.size() == result.size() && result.stream().allMatch(route -> input.stream()
                .anyMatch(original -> codes(original).equals(codes(route))));
    }

    private static List<String> codes(TestPlan plan) {
        return plan.getNodes().stream().map(TestNode::getCode).toList();
    }

    /**
     * What a {@link #sweep} saw.
     *
     * @param runs       the instances the algorithm ran on
     * @param violations the routes that break a rule, summed over the results
     * @param changed    the results whose routes differ from the input routes
     * @param missing    the customers left unserved, summed over the results
     */
    public record Stats(long runs, long violations, long changed, long missing) {
    }

    /**
     * Where the rules are wired.
     */
    public enum Wiring {
        /** Unit rules in the assignment, every rule in the checkers and the route gates. */
        GATE,
        /** Every rule in the assignment and the checkers; the route gates left at their default. */
        ASSIGNMENT,
        /**
         * Every rule in the checkers and the route gates, none in the assignment (every unit fits every route): the
         * gate's guarantee on its own, which a resource-dependent rule (capacity, depot) puts to the test because the
         * assignment hands out units the rule refuses.
         */
        GATE_ONLY,
        /**
         * {@link #GATE}, except that the nested local search is given no checker: the mis-wiring the documentation
         * warns about (routes the nested local search changes are its own responsibility).
         */
        GATE_UNCHECKED_LOCAL_SEARCH,
        /** No rule anywhere. */
        NONE;

        /**
         * Whether every route of a result must obey the rules under this wiring.
         */
        public boolean promisesFeasibility() {
            return this != NONE && this != GATE_UNCHECKED_LOCAL_SEARCH;
        }
    }

    /**
     * The result of one run.
     *
     * @param plans    the plans returned
     * @param required the customers the algorithm was asked to serve
     * @param mayDrop  whether the algorithm documents leaving customers it cannot serve unplanned
     */
    public record Outcome(List<TestPlan> plans, List<TestNode> required, boolean mayDrop) {

        public List<TestNode> missing() {
            Set<String> served = new HashSet<>(PlanInvariants.customersOf(plans).stream().map(TestNode::getCode)
                    .toList());
            return required.stream().filter(c -> !served.contains(c.getCode())).toList();
        }
    }

    /**
     * The collaborators of one run, wired per {@link Wiring}.
     */
    public static final class Run {

        private final ConstraintInstances.Instance instance;
        private final Wiring wiring;
        private final boolean augmentingPaths;
        private final long seed;
        private final MatrixCostCalculation calculation;

        Run(ConstraintInstances.Instance instance, Wiring wiring, boolean augmentingPaths, long seed) {
            this.instance = instance;
            this.wiring = wiring;
            this.augmentingPaths = augmentingPaths;
            this.seed = seed;
            this.calculation = instance.kind() == ConstraintInstances.Kind.ZONED_CAPACITY
                    ? instance.calculation(OptimizationType.LOCATION_ZONE, ConstraintInstances.quadrantNeighbors())
                    : instance.calculation();
        }

        public ConstraintInstances.Instance instance() {
            return instance;
        }

        public MatrixCostCalculation calculation() {
            return calculation;
        }

        public OptimizationType optimizationType() {
            return instance.kind() == ConstraintInstances.Kind.ZONED_CAPACITY
                    ? OptimizationType.LOCATION_ZONE : OptimizationType.NO_RESTRICTION;
        }

        public ConstraintAssignment<TestPlan> assignment() {
            ConstraintAssignment.Scope scope = switch (wiring) {
                case GATE, GATE_UNCHECKED_LOCAL_SEARCH -> ConstraintAssignment.Scope.UNIT;
                case ASSIGNMENT -> ConstraintAssignment.Scope.ROUTE;
                case GATE_ONLY, NONE -> ConstraintAssignment.Scope.NONE;
            };
            ConstraintAssignment<TestPlan> assignment = ConstraintAssignment.forPlans(instance.fleet(),
                    instance.model(), scope);
            return augmentingPaths ? assignment.withAugmentingPaths() : assignment;
        }

        /**
         * The checker of the checker-holding templates, the nested local search and the insertion.
         */
        public FeasibilityChecker<TestPlan> checker() {
            return wiring == Wiring.NONE ? new AlwaysFeasibleChecker() : ConstraintChecker.forPlans(instance.model());
        }

        /**
         * The checker for the route gates, or {@code null} to leave them at their default.
         */
        public FeasibilityChecker<TestPlan> gate() {
            return wiring == Wiring.GATE || wiring == Wiring.GATE_ONLY || wiring == Wiring.GATE_UNCHECKED_LOCAL_SEARCH
                    ? ConstraintChecker.forPlans(instance.model()) : null;
        }

        public LocalSearchAlgorithm<TestPlan> localSearch() {
            FeasibilityChecker<TestPlan> checker = wiring == Wiring.GATE_UNCHECKED_LOCAL_SEARCH
                    ? new AlwaysFeasibleChecker() : checker();
            return instance.closed() ? new TestTwoOpt(calculation, checker) : new TestOpenTwoOpt(calculation, checker);
        }

        public TestInsertion insertion(boolean regret) {
            return new TestInsertion(calculation, checker(), regret);
        }

        public long seed() {
            return seed;
        }
    }

    /**
     * The algorithms under test.
     */
    public enum Algorithm {
        CLARKE_WRIGHT {
            @Override
            Outcome run(Run run) {
                ConstraintInstances.Instance instance = run.instance();
                ConstraintAssignment<TestPlan> assignment = run.assignment();
                List<TestPlan> plans = new ArrayList<>();
                // one construction per depot, each layered on the plans of the depots before it (previous plans), so
                // the shared fleet is never booked twice
                for (TestNode origin : instance.origins()) {
                    TestClarkeWright clarkeWright = new TestClarkeWright(run.calculation(), assignment,
                            run.localSearch(), instance.destinationOf(origin), run.optimizationType(),
                            List.of(1.0, 1.4), List.of());
                    if (run.gate() != null) {
                        clarkeWright.withRouteFeasibility(run.gate());
                    }
                    plans = clarkeWright.plan(origin, instance.customersOf(origin), plans.toArray(new TestPlan[0]));
                }
                return new Outcome(plans, instance.customers(), true);
            }
        },
        PARTIAL_CLARKE_WRIGHT {
            @Override
            Outcome run(Run run) {
                ConstraintInstances.Instance instance = run.instance();
                TestNode origin = instance.origin();
                // free the routes of the first depot after its first one: their customers are re-planned on free units
                List<TestPlan> plans = run.instance().input();
                List<TestPlan> ofOrigin = plans.stream()
                        .filter(plan -> plan.getOrigin().getCode().equals(origin.getCode())).toList();
                plans.removeAll(ofOrigin.subList(1, ofOrigin.size()));
                TestPartialClarkeWright partial = new TestPartialClarkeWright(run.calculation(), run.assignment(),
                        run.localSearch(), instance.destination(), run.optimizationType(), List.of(1.0, 1.4),
                        List.of());
                if (run.gate() != null) {
                    partial.withRouteFeasibility(run.gate());
                }
                return new Outcome(partial.apply(origin, instance.customers(), plans), instance.customers(), true);
            }
        },
        INSERTION_CHEAPEST {
            @Override
            Outcome run(Run run) {
                return insert(run, false);
            }
        },
        INSERTION_REGRET {
            @Override
            Outcome run(Run run) {
                return insert(run, true);
            }
        },
        TWO_OPT {
            @Override
            Outcome run(Run run) {
                List<TestPlan> plans = worstFeasibleOrders(run.instance());
                LocalSearchAlgorithm<TestPlan> twoOpt = run.localSearch();
                plans.replaceAll(twoOpt::apply);
                return new Outcome(plans, run.instance().customers(), false);
            }
        },
        OR_OPT {
            @Override
            Outcome run(Run run) {
                List<TestPlan> plans = worstFeasibleOrders(run.instance());
                TestOrOpt orOpt = new TestOrOpt(run.calculation(), run.checker(), 3, true);
                plans.replaceAll(orOpt::apply);
                return new Outcome(plans, run.instance().customers(), false);
            }
        },
        EXCHANGE_SIMPLE {
            @Override
            Outcome run(Run run) {
                return exchange(run, ExchangeRelocateType.SIMPLE);
            }
        },
        EXCHANGE_TWO_OPT {
            @Override
            Outcome run(Run run) {
                return exchange(run, ExchangeRelocateType.TWO_OPT);
            }
        },
        EXCHANGE_INSERTION {
            @Override
            Outcome run(Run run) {
                return exchange(run, ExchangeRelocateType.INSERTION);
            }
        },
        RELOCATE_SIMPLE {
            @Override
            Outcome run(Run run) {
                return relocate(run, ExchangeRelocateType.SIMPLE);
            }
        },
        RELOCATE_TWO_OPT {
            @Override
            Outcome run(Run run) {
                return relocate(run, ExchangeRelocateType.TWO_OPT);
            }
        },
        RELOCATE_INSERTION {
            @Override
            Outcome run(Run run) {
                return relocate(run, ExchangeRelocateType.INSERTION);
            }
        },
        EXCHANGE_COST_FIRST {
            @Override
            Outcome run(Run run) {
                TestExchange exchange = new TestExchange(run.calculation(), run.assignment(), run.localSearch(),
                        run.insertion(false), ExchangeRelocateType.SIMPLE, NEIGHBORS, CHAIN, true).costFirst();
                if (run.gate() != null) {
                    exchange.withRouteFeasibility(run.gate());
                }
                return new Outcome(exchange.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        RELOCATE_COST_FIRST {
            @Override
            Outcome run(Run run) {
                TestRelocate relocate = new TestRelocate(run.calculation(), run.assignment(), run.localSearch(),
                        run.insertion(false), ExchangeRelocateType.TWO_OPT, NEIGHBORS, CHAIN).costFirst();
                if (run.gate() != null) {
                    relocate.withRouteFeasibility(run.gate());
                }
                return new Outcome(relocate.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        RELOCATE_ZONE_GROUPS {
            @Override
            Outcome run(Run run) {
                TestRelocate relocate = new TestRelocate(run.calculation(), run.assignment(), run.localSearch(),
                        run.insertion(false), ExchangeRelocateType.SIMPLE, NEIGHBORS, CHAIN);
                if (run.gate() != null) {
                    relocate.withRouteFeasibility(run.gate());
                }
                return new Outcome(relocate.apply(run.instance().input(), ZONE_GROUPS), run.instance().customers(),
                        false);
            }
        },
        TWO_OPT_STAR {
            @Override
            Outcome run(Run run) {
                TestTwoOptStar twoOptStar = new TestTwoOptStar(run.calculation(), run.assignment(), run.localSearch(),
                        run.checker(), NEIGHBORS);
                return new Outcome(twoOptStar.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        DESTROY_REPAIR {
            @Override
            Outcome run(Run run) {
                TestDestroyRepair destroyRepair = new TestDestroyRepair(run.calculation(), run.assignment(),
                        run.localSearch(), run.insertion(false), CHAIN, 0);
                if (run.gate() != null) {
                    destroyRepair.withRouteFeasibility(run.gate());
                }
                return new Outcome(destroyRepair.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        MERGE {
            @Override
            Outcome run(Run run) {
                TestMerge merge = new TestMerge(run.calculation(), run.assignment(), run.localSearch());
                if (run.gate() != null) {
                    merge.withRouteFeasibility(run.gate());
                }
                return new Outcome(merge.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        SINGLE_UN_MERGE {
            @Override
            Outcome run(Run run) {
                TestSingleUnMerge unMerge = new TestSingleUnMerge(run.assignment(), run.localSearch(),
                        run.optimizationType());
                if (run.gate() != null) {
                    unMerge.withRouteFeasibility(run.gate());
                }
                return new Outcome(unMerge.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        DOUBLE_UN_MERGE {
            @Override
            Outcome run(Run run) {
                TestDoubleUnMerge unMerge = new TestDoubleUnMerge(run.assignment(), run.localSearch(),
                        run.optimizationType());
                if (run.gate() != null) {
                    unMerge.withRouteFeasibility(run.gate());
                }
                return new Outcome(unMerge.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        NODE_BALANCE {
            @Override
            Outcome run(Run run) {
                TestNodeBalance balance = new TestNodeBalance(run.calculation(), run.assignment(), run.insertion(false),
                        2);
                if (run.gate() != null) {
                    balance.withRouteFeasibility(run.gate());
                }
                return new Outcome(balance.apply(run.instance().input()), run.instance().customers(), false);
            }
        },
        CAPACITY_BALANCE {
            @Override
            Outcome run(Run run) {
                List<TestPlan> input = run.instance().input();
                // a floor at the mean input load: the lighter routes ask the heavier ones for customers
                long floor = input.stream().mapToLong(ConstraintModel::load).sum() / input.size() + 1;
                TestCapacityBalance balance = new TestCapacityBalance(run.calculation(), run.assignment(),
                        run.insertion(false), floor);
                if (run.gate() != null) {
                    balance.withRouteFeasibility(run.gate());
                }
                return new Outcome(balance.apply(input), run.instance().customers(), false);
            }
        },
        K_MEDOIDS {
            @Override
            Outcome run(Run run) {
                TestKMedoids kMedoids = new TestKMedoids(run.calculation(), run.assignment(), run.insertion(false));
                if (run.gate() != null) {
                    kMedoids.withRouteFeasibility(run.gate());
                }
                return new Outcome(kMedoids.apply(run.instance().origin(), List.of(), run.instance().input()),
                        run.instance().customers(), true);
            }
        },
        ALNS {
            @Override
            Outcome run(Run run) {
                ConstraintInstances.Instance instance = run.instance();
                ConstraintAlns alns = new ConstraintAlns(run.calculation(), run.assignment(), run.localSearch(),
                        List.of(run.insertion(false), run.insertion(true)),
                        AlnsParameters.defaults().withSeed(run.seed()).withIterations(ALNS_ITERATIONS,
                                ALNS_ITERATIONS));
                if (instance.origins().size() == 1) {
                    alns.opensRoutes(instance.origin(), instance.destination());
                }
                if (run.gate() != null) {
                    alns.withRouteFeasibility(run.gate());
                }
                return new Outcome(alns.apply(instance.input()), instance.customers(), false);
            }
        },
        ALNS_COST_FIRST_ZONE_GROUPS {
            @Override
            Outcome run(Run run) {
                ConstraintInstances.Instance instance = run.instance();
                ConstraintAlns alns = new ConstraintAlns(run.calculation(), run.assignment(), run.localSearch(),
                        List.of(run.insertion(false), run.insertion(true)),
                        AlnsParameters.defaults().withSeed(run.seed()).withIterations(ALNS_ITERATIONS,
                                ALNS_ITERATIONS)).costFirst();
                if (run.gate() != null) {
                    // the zone groups run in parallel: the gate must be thread-safe, which the checker is
                    alns.withRouteFeasibility(run.gate());
                }
                return new Outcome(alns.apply(instance.input(), ZONE_GROUPS), instance.customers(), false);
            }
        };

        /**
         * Runs the algorithm with the collaborators of {@code run}.
         */
        abstract Outcome run(Run run);

        /**
         * Whether the algorithm applies to the instance: k-medoids builds open seed routes from one depot, and the
         * un-merges only act on zoned customers.
         */
        public boolean appliesTo(ConstraintInstances.Instance instance) {
            boolean zoned = instance.kind() == ConstraintInstances.Kind.ZONED_CAPACITY;
            return switch (this) {
                case K_MEDOIDS -> !instance.closed() && instance.origins().size() == 1;
                case SINGLE_UN_MERGE, DOUBLE_UN_MERGE, RELOCATE_ZONE_GROUPS, ALNS_COST_FIRST_ZONE_GROUPS -> zoned;
                default -> true;
            };
        }

        /**
         * The input with every route's customers in their most expensive feasible order (found by enumeration; the
         * routes have at most five customers): a feasible but poor sequence, which the local searches can improve.
         */
        private static List<TestPlan> worstFeasibleOrders(ConstraintInstances.Instance instance) {
            List<TestPlan> plans = instance.input();
            plans.replaceAll(plan -> {
                TestPlan worst = plan;
                for (List<TestNode> order : MatrixOracle.permutations(plan.getCustomers())) {
                    TestPlan candidate = instance.plan(plan.getCode(), plan.getOrigin(), order, plan.getZone());
                    candidate.setTrackable(plan.getTrackable());
                    if (instance.model().isFeasible(candidate) && candidate.getCost() > worst.getCost()) {
                        worst = candidate;
                    }
                }
                return worst;
            });
            return plans;
        }

        private static Outcome insert(Run run, boolean regret) {
            // the last route is cancelled and the second, fifth, ... customer of every other route is taken out (the
            // routes stay feasible: the costs are metric, waiting is allowed and no route is emptied); all of them are
            // inserted again, so the remaining routes must absorb a whole route's customers
            List<TestPlan> plans = run.instance().input();
            List<TestNode> removed = new ArrayList<>(plans.removeLast().getCustomers());
            for (TestPlan plan : plans) {
                List<TestNode> customers = plan.getCustomers();
                for (int i = 1; i < customers.size(); i += 3) {
                    removed.add(customers.get(i));
                }
                plan.getNodes().removeAll(removed);
            }
            run.instance().model().assertSatisfied(plans);
            Set<String> inserted = new HashSet<>(run.insertion(regret).insert(plans, removed).stream()
                    .map(TestNode::getCode).toList());
            Outcome outcome = new Outcome(plans, run.instance().customers(), true);
            assertThat(outcome.missing()).as("exactly the customers insertion did not report inserted are missing")
                    .containsExactlyInAnyOrderElementsOf(removed.stream()
                            .filter(customer -> !inserted.contains(customer.getCode())).toList());
            return outcome;
        }

        private static Outcome exchange(Run run, ExchangeRelocateType type) {
            TestExchange exchange = new TestExchange(run.calculation(), run.assignment(), run.localSearch(),
                    run.insertion(false), type, NEIGHBORS, CHAIN, true);
            if (run.gate() != null) {
                exchange.withRouteFeasibility(run.gate());
            }
            return new Outcome(exchange.apply(run.instance().input()), run.instance().customers(), false);
        }

        private static Outcome relocate(Run run, ExchangeRelocateType type) {
            TestRelocate relocate = new TestRelocate(run.calculation(), run.assignment(), run.localSearch(),
                    run.insertion(false), type, NEIGHBORS, CHAIN);
            if (run.gate() != null) {
                relocate.withRouteFeasibility(run.gate());
            }
            return new Outcome(relocate.apply(run.instance().input()), run.instance().customers(), false);
        }
    }

}
