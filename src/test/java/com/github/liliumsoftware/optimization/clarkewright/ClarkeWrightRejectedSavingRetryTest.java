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

package com.github.liliumsoftware.optimization.clarkewright;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.RecostingLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import com.github.liliumsoftware.optimization.support.TestTwoOpt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code isRejectedSavingRetried()}: a saving whose merge the resource assignment refused is walked again after a
 * later merge (the default), or never again ({@code false}, the single walk of earlier versions, here
 * {@link TestClarkeWright#singleWalk()}).
 *
 * <p>The hand-built instance is the case the retry exists for: two vehicles of four customers each, six customers.
 * Closed tours from {@code O(0,0)} back to {@code Z(0,0)} under Manhattan distance, where the saving of a pair is twice
 * the part of their way from the depot that they share:
 * <pre>
 * A(100,0) B(110,0)   east      s(A,B) = 200
 * C(30,200) D(0,210)  north     s(C,D) = 400      s(A,C) = s(B,C) = 60 (30 east in common)
 * E(-50,0) F(-60,0)   west      s(E,F) = 100      0 between E or F and the others, and between D and A or B
 * </pre>
 * Walk, best first (ties by origin code): (C,D) merges on the first vehicle, (A,B) on the second. (E,F) is refused:
 * a third route and no vehicle left. (B,C) then joins the two routes into O-A-B-C-D-Z and <em>frees a vehicle</em>.
 * The zero savings that would hang E or F onto that route are refused for good (five customers).
 *
 * <p>Bounded by a timeout on a separate thread: the construction runs a real 2-opt, partly on pool threads, and a
 * local search that never terminates must fail the test instead of blocking the build.
 */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ClarkeWrightRejectedSavingRetryTest {

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final TestNode depot = TestNode.destination("Z", 0, 0);
    private final List<TestNode> customers = List.of(
            TestNode.customer("A", 100, 0, 1), TestNode.customer("B", 110, 0, 1),
            TestNode.customer("C", 30, 200, 1), TestNode.customer("D", 0, 210, 1),
            TestNode.customer("E", -50, 0, 1), TestNode.customer("F", -60, 0, 1));

    private static List<String> routes(List<TestPlan> plans) {
        return plans.stream().map(p -> p.getCustomers().stream().map(TestNode::getCode)
                .collect(Collectors.joining("-"))).sorted().toList();
    }

    private static int served(List<TestPlan> plans) {
        return PlanInvariants.customersOf(plans).size();
    }

    private static TestClarkeWright construction(Problems.Problem problem, boolean twoOpt) {
        MatrixCostCalculation calculation = problem.calculation();
        LocalSearchAlgorithm<TestPlan> localSearch = twoOpt ? new TestTwoOpt(calculation, new AlwaysFeasibleChecker())
                : new RecostingLocalSearch(calculation);
        return new TestClarkeWright(calculation, problem.assignment(), localSearch, problem.destination(),
                OptimizationType.NO_RESTRICTION);
    }

    private static void assertStructurallyValid(Problems.Problem problem, List<TestPlan> plans) {
        PlanInvariants.assertNodeLayout(plans);
        PlanInvariants.assertStartsAndEndsAtDepot(plans, problem.origin(), problem.destination());
        PlanInvariants.assertNoDuplicateCustomers(plans);
        PlanInvariants.assertEveryPlanHasTrackable(plans);
        PlanInvariants.assertTrackablesAreDistinct(plans);
        PlanInvariants.assertCustomerCountWithinCapacity(plans);
        assertThat(PlanInvariants.customersOf(plans)).isSubsetOf(problem.customers());
    }

    private TestClarkeWright handBuilt() {
        List<TestNode> nodes = new ArrayList<>(List.of(origin, depot));
        nodes.addAll(customers);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(nodes);
        return new TestClarkeWright(calculation, new TestAssignment(List.of(new TestTrackable("T", 4, 2, false))),
                new RecostingLocalSearch(calculation), depot, OptimizationType.NO_RESTRICTION);
    }

    @Test
    void theDefaultTriesARefusedSavingAgainOnceAMergeHasFreedAVehicle() {
        // The second walk over the refused savings finds (E,F) acceptable: O-E-F-Z takes the freed vehicle.
        // O-A-B-C-D-Z = 100 + 10 + 280 + 40 + 210 = 640 and O-E-F-Z = 50 + 10 + 60 = 120.
        List<TestPlan> plans = handBuilt().plan(origin, customers);

        assertThat(routes(plans)).containsExactly("A-B-C-D", "E-F");
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(640 + 120);
        PlanInvariants.assertValidSolution(plans, origin, depot, customers);
        PlanInvariants.assertEveryPlanHasTrackable(plans);
    }

    @Test
    void theSingleWalkLeavesACustomerBehindOnTheSameInstance() {
        // Without the retry E and F are still two single-customer routes when the walk ends, and one vehicle is free:
        // the final pass gives it to the cheaper route, O-E-Z (100, against 120 for F), and F is not served.
        List<TestPlan> plans = handBuilt().singleWalk().plan(origin, customers);

        assertThat(routes(plans)).containsExactly("A-B-C-D", "E");
        assertThat(PlanInvariants.customersOf(plans)).extracting(TestNode::getCode).doesNotContain("F");
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(640 + 100);
        PlanInvariants.assertTrackablesAreDistinct(plans);
    }

    @Test
    void retryingNeverServesFewerCustomersAndChangesNothingWhenVehiclesAreSpare() {
        // Tight fleets: one to three vehicles that hold the customers with less than one vehicle to spare, so the walk
        // runs out of vehicles. Every extra merge of a later walk adds a customer to a served route, puts two
        // unserved customers on a free vehicle or frees a vehicle, so with one vehicle size it can only raise the
        // number of served customers. Spare fleets (a vehicle per customer): only capacity refuses a merge, routes
        // only grow, so a refused saving stays refused and both walks give the same plans.
        int moreServed = 0;
        for (long seed = 1; seed <= 200; seed++) {
            int customerCount = 8 + (int) (seed % 9);
            int capacity = 6 + (int) (seed % 5);
            int tightFleet = (customerCount + capacity - 1) / capacity;
            boolean twoOpt = seed % 2 == 0;

            Problems.Problem tight = seed % 4 < 2 ? Problems.random(seed, customerCount, tightFleet, capacity, 600)
                    : Problems.randomClosed(seed, customerCount, tightFleet, capacity, 600);
            List<TestPlan> retried = construction(tight, twoOpt).plan(tight.origin(), tight.customers());
            List<TestPlan> single = construction(tight, twoOpt).singleWalk().plan(tight.origin(), tight.customers());
            assertThat(served(retried)).as("customers served with the retry (%s)", tight.name())
                    .isGreaterThanOrEqualTo(served(single));
            assertStructurallyValid(tight, retried);
            assertStructurallyValid(tight, single);
            moreServed += served(retried) > served(single) ? 1 : 0;

            List<TestTrackable> oneVehiclePerCustomer = new ArrayList<>();
            for (int i = 0; i < customerCount; i++) {
                oneVehiclePerCustomer.add(new TestTrackable("T" + i, capacity));
            }
            Problems.Problem spare = new Problems.Problem(tight.name() + " spare", tight.origin(),
                    tight.destination(), tight.customers(), oneVehiclePerCustomer);
            assertThat(construction(spare, twoOpt).plan(spare.origin(), spare.customers()))
                    .as("plans with a vehicle per customer (%s)", spare.name())
                    .isEqualTo(construction(spare, twoOpt).singleWalk().plan(spare.origin(), spare.customers()));
        }
        // the tight instances must keep reaching the case the retry is for (13 of the 200 do), or the comparison
        // above proves little
        assertThat(moreServed).as("tight instances where the retry served more customers").isGreaterThan(5);
    }

}
