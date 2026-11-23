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

package com.github.liliumsoftware.optimization.optimization;

import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestExchange;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestOpenTwoOpt;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestRelocate;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two parts of the exchange/relocate search that the other tests only met in their trivial form: the
 * nearest-neighbour limit with a value other than zero or "everything", and the local search that runs on
 * <em>every</em> plan after an accepted move, here with a real 2-opt instead of an identity.
 */
class ExchangeRelocateNeighbourAndLocalSearchTest {

    private static final TestNode ORIGIN = TestNode.origin("O", 0, 0);

    private static TestAssignment fleet() {
        return new TestAssignment(List.of(new TestTrackable("T1", 9), new TestTrackable("T2", 9),
                new TestTrackable("T3", 9)));
    }

    private static List<TestPlan> assigned(TestPlan... plans) {
        List<TestPlan> list = new ArrayList<>(List.of(plans));
        assertThat(fleet().assign(list)).isTrue();
        return list;
    }

    private static TestInsertion insertion(MatrixCostCalculation calculation) {
        return new TestInsertion(calculation, new AlwaysFeasibleChecker(), false);
    }

    // ---------------------------------------------------------------- neighbour limit

    @Test
    void aRelocationIsOnlyTriedAgainstTheNearestNeighboursOfTheMovedStop() {
        // On a line: m at 5, q1 at 11, q2 at 13.   P1 [O, m] = 5,   P2 [O, q2, q1] = 13 + 2 = 15,   20 in total.
        // The nearest nodes of m outside its own plan (which rules out O) are q1 (6), then q2 (8).
        // Relocating m, by the stop it is placed against:
        //   in front of q2 (second nearest): [O, m, q2, q1] = 5 + 8 + 2 = 15, P1 is emptied: 15 < 20;
        //   in front of q1 (nearest):        [O, q2, m, q1] = 13 + 8 + 6 = 27;
        //   behind q1, the last customer:    [O, q2, q1, m] = 15 + 6 = 21.
        // The other direction (q1 or q2 against m, their only neighbour outside P2) never pays either: [O, q2, m] = 21
        // or [O, m, q2] = 13 with [O, q1] = 11 left, [O, q1, m] = 17 or [O, m, q1] = 11 with [O, q2] = 13 left.
        // So the only improving move is anchored at the second nearest neighbour: one neighbour must not find it,
        // two must.
        TestNode m = TestNode.customer("m", 0, 5);
        TestNode q1 = TestNode.customer("q1", 0, 11);
        TestNode q2 = TestNode.customer("q2", 0, 13);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, m, q1, q2));

        for (ExchangeRelocateType type : List.of(ExchangeRelocateType.SIMPLE, ExchangeRelocateType.TWO_OPT)) {
            List<TestPlan> one = assigned(new TestPlan("P1", List.of(ORIGIN, m)),
                    new TestPlan("P2", List.of(ORIGIN, q2, q1)));
            List<TestPlan> snapshot = PlanInvariants.deepCopy(one);
            List<TestPlan> two = PlanInvariants.deepCopyMutable(one);

            List<TestPlan> withOne = new TestRelocate(calculation, fleet(), new NoOpLocalSearch(),
                    insertion(calculation), type, 1, 1).apply(one);
            List<TestPlan> withTwo = new TestRelocate(calculation, fleet(), new NoOpLocalSearch(),
                    insertion(calculation), type, 2, 1).apply(two);

            assertThat(withOne).as("%s, one neighbour", type).isEqualTo(snapshot);
            assertThat(withTwo).as("%s, two neighbours", type).extracting(TestPlan::getNodes)
                    .containsExactly(List.of(ORIGIN, m, q2, q1));
            assertThat(PlanInvariants.referenceTotalCost(withTwo)).isEqualTo(15);
        }
    }

    @Test
    void anExchangeIsOnlyTriedBetweenStopsThatAreNearNeighboursInEitherDirection() {
        // Swapping a against b is the improving move, but each of them has a closer stop in the other plan, so with
        // one neighbour that pair is never formed, in either orientation.
        //   P1 [O, a (0,100), u (100,2)],   P2 [O, b (100,0), v (2,100)].
        //   P1 = 100 + 198 = 298, P2 = 100 + 198 = 298: 596 before.
        // Nearest stops outside the own plan: of a: v (2), then b (200); of b: u (2), then a (200); of u: b (2);
        // of v: a (2). One neighbour therefore allows the pairs (a, v) and (b, u) only:
        //   a <-> v: [O, v, u] = 102 + 196 = 298, [O, b, a] = 100 + 200 = 300: 598, no;
        //   u <-> b: [O, a, b] = 100 + 200 = 300, [O, u, v] = 102 + 196 = 298: 598, no.
        // Two neighbours add (a, b) and (u, v):
        //   a <-> b: [O, b, u] = 100 + 2 = 102, [O, a, v] = 100 + 2 = 102: 204, accepted (it is met first).
        TestNode a = TestNode.customer("a", 0, 100);
        TestNode u = TestNode.customer("u", 100, 2);
        TestNode b = TestNode.customer("b", 100, 0);
        TestNode v = TestNode.customer("v", 2, 100);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, u, b, v));
        List<TestPlan> one = assigned(new TestPlan("P1", List.of(ORIGIN, a, u)),
                new TestPlan("P2", List.of(ORIGIN, b, v)));
        List<TestPlan> snapshot = PlanInvariants.deepCopy(one);
        List<TestPlan> two = PlanInvariants.deepCopyMutable(one);
        assertThat(PlanInvariants.referenceTotalCost(one)).isEqualTo(596);

        List<TestPlan> withOne = new TestExchange(calculation, fleet(), new NoOpLocalSearch(), insertion(calculation),
                ExchangeRelocateType.SIMPLE, 1, 1, false).apply(one);
        List<TestPlan> withTwo = new TestExchange(calculation, fleet(), new NoOpLocalSearch(), insertion(calculation),
                ExchangeRelocateType.SIMPLE, 2, 1, false).apply(two);

        assertThat(withOne).as("one neighbour").isEqualTo(snapshot);
        assertThat(withTwo).as("two neighbours").extracting(TestPlan::getNodes)
                .containsExactly(List.of(ORIGIN, b, u), List.of(ORIGIN, a, v));
        assertThat(PlanInvariants.referenceTotalCost(withTwo)).isEqualTo(204);
    }

    // ---------------------------------------------------------------- local search after an accepted move

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void afterAnAcceptedRelocationEveryPlanGoesThroughTheLocalSearch(ExchangeRelocateType type) {
        // Up the y axis: a 10, b 20, c 31.   P1 [O, b, a] = 30 (wrong way round),   P2 [O, c] = 31.
        // Far out on the x axis: F1 1000, F2 1010.   P3 [O, F2, F1] = 1020 (wrong way round too).   1081 in total.
        // The y-axis stops belong on one route and the search gets them there whatever the strategy; no move involves
        // P3, which is 1000 away. A real open 2-opt is the local search: after an accepted move it must straighten
        // every plan, the untouched P3 included, and under INSERTION it is the only local search there is.
        // Best layout: [O, a, b, c] = 31 and [O, F1, F2] = 1010, 1041 in total.
        TestNode a = TestNode.customer("a", 0, 10);
        TestNode b = TestNode.customer("b", 0, 20);
        TestNode c = TestNode.customer("c", 0, 31);
        TestNode far1 = TestNode.customer("F1", 1000, 0);
        TestNode far2 = TestNode.customer("F2", 1010, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, a, b, c, far1, far2));
        List<TestPlan> plans = assigned(new TestPlan("P1", List.of(ORIGIN, b, a)),
                new TestPlan("P2", List.of(ORIGIN, c)), new TestPlan("P3", List.of(ORIGIN, far2, far1)));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(1081);

        List<TestPlan> result = new TestRelocate(calculation, fleet(),
                new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()), insertion(calculation), type, 5, 1)
                .apply(plans);

        assertThat(result).extracting(TestPlan::getNodes).containsExactly(List.of(ORIGIN, a, b, c),
                List.of(ORIGIN, far1, far2));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1041);
        PlanInvariants.assertValidSolution(result, ORIGIN, null, List.of(a, b, c, far1, far2));
    }

    @ParameterizedTest
    @EnumSource(ExchangeRelocateType.class)
    void afterAnAcceptedExchangeEveryPlanGoesThroughTheLocalSearch(ExchangeRelocateType type) {
        // N1 10, N2 20, F1 1000, F2 1010 on the x axis, crossed: P1 [O, N1, F1] = 1000, P2 [O, N2, F2] = 1010.
        // Down the y axis, 500 away from everything: P3 [O, y2 (0,-520), y1 (0,-500)] = 540, wrong way round.
        // 2550 in total. Swapping N1 against F2 (or N2 against F1) un-crosses P1 and P2, and the 2-opt straightens
        // them: [O, F1, F2] = 1010 and [O, N1, N2] = 20. No swap with P3 pays, so only the local search after the
        // accepted move can turn it into [O, y1, y2] = 520: 1550 in total.
        TestNode near1 = TestNode.customer("N1", 10, 0);
        TestNode near2 = TestNode.customer("N2", 20, 0);
        TestNode far1 = TestNode.customer("F1", 1000, 0);
        TestNode far2 = TestNode.customer("F2", 1010, 0);
        TestNode y1 = TestNode.customer("y1", 0, -500);
        TestNode y2 = TestNode.customer("y2", 0, -520);
        MatrixCostCalculation calculation = new MatrixCostCalculation();
        calculation.initializeCostMatrix(List.of(ORIGIN, near1, near2, far1, far2, y1, y2));
        List<TestPlan> plans = assigned(new TestPlan("P1", List.of(ORIGIN, near1, far1)),
                new TestPlan("P2", List.of(ORIGIN, near2, far2)), new TestPlan("P3", List.of(ORIGIN, y2, y1)));
        assertThat(PlanInvariants.referenceTotalCost(plans)).isEqualTo(2550);

        List<TestPlan> result = new TestExchange(calculation, fleet(),
                new TestOpenTwoOpt(calculation, new AlwaysFeasibleChecker()), insertion(calculation), type, 6, 1, true)
                .apply(plans);

        assertThat(result).extracting(TestPlan::getNodes).containsExactlyInAnyOrder(List.of(ORIGIN, far1, far2),
                List.of(ORIGIN, near1, near2), List.of(ORIGIN, y1, y2));
        assertThat(PlanInvariants.referenceTotalCost(result)).isEqualTo(1550);
        PlanInvariants.assertValidSolution(result, ORIGIN, null, List.of(near1, near2, far1, far2, y1, y2));
    }

}
