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

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.BaseAlgorithm;
import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.metaheuristic.AlnsParameters;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.BenchmarkInstance;
import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.ModelClarkeWright;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAlns;
import com.github.liliumsoftware.optimization.support.TestDestroyRepair;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestOrOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The named, reproducible configurations of {@link Evaluation}. Each run builds fresh algorithm instances (their
 * cancel and interrupt flags are never reset) through a {@link RunContext}, which also registers them so that the
 * evaluation's watchdog can cancel a run that exceeds its hard time limit. The search parameters are those of
 * {@link Algorithms}: exchange and relocate {@code SIMPLE} with {@value Algorithms#NEIGHBORS} neighbours and chains of
 * {@value Algorithms#CHAIN}, cheapest insertion as their repair, destroy-repair with chain {@value Algorithms#CHAIN}
 * and threshold {@code 0}, Clarke-Wright with the classic saving ({@code λ = 1}), the instance's resource assignment
 * (smallest fitting unit first) created afresh for every algorithm.
 *
 * <ul>
 * <li>{@code cw}: Clarke-Wright without a local search.</li>
 * <li>{@code cw+2opt}: Clarke-Wright with 2-opt on every merged route.</li>
 * <li>{@code cw+2opt+oropt}: Clarke-Wright with 2-opt followed by Or-opt (segments up to 3, reversal allowed) on every
 *     merged route.</li>
 * <li>{@code pipeline}: the default descent pipeline of {@link Algorithms#pipeline}: Clarke-Wright with 2-opt, then
 *     exchange, relocate, destroy-repair and merge, each with 2-opt as its local search. No opt-in capability is
 *     declared: this is what a consumer gets by default, and the reference of every comparison.</li>
 * <li>{@code pipeline+alns}: ALNS on the result of {@code pipeline} (reused from the same instance, its time and
 *     allocation added): 5&nbsp;000 iterations for {@code n <= 200}, otherwise 1&nbsp;000; seed = instance seed; the
 *     default parameters except a geometric cooling that ends at 0.2&nbsp;% of the start temperature (as in
 *     {@link AlnsReport}); cheapest and regret insertion as repairs, refusing routes beyond the largest vehicle;
 *     2-opt as the local search. ALNS itself runs with the edge-additive capability and the cost-first test, which
 *     only skip work.</li>
 * <li>{@code optimized}: every opt-in speed and quality switch that is truthful for these instances: the edge-additive
 *     capability declared (the plan cost is the plain sum of its edges for every family), 2-opt then Or-opt as the
 *     local search everywhere; Clarke-Wright with the merge veto ({@code isMergeable(first, second)}: combined load
 *     above the largest vehicle), then 2-opt* over all cut pairs with the load veto ({@link VetoTwoOptStar}),
 *     exchange and relocate with the cost-first test, destroy-repair and merge.</li>
 * <li>{@code cw+veto}: {@code cw} with the merge veto: the same solution (the veto only refuses what the assignment
 *     refuses), measured to show the work it saves.</li>
 * <li>{@code cw-granular20+2opt+oropt}: Clarke-Wright with granular savings ({@code savingsNeighbors() = 20}), the
 *     merge veto and the edge-additive capability, 2-opt then Or-opt on merged routes: the large-instance
 *     construction. Granular savings change the result and may leave customers unserved on tight fleets.</li>
 * <li>{@code cw+2opt+aug} and {@code pipeline+aug} (tight and mixed families only): {@code cw+2opt} and
 *     {@code pipeline} with the augmenting-path assignment repair ({@code isAugmentingPathRepair}).</li>
 * </ul>
 */
final class EvaluationConfigurations {

    /**
     * ALNS iterations for instances up to {@link #ALNS_SMALL} customers.
     */
    static final int ALNS_ITERATIONS_SMALL = 5_000;
    /**
     * ALNS iterations for larger instances.
     */
    static final int ALNS_ITERATIONS = 1_000;
    /**
     * The largest instance that gets {@link #ALNS_ITERATIONS_SMALL} iterations.
     */
    static final int ALNS_SMALL = 200;
    /**
     * The reference configuration of every comparison.
     */
    static final String REFERENCE = "pipeline";

    private static final Set<Family> FLEET_FAMILIES = Set.of(Family.TIGHT, Family.MIXED);

    private EvaluationConfigurations() {
    }

    /**
     * Every configuration, parents before the configurations that continue from them.
     *
     * @return the configurations in report order
     */
    static List<Configuration> all() {
        List<Configuration> all = new ArrayList<>();
        all.add(new Configuration("cw", null, instance -> true,
                (context, parent) -> clarkeWright(context, context.plain(), new NoOpLocalSearch())));
        all.add(new Configuration("cw+2opt", null, instance -> true,
                (context, parent) -> clarkeWright(context, context.plain(), twoOpt(context, context.plain()))));
        all.add(new Configuration("cw+2opt+oropt", null, instance -> true,
                (context, parent) -> clarkeWright(context, context.plain(), twoOptOrOpt(context, context.plain()))));
        all.add(new Configuration(REFERENCE, null, instance -> true,
                (context, parent) -> defaultPipeline(context)));
        all.add(new Configuration("pipeline+alns", REFERENCE, instance -> true, EvaluationConfigurations::alns));
        all.add(new Configuration("optimized", null, instance -> true,
                (context, parent) -> optimizedPipeline(context)));
        all.add(new Configuration("cw+2opt+aug", null, EvaluationConfigurations::fleetFamily,
                (context, parent) -> clarkeWright(context.augmenting(), context.plain(),
                        twoOpt(context, context.plain()))));
        all.add(new Configuration("pipeline+aug", null, EvaluationConfigurations::fleetFamily,
                (context, parent) -> defaultPipeline(context.augmenting())));
        // Clarke-Wright with the load veto (same result as "cw", less work) and with granular savings (k nearest).
        all.add(new Configuration("cw+veto", null, instance -> true,
                (context, parent) -> clarkeWright(context, context.plain(), new NoOpLocalSearch(), 0, true)));
        all.add(new Configuration("cw-granular20+2opt+oropt", null, instance -> true,
                (context, parent) -> clarkeWright(context, context.additive(),
                        twoOptOrOpt(context, context.additive()), 20, true)));
        return all;
    }

    private static boolean fleetFamily(BenchmarkInstance instance) {
        return FLEET_FAMILIES.contains(Family.of(instance.family()));
    }

    // ---------------------------------------------------------------- building blocks

    private static LocalSearchAlgorithm<TestPlan> twoOpt(RunContext context, MatrixCostCalculation calculation) {
        return context.register(new TestTwoOpt(calculation, new AlwaysFeasibleChecker()));
    }

    private static LocalSearchAlgorithm<TestPlan> twoOptOrOpt(RunContext context,
            MatrixCostCalculation calculation) {
        return context.register(new ChainedLocalSearch(new TestTwoOpt(calculation, new AlwaysFeasibleChecker()),
                new TestOrOpt(calculation, new AlwaysFeasibleChecker(), 3, true)));
    }

    private static TestInsertion insertion(RunContext context, MatrixCostCalculation calculation) {
        return context.register(new TestInsertion(calculation, new AlwaysFeasibleChecker(), false));
    }

    private static List<TestPlan> clarkeWright(RunContext context, MatrixCostCalculation calculation,
            LocalSearchAlgorithm<TestPlan> localSearch) {
        return clarkeWright(context, calculation, localSearch, 0, false);
    }

    /**
     * Clarke-Wright with granular savings ({@code neighbors} &gt; 0) and/or the load veto, which refuses merges above
     * the largest vehicle before the assignment runs (same result, less work).
     */
    private static List<TestPlan> clarkeWright(RunContext context, MatrixCostCalculation calculation,
            LocalSearchAlgorithm<TestPlan> localSearch, int neighbors, boolean veto) {
        BenchmarkInstance instance = context.instance();
        ModelClarkeWright clarkeWright = context.register(new ModelClarkeWright(calculation, context.assignment(),
                context.register(localSearch), instance.destination(), OptimizationType.NO_RESTRICTION,
                instance.edgeCosts())).withSavingsNeighbors(neighbors);
        if (veto) {
            clarkeWright.withLoadVeto(instance::load, instance.maxCapacity());
        }
        return new ArrayList<>(clarkeWright.plan(instance.origin(), instance.customers()));
    }

    private static List<TestPlan> exchange(RunContext context, MatrixCostCalculation calculation,
            Supplier<LocalSearchAlgorithm<TestPlan>> localSearch, boolean costFirst, List<TestPlan> plans) {
        TestExchange exchange = context.register(new TestExchange(calculation, context.assignment(),
                localSearch.get(), insertion(context, calculation), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN, true));
        return new ArrayList<>((costFirst ? exchange.costFirst() : exchange).apply(new ArrayList<>(plans)));
    }

    private static List<TestPlan> relocate(RunContext context, MatrixCostCalculation calculation,
            Supplier<LocalSearchAlgorithm<TestPlan>> localSearch, boolean costFirst, List<TestPlan> plans) {
        TestRelocate relocate = context.register(new TestRelocate(calculation, context.assignment(),
                localSearch.get(), insertion(context, calculation), ExchangeRelocateType.SIMPLE, Algorithms.NEIGHBORS,
                Algorithms.CHAIN));
        return new ArrayList<>((costFirst ? relocate.costFirst() : relocate).apply(new ArrayList<>(plans)));
    }

    private static List<TestPlan> destroyRepair(RunContext context, MatrixCostCalculation calculation,
            Supplier<LocalSearchAlgorithm<TestPlan>> localSearch, List<TestPlan> plans) {
        TestDestroyRepair destroyRepair = context.register(new TestDestroyRepair(calculation, context.assignment(),
                localSearch.get(), insertion(context, calculation), Algorithms.CHAIN, 0));
        return new ArrayList<>(destroyRepair.apply(new ArrayList<>(plans)));
    }

    private static List<TestPlan> merge(RunContext context, MatrixCostCalculation calculation,
            Supplier<LocalSearchAlgorithm<TestPlan>> localSearch, List<TestPlan> plans) {
        return new ArrayList<>(context.register(new TestMerge(calculation, context.typedAssignment(),
                localSearch.get())).apply(new ArrayList<>(plans)));
    }

    // ---------------------------------------------------------------- configurations

    /**
     * Clarke-Wright with 2-opt, exchange, relocate, destroy-repair, merge: {@link Algorithms#pipeline} on the
     * instance's cost model and assignment.
     */
    private static List<TestPlan> defaultPipeline(RunContext context) {
        MatrixCostCalculation calculation = context.plain();
        Supplier<LocalSearchAlgorithm<TestPlan>> localSearch = () -> twoOpt(context, calculation);
        List<TestPlan> plans = clarkeWright(context, calculation, localSearch.get());
        plans = exchange(context, calculation, localSearch, false, plans);
        plans = relocate(context, calculation, localSearch, false, plans);
        plans = destroyRepair(context, calculation, localSearch, plans);
        return merge(context, calculation, localSearch, plans);
    }

    private static List<TestPlan> optimizedPipeline(RunContext context) {
        MatrixCostCalculation calculation = context.additive();
        BenchmarkInstance instance = context.instance();
        Supplier<LocalSearchAlgorithm<TestPlan>> localSearch = () -> twoOptOrOpt(context, calculation);
        List<TestPlan> plans = clarkeWright(context, calculation, localSearch.get(), 0, true);
        VetoTwoOptStar twoOptStar = context.register(new VetoTwoOptStar(calculation, context.assignment(),
                localSearch.get(), new AlwaysFeasibleChecker(), 0, instance::load, instance.maxCapacity()));
        plans = new ArrayList<>(twoOptStar.apply(new ArrayList<>(plans)));
        plans = exchange(context, calculation, localSearch, true, plans);
        plans = relocate(context, calculation, localSearch, true, plans);
        plans = destroyRepair(context, calculation, localSearch, plans);
        return merge(context, calculation, localSearch, plans);
    }

    private static List<TestPlan> alns(RunContext context, List<TestPlan> start) {
        MatrixCostCalculation calculation = context.additive();
        BenchmarkInstance instance = context.instance();
        int iterations = context.alnsIterations();
        List<TestInsertion> repairs = List.of(
                context.register(new TestInsertion(calculation, instance.largestVehicleChecker(), false)),
                context.register(new TestInsertion(calculation, instance.largestVehicleChecker(), true)));
        AlnsParameters defaults = AlnsParameters.defaults();
        AlnsParameters parameters = defaults.withSeed(instance.seed())
                .withIterations(iterations, Integer.MAX_VALUE)
                .withAcceptance(defaults.acceptance(), defaults.startTemperatureControl(),
                        AlnsParameters.geometricCoolingRate(0.002, Math.max(1, iterations)));
        TestAlns alns = context.register(new TestAlns(calculation, context.assignment(), twoOpt(context, calculation),
                repairs, parameters)).costFirst();
        return new ArrayList<>(alns.apply(PlanInvariants.deepCopyMutable(start)));
    }

    // ---------------------------------------------------------------- model

    /**
     * One run of a configuration: from the context (and the parent's result, for a configuration that continues from
     * another) to the final plans.
     */
    @FunctionalInterface
    interface Pipeline {

        /**
         * Runs the configuration.
         *
         * @param context the run's context
         * @param parent  the parent configuration's plans on the same instance (a deep copy the run may modify), or
         *                {@code null} without a parent
         * @return the solution
         */
        List<TestPlan> run(RunContext context, List<TestPlan> parent);
    }

    /**
     * A named configuration.
     *
     * @param name     the name used in reports and on the command line
     * @param parent   the configuration whose result this one continues from, or {@code null}
     * @param applies  which instances it is run on
     * @param pipeline what it runs
     */
    record Configuration(String name, String parent, Predicate<BenchmarkInstance> applies, Pipeline pipeline) {
    }

    /**
     * What a run needs: the instance, its two shared cost models (built once per instance, read-only for the
     * algorithms), the assignment option and the registry of every algorithm built for the run.
     */
    static final class RunContext {

        private final BenchmarkInstance instance;
        private final MatrixCostCalculation plain;
        private final Supplier<MatrixCostCalculation> additive;
        private final int alnsIterations;
        private final boolean augmentingPaths;
        private final List<BaseAlgorithm> algorithms;

        RunContext(BenchmarkInstance instance, MatrixCostCalculation plain, Supplier<MatrixCostCalculation> additive,
                int alnsIterations) {
            this(instance, plain, additive, alnsIterations, false, new CopyOnWriteArrayList<>());
        }

        private RunContext(BenchmarkInstance instance, MatrixCostCalculation plain,
                Supplier<MatrixCostCalculation> additive, int alnsIterations, boolean augmentingPaths,
                List<BaseAlgorithm> algorithms) {
            this.instance = instance;
            this.plain = plain;
            this.additive = additive;
            this.alnsIterations = alnsIterations;
            this.augmentingPaths = augmentingPaths;
            this.algorithms = algorithms;
        }

        BenchmarkInstance instance() {
            return instance;
        }

        /**
         * The instance's cost model without any declared capability.
         */
        MatrixCostCalculation plain() {
            return plain;
        }

        /**
         * The instance's cost model with the edge-additive capability declared.
         */
        MatrixCostCalculation additive() {
            return additive.get();
        }

        int alnsIterations() {
            return alnsIterations > 0 ? alnsIterations
                    : instance.customers().size() <= ALNS_SMALL ? ALNS_ITERATIONS_SMALL : ALNS_ITERATIONS;
        }

        /**
         * The same run with the augmenting-path assignment repair switched on (same registry).
         */
        RunContext augmenting() {
            return new RunContext(instance, plain, additive, alnsIterations, true, algorithms);
        }

        /**
         * A fresh assignment over the whole fleet.
         */
        TrackableAssignment<TestPlan, TestTrackable> typedAssignment() {
            return instance.assignment(augmentingPaths);
        }

        TrackableAssignment<TestPlan, ?> assignment() {
            return typedAssignment();
        }

        /**
         * Registers an algorithm for cancellation and returns it.
         */
        <A extends BaseAlgorithm> A register(A algorithm) {
            algorithms.add(algorithm);
            return algorithm;
        }

        /**
         * Cancels every algorithm of the run (from the watchdog thread).
         */
        void cancelAll() {
            algorithms.forEach(BaseAlgorithm::cancel);
        }
    }

}
