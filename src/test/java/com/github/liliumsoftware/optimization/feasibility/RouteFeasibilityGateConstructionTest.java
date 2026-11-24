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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.CachedAssignment;
import com.github.liliumsoftware.optimization.support.CachedClarkeWright;
import com.github.liliumsoftware.optimization.support.CachedCostPlan;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.MatrixOracle;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestKMedoids;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPartialClarkeWright;
import com.github.liliumsoftware.optimization.support.TestPlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static com.github.liliumsoftware.optimization.feasibility.GateInstances.assertGated;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.localSearch;
import static com.github.liliumsoftware.optimization.feasibility.GateInstances.unrestrictedInsertion;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The universal route feasibility contract for the operations that build routes: Clarke-Wright (symmetric open and
 * closed routes, and an asymmetric, non-metric matrix), partial Clarke-Wright and k-medoids through their route gate
 * ({@code isRouteFeasible}), insertion and 2-opt / open 2-opt through the checker their constructors take. Once the
 * rule ({@link RouteRule}, one the fleet's resource assignment does not capture) is wired in, no returned route breaks
 * it; every result is judged by the rule's own oracle (coordinates, demands and stop order only), with the customers
 * conserved and the units distinct.
 *
 * <p>Each test also runs the very same seeded instances without the rule (gate not wired, or an always-feasible
 * checker), the documented default, and requires violating routes there: that is what shows the instances are
 * tempting and the assertions have teeth.
 */
@Timeout(20)
class RouteFeasibilityGateConstructionTest {

    private static final int SEEDS = 4;
    private static final int CUSTOMERS = 20;

    // ---------------------------------------------------------------- construction

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void clarkeWrightNeverMergesIntoABrokenRoute(boolean closed) {
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Problems.Problem problem = GateInstances.problem(seed, CUSTOMERS, closed);
            MatrixCostCalculation calculation = problem.calculation();
            RouteRule rule = GateInstances.constructionRule(problem);
            List<TestPlan> ungated = new TestClarkeWright(calculation, problem.assignment(),
                    localSearch(calculation, rule, closed), problem.destination())
                    .plan(problem.origin(), problem.customers());
            ungatedViolations += rule.violations(ungated);

            List<TestPlan> gated = new TestClarkeWright(calculation, problem.assignment(),
                    localSearch(calculation, rule, closed), problem.destination()).withRouteFeasibility(rule)
                    .plan(problem.origin(), problem.customers());

            // every seed route is feasible and the fleet has a unit per customer, so nothing is left out
            assertGated(gated, rule, problem.customers());
        }
        assertThat(ungatedViolations).as("routes the ungated construction breaks").isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void partialClarkeWrightNeverPlansABrokenRoute(boolean closed) {
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Problems.Problem problem = GateInstances.problem(seed, CUSTOMERS, closed);
            MatrixCostCalculation calculation = problem.calculation();
            RouteRule rule = GateInstances.constructionRule(problem);
            // half the customers already planned (feasibly), the other half uncovered
            List<TestNode> planned = problem.customers().subList(0, CUSTOMERS / 2);
            List<TestPlan> existing = new TestClarkeWright(calculation, problem.assignment(),
                    localSearch(calculation, rule, closed), problem.destination()).withRouteFeasibility(rule)
                    .plan(problem.origin(), planned);
            assertThat(rule.violations(existing)).isZero();

            List<TestPlan> ungated = new TestPartialClarkeWright(calculation, problem.assignment(),
                    localSearch(calculation, rule, closed), problem.destination(),
                    OptimizationType.NO_RESTRICTION)
                    .apply(problem.origin(), problem.customers(), PlanInvariants.deepCopyMutable(existing));
            ungatedViolations += rule.violations(ungated);

            List<TestPlan> gated = new TestPartialClarkeWright(calculation, problem.assignment(),
                    localSearch(calculation, rule, closed), problem.destination(),
                    OptimizationType.NO_RESTRICTION)
                    .withRouteFeasibility(rule)
                    .apply(problem.origin(), problem.customers(), PlanInvariants.deepCopyMutable(existing));

            assertGated(gated, rule, problem.customers());
            assertThat(gated.subList(0, existing.size())).as("the existing plans are kept").isEqualTo(existing);
        }
        assertThat(ungatedViolations).isPositive();
    }

    @Test
    void clarkeWrightOnAnAsymmetricNonMetricMatrixNeverMergesIntoABrokenRoute() {
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            Problems.Problem problem = GateInstances.problem(seed, CUSTOMERS, false);
            List<TestNode> nodes = problem.allNodes();
            MatrixOracle oracle = MatrixOracle.random(new Random(seed), nodes, 100, false);
            CachedRule rule = new CachedRule(oracle, 160, 7);

            List<CachedCostPlan> ungated = new CachedClarkeWright(oracle.calculation(),
                    new CachedAssignment(problem.trackables()), oracle.calculation().recostingLocalSearch(), null)
                    .plan(problem.origin(), problem.customers());
            ungatedViolations += ungated.stream().filter(rule::violates).count();

            List<CachedCostPlan> gated = new CachedClarkeWright(oracle.calculation(),
                    new CachedAssignment(problem.trackables()), oracle.calculation().recostingLocalSearch(), null)
                    .withRouteFeasibility(rule).plan(problem.origin(), problem.customers());

            assertThat(gated).noneMatch(rule::violates);
            // every single-customer route costs at most 100 and carries at most 3, so every customer is served
            assertThat(gated.stream().flatMap(p -> p.getCustomers().stream()).map(TestNode::getCode))
                    .containsExactlyInAnyOrderElementsOf(problem.customers().stream().map(TestNode::getCode).toList());
            PlanInvariants.assertTrackablesAreDistinct(gated);
        }
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void kMedoidsNeverSeedsOrEnlargesABrokenRoute(boolean closed) {
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            GateInstances.Instance instance = GateInstances.swept(seed, CUSTOMERS, closed);
            // no load floor: a seed holds a single customer
            RouteRule rule = instance.rule().withoutFloor();
            MatrixCostCalculation calculation = instance.calculation();
            List<TestPlan> ungated = new TestKMedoids(calculation, instance.assignment(),
                    unrestrictedInsertion(calculation)).apply(instance.problem().origin(), List.of(), instance.input());
            ungatedViolations += rule.violations(ungated);

            List<TestPlan> gated = new TestKMedoids(calculation, instance.assignment(),
                    unrestrictedInsertion(calculation)).withRouteFeasibility(rule)
                    .apply(instance.problem().origin(), List.of(), instance.input());

            // k-medoids may leave customers out (documented); none may be served twice
            assertGated(gated, rule, null);
            assertThat(PlanInvariants.customersOf(gated)).isSubsetOf(instance.customers());
        }
        assertThat(ungatedViolations).isPositive();
    }

    // ---------------------------------------------------------------- the templates that hold a checker

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void insertionWithTheRuleAsItsCheckerNeverBreaksARoute(boolean closed) {
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            GateInstances.Instance instance = GateInstances.swept(seed, CUSTOMERS, closed);
            // no load floor: the routes the customers were taken from are lighter now
            RouteRule rule = instance.rule().withoutFloor();
            List<TestPlan> ungated = instance.input();
            List<TestNode> removed = removeEveryThirdCustomer(ungated);
            List<TestPlan> gated = PlanInvariants.deepCopyMutable(ungated);
            unrestrictedInsertion(instance.calculation()).insert(ungated, removed);
            ungatedViolations += rule.violations(ungated);

            List<TestNode> inserted = new TestInsertion(instance.calculation(), rule, false).insert(gated, removed);

            assertThat(gated).noneMatch(rule::violates);
            PlanInvariants.assertNoDuplicateCustomers(gated);
            assertThat(inserted).isNotEmpty();
        }
        assertThat(ungatedViolations).isPositive();
    }

    @ParameterizedTest(name = "closed={0}")
    @ValueSource(booleans = {false, true})
    void twoOptWithTheRuleAsItsCheckerNeverBreaksAPrecedence(boolean closed) {
        // Each route's customers are shuffled and every other consecutive pair of the shuffled order becomes a
        // pickup-before-delivery precedence: the input satisfies it, the reversals that repair the shuffle break it.
        long ungatedViolations = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            GateInstances.Instance instance = GateInstances.swept(seed, CUSTOMERS, closed);
            Random random = new Random(seed);
            RouteRule rule = new RouteRule(Long.MAX_VALUE, Long.MAX_VALUE, 0);
            List<TestPlan> shuffled = new ArrayList<>();
            for (TestPlan plan : instance.input()) {
                List<TestNode> customers = new ArrayList<>(plan.getCustomers());
                Collections.shuffle(customers, random);
                for (int i = 0; i + 1 < customers.size(); i += 2) {
                    rule.withPrecedence(customers.get(i).getCode(), customers.get(i + 1).getCode());
                }
                shuffled.add(instance.problem().plan(plan.getCode(), customers));
            }
            assertThat(rule.violations(shuffled)).isZero();
            MatrixCostCalculation calculation = instance.calculation();
            for (TestPlan plan : shuffled) {
                TestPlan ungated = localSearch(calculation, new AlwaysFeasibleChecker(), closed).apply(plan);
                ungatedViolations += rule.violates(ungated) ? 1 : 0;
                TestPlan gated = localSearch(calculation, rule, closed).apply(plan);
                assertThat(rule.violates(gated)).as("2-opt result %s", gated).isFalse();
                assertThat(gated.getCustomers()).containsExactlyInAnyOrderElementsOf(plan.getCustomers());
                assertThat(PlanInvariants.referenceCost(gated)).isLessThanOrEqualTo(PlanInvariants.referenceCost(plan));
            }
        }
        assertThat(ungatedViolations).isPositive();
    }

    private static List<TestNode> removeEveryThirdCustomer(List<TestPlan> plans) {
        List<TestNode> removed = new ArrayList<>();
        int position = 0;
        for (TestPlan plan : plans) {
            for (TestNode customer : new ArrayList<>(plan.getCustomers())) {
                if (position++ % 3 == 2 && plan.getCustomerCount() > 1) {
                    plan.getNodes().remove(customer);
                    removed.add(customer);
                }
            }
        }
        return removed;
    }

    /**
     * The asymmetric case's rule: route cost summed over the oracle's own cells, and a maximum load.
     */
    private static final class CachedRule implements FeasibilityChecker<CachedCostPlan> {

        private static final FeasibilityResult VIOLATED = new FeasibilityResult() {
            @Override
            public String getCause() {
                return "route.rule.violated";
            }

            @Override
            public Object[] getParams() {
                return new Object[0];
            }
        };

        private final MatrixOracle oracle;
        private final long maxLength;
        private final long maxDemand;

        private CachedRule(MatrixOracle oracle, long maxLength, long maxDemand) {
            this.oracle = oracle;
            this.maxLength = maxLength;
            this.maxDemand = maxDemand;
        }

        boolean violates(CachedCostPlan plan) {
            return oracle.cost(plan) > maxLength
                    || plan.getCustomers().stream().mapToLong(TestNode::getDemand).sum() > maxDemand;
        }

        @Override
        public FeasibilityResult getResult(CachedCostPlan plan) {
            return violates(plan) ? VIOLATED : FeasibilityResult.FEASIBLE;
        }

        @Override
        public String getMessage(String key, Object... params) {
            return key;
        }
    }

}
