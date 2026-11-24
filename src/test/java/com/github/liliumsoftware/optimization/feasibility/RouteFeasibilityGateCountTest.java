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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;
import com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.merge.AbstractMergeAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractExchangeAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CapacityRules;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestMerge;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static com.github.liliumsoftware.optimization.feasibility.GateInstances.localSearch;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.unrestrictedInsertion;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * When the route gate is asked: only for a candidate that would otherwise be accepted, after the cost comparison and
 * the resource assignment, and never for an unchanged route. Instrumented subclasses record, at every gate call,
 * whether the template's last cost comparison (or, for Clarke-Wright, its last resource assignment) succeeded and
 * whether the route holds a unit, and count candidates built, candidates that passed, accepted moves and gate calls.
 * With a gate that accepts everything the results equal those of the ungated default route for route, unit for unit;
 * with the rule wired the same ordering holds.
 */
@Timeout(20)
class RouteFeasibilityGateCountTest {

    private static final int SEEDS = 3;
    private static final int CUSTOMERS = 20;

    private static List<String> digest(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getTrackable() + p.getNodes().stream().map(TestNode::getCode).toList()
                .toString()).toList();
    }

    @ParameterizedTest(name = "rule wired={0}")
    @ValueSource(booleans = {false, true})
    void exchangeAsksTheGateOnlyForCandidatesThatPassedCostAndAssignment(boolean wired) {
        for (long seed = 1; seed <= SEEDS; seed++) {
            GateInstances.Instance instance = GateInstances.swept(seed, CUSTOMERS, true);
            MatrixCostCalculation calculation = instance.calculation();
            FeasibilityChecker<TestPlan> gate = wired ? instance.rule() : new AlwaysFeasibleChecker();
            CountingExchange counting = new CountingExchange(calculation, instance.assignment(),
                    localSearch(calculation, instance.rule(), true), unrestrictedInsertion(calculation), gate);

            List<TestPlan> result = counting.apply(instance.input());

            assertThat(counting.askedOutOfOrder).as("gate calls without a passed comparison or a unit").isZero();
            assertThat(counting.accepted).isLessThanOrEqualTo(counting.passed);
            assertThat(counting.passed).isLessThanOrEqualTo(counting.built);
            // a candidate that lowered the cost changed at least one route; at most every route is asked about
            assertThat(counting.gateCalls).isBetween(counting.passed, counting.passed * (result.size() + 1));
            if (!wired) {
                List<TestPlan> plain = new TestExchange(calculation, instance.assignment(),
                        localSearch(calculation, instance.rule(), true), unrestrictedInsertion(calculation),
                        ExchangeRelocateType.SIMPLE, 5, 2, true).apply(instance.input());
                assertThat(digest(result)).as("an accepting gate changes nothing").isEqualTo(digest(plain));
            } else {
                assertThat(result).noneMatch(instance.rule()::violates);
            }
        }
    }

    @ParameterizedTest(name = "rule wired={0}")
    @ValueSource(booleans = {false, true})
    void mergeAsksTheGateOnlyForCandidatesThatPassedCostAndAssignment(boolean wired) {
        for (long seed = 1; seed <= SEEDS; seed++) {
            GateInstances.Instance instance = GateInstances.sweptForMerge(seed, CUSTOMERS, true);
            MatrixCostCalculation calculation = instance.calculation();
            FeasibilityChecker<TestPlan> gate = wired ? instance.rule() : new AlwaysFeasibleChecker();
            CountingMerge counting = new CountingMerge(calculation, instance.assignment(),
                    localSearch(calculation, instance.rule(), true), gate);

            List<TestPlan> result = counting.apply(instance.input());

            assertThat(counting.askedOutOfOrder).isZero();
            assertThat(counting.accepted).isLessThanOrEqualTo(counting.passed);
            assertThat(counting.passed).isLessThanOrEqualTo(counting.built);
            assertThat(counting.accepted).isEqualTo(instance.plans().size() - result.size());
            assertThat(counting.gateCalls).isBetween(counting.passed, counting.passed * instance.plans().size());
            if (!wired) {
                List<TestPlan> plain = new TestMerge(calculation, instance.assignment(),
                        localSearch(calculation, instance.rule(), true)).apply(instance.input());
                assertThat(digest(result)).isEqualTo(digest(plain));
            } else {
                assertThat(result).noneMatch(instance.rule()::violates);
            }
        }
    }

    @ParameterizedTest(name = "rule wired={0}")
    @ValueSource(booleans = {false, true})
    void clarkeWrightAsksTheGateOnlyAfterASuccessfulAssignment(boolean wired) {
        for (long seed = 1; seed <= SEEDS; seed++) {
            Problems.Problem problem = GateInstances.problem(seed, CUSTOMERS, true);
            MatrixCostCalculation calculation = problem.calculation();
            RouteRule rule = GateInstances.constructionRule(problem);
            CountingAssignment assignment = new CountingAssignment(problem.trackables());
            AtomicLong gateCalls = new AtomicLong();
            AtomicLong askedOutOfOrder = new AtomicLong();
            FeasibilityChecker<TestPlan> verdict = wired ? rule : new AlwaysFeasibleChecker();
            FeasibilityChecker<TestPlan> gate = new FeasibilityChecker<>() {
                @Override
                public FeasibilityResult getResult(TestPlan plan) {
                    gateCalls.incrementAndGet();
                    if (!assignment.lastSucceeded.get() || plan.getTrackable() == null) {
                        askedOutOfOrder.incrementAndGet();
                    }
                    return verdict.getResult(plan);
                }

                @Override
                public String getMessage(String key, Object... params) {
                    return key;
                }
            };

            List<TestPlan> result = new TestClarkeWright(calculation, assignment, localSearch(calculation, rule, true),
                    problem.destination()).withRouteFeasibility(gate).plan(problem.origin(), problem.customers());

            assertThat(askedOutOfOrder.get()).isZero();
            long merges = CUSTOMERS - result.size();
            assertThat(gateCalls.get()).as("every accepted merge asks at least for the merged route")
                    .isGreaterThanOrEqualTo(merges).isLessThanOrEqualTo(assignment.successes.get() * CUSTOMERS);
            if (!wired) {
                List<TestPlan> plain = new TestClarkeWright(calculation, problem.assignment(),
                        localSearch(calculation, rule, true), problem.destination())
                        .plan(problem.origin(), problem.customers());
                assertThat(digest(result)).isEqualTo(digest(plain));
            } else {
                assertThat(result).noneMatch(rule::violates);
            }
        }
    }

    /**
     * Segment exchange (SIMPLE, crossing) that counts candidates and checks the order of the gate.
     */
    private static final class CountingExchange extends AbstractExchangeAlgorithm<TestPlan, TestNode> {

        private final FeasibilityChecker<TestPlan> gate;
        private long built;
        private long passed;
        private long accepted;
        private long gateCalls;
        private long askedOutOfOrder;
        private boolean lastComparison;

        private CountingExchange(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, ?> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                AbstractInsertionAlgorithm<TestPlan, TestNode, ?> insertion, FeasibilityChecker<TestPlan> gate) {
            super(calculation, assignment, localSearch, insertion, ExchangeRelocateType.SIMPLE, 5, 2, true);
            this.gate = gate;
        }

        @Override
        protected boolean doOperation(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan,
                int firstPlanStart, int secondPlanStart, int firstPlanEnd, int secondPlanEnd) {
            built++;
            lastComparison = false;
            return super.doOperation(plans, firstPlan, secondPlan, firstPlanStart, secondPlanStart, firstPlanEnd,
                    secondPlanEnd);
        }

        @Override
        protected boolean compare(List<TestPlan> newPlans, List<TestPlan> oldPlans) {
            lastComparison = super.compare(newPlans, oldPlans);
            if (lastComparison) {
                passed++;
            }
            return lastComparison;
        }

        @Override
        protected boolean apply(List<TestPlan> otherPlans, List<TestPlan> plans, TestPlan firstPlan,
                TestPlan secondPlan) {
            boolean moved = super.apply(otherPlans, plans, firstPlan, secondPlan);
            if (moved) {
                accepted++;
            }
            return moved;
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            gateCalls++;
            if (!lastComparison || plan.getTrackable() == null) {
                askedOutOfOrder++;
            }
            return gate.getResult(plan).isFeasible();
        }
    }

    /**
     * Route merge that counts candidates and checks the order of the gate.
     */
    private static final class CountingMerge extends AbstractMergeAlgorithm<TestPlan, TestNode, TestTrackable> {

        private final FeasibilityChecker<TestPlan> gate;
        private long built;
        private long passed;
        private long accepted;
        private long gateCalls;
        private long askedOutOfOrder;
        private boolean lastComparison;

        private CountingMerge(PathCostCalculation<TestPlan, TestNode, ?> calculation,
                TrackableAssignment<TestPlan, TestTrackable> assignment, LocalSearchAlgorithm<TestPlan> localSearch,
                FeasibilityChecker<TestPlan> gate) {
            super(calculation, assignment, localSearch);
            this.gate = gate;
        }

        @Override
        protected boolean merge(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan) {
            built++;
            lastComparison = false;
            boolean merged = super.merge(plans, firstPlan, secondPlan);
            if (merged) {
                accepted++;
            }
            return merged;
        }

        @Override
        protected boolean compare(List<TestPlan> newPlans, List<TestPlan> oldPlans) {
            lastComparison = super.compare(newPlans, oldPlans);
            if (lastComparison) {
                passed++;
            }
            return lastComparison;
        }

        @Override
        protected boolean isRouteFeasible(TestPlan plan) {
            gateCalls++;
            if (!lastComparison || plan.getTrackable() == null) {
                askedOutOfOrder++;
            }
            return gate.getResult(plan).isFeasible();
        }
    }

    /**
     * The fixtures' seat rule, recording per thread whether the last merge attempt or final-pass assignment
     * succeeded.
     */
    private static final class CountingAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

        private final ThreadLocal<Boolean> lastSucceeded = ThreadLocal.withInitial(() -> false);
        private final AtomicLong successes = new AtomicLong();

        private CountingAssignment(List<TestTrackable> fleet) {
            super(fleet);
        }

        private boolean record(boolean succeeded) {
            lastSucceeded.set(succeeded);
            if (succeeded) {
                successes.incrementAndGet();
            }
            return succeeded;
        }

        @Override
        public boolean assignGreedy(List<TestPlan> otherPlans, List<TestPlan> plans) {
            return record(super.assignGreedy(otherPlans, plans));
        }

        @Override
        public boolean assign(List<TestPlan> plans, TestPlan plan) {
            return record(super.assign(plans, plan));
        }

        @Override
        protected boolean assign(TestPlan plan, TestTrackable trackable) {
            return CapacityRules.assign(plan, trackable);
        }

        @Override
        protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
            return CapacityRules.assign(plan, trackables);
        }

        @Override
        protected Comparator<TestTrackable> comparator(TestPlan plan) {
            return CapacityRules.comparator();
        }

        @Override
        protected TrackableCategory getCategory(TestTrackable trackable) {
            return CapacityRules.category(trackable);
        }
    }

}
