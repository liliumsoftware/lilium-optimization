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

package com.github.liliumsoftware.optimization.split;

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.balance.AbstractBalanceAlgorithm;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.optimization.AbstractDestroyRepairAlgorithm;
import com.github.liliumsoftware.optimization.optimization.AbstractExchangeRelocateAlgorithm;
import com.github.liliumsoftware.optimization.optimization.ExchangeRelocateType;
import com.github.liliumsoftware.optimization.support.AlwaysFeasibleChecker;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestInsertion;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that interrupting the thread that called a zone-grouped run stops every group, for each algorithm of the library
 * that runs its groups through {@link ZoneGroups}. The groups on pool threads do not see the interrupt: the group on
 * the calling thread does, or {@link ZoneGroups} itself while it waits for the others, and either way the algorithm's
 * own {@code cancel()} is run, which the algorithms pass as the action that stops the groups. Before that, an interrupt
 * reached at most the one group that happened to run on the calling thread: the run then threw a {@link
 * CancelException} while the other groups went on, or, when the calling thread's own group had already ended, did not
 * stop at all.
 *
 * <p>Each algorithm under test is a minimal subclass of the library template whose first hook of a group parks in a
 * {@link Gate}, polling {@code checkCancel()} the way the template's hot loops do.
 */
class ZoneGroupsInterruptTest {

    private static final long GUARD_SECONDS = 10;

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
            Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2"), "Z3", List.of("Z3")));
    private final TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5),
            new TestTrackable("Y", 5), new TestTrackable("W", 5)));
    private final List<TestPlan> plans = new ArrayList<>();
    private final Gate gate = new Gate();

    @BeforeEach
    void threeIsolatedGroups() {
        List<TestNode> nodes = new ArrayList<>(List.of(origin));
        for (String zone : List.of("Z1", "Z2", "Z3")) {
            TestNode customer = TestNode.customer("c" + zone, zone, 10, 0, 1);
            nodes.add(customer);
            plans.add(new TestPlan("p" + zone, List.of(origin, customer), zone));
        }
        calculation.initializeCostMatrix(nodes);
        assertThat(assignment.assign(plans)).isTrue();
    }

    @Test
    void anInterruptedExchangeOrRelocateRunStopsEveryZoneGroup() throws InterruptedException {
        GatedExchange exchange = new GatedExchange(calculation, assignment, gate);

        assertAnInterruptStopsEveryGroup(() -> exchange.apply(plans, 3));
    }

    @Test
    void anInterruptedDestroyRepairRunStopsEveryZoneGroup() throws InterruptedException {
        GatedDestroyRepair destroyRepair = new GatedDestroyRepair(calculation, assignment, gate);

        assertAnInterruptStopsEveryGroup(() -> destroyRepair.apply(plans, 3));
    }

    @Test
    void anInterruptedBalanceRunStopsEveryZoneGroup() throws InterruptedException {
        GatedBalance balance = new GatedBalance(calculation, assignment, gate);

        assertAnInterruptStopsEveryGroup(() -> balance.apply(plans));
    }

    /**
     * Starts {@code groupedRun} on a thread of its own, interrupts that thread once at least two groups are parked in
     * the gate, and checks that the run ends with every group cancelled.
     */
    private void assertAnInterruptStopsEveryGroup(Runnable groupedRun) throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                groupedRun.run();
            } catch (RuntimeException | Error e) {
                thrown.set(e);
            }
        }, "planning-thread");
        caller.start();
        try {
            assertThat(gate.twoGroupsInside.await(GUARD_SECONDS, TimeUnit.SECONDS)).isTrue();

            caller.interrupt();
            caller.join(TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
            int stillInside = gate.inside.get();

            assertThat(caller.isAlive()).as("the run is still going").isFalse();
            assertThat(thrown.get()).isInstanceOf(CancelException.class);
            assertThat(stillInside).as("groups still running after the run has thrown").isZero();
            assertThat(gate.cancelled).as("every group that started was cancelled").hasValue(gate.entered.get());
            assertThat(gate.entered).as("groups started").hasValueGreaterThanOrEqualTo(2);
        } finally {
            gate.open = true;
            caller.join(TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
        }
    }

    /**
     * Where a group waits to be cancelled: it polls the given {@code checkCancel} until that throws, the gate is
     * opened (by the test, when it is over) or the guard time is up.
     */
    private static final class Gate {

        private final CountDownLatch twoGroupsInside = new CountDownLatch(2);
        private final AtomicInteger inside = new AtomicInteger();
        private final AtomicInteger entered = new AtomicInteger();
        private final AtomicInteger cancelled = new AtomicInteger();
        private volatile boolean open;

        private void hold(Runnable checkCancel) {
            entered.incrementAndGet();
            inside.incrementAndGet();
            twoGroupsInside.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(GUARD_SECONDS);
            try {
                while (!open && System.nanoTime() < deadline) {
                    checkCancel.run();
                    LockSupport.parkNanos(100_000);
                }
            } catch (CancelException e) {
                cancelled.incrementAndGet();
                throw e;
            } finally {
                inside.decrementAndGet();
            }
        }

    }

    /**
     * Exchange/relocate template that parks in the gate when it asks whether a group's first plan takes part.
     */
    private static final class GatedExchange extends AbstractExchangeRelocateAlgorithm<TestPlan, TestNode> {

        private final Gate gate;

        private GatedExchange(MatrixCostCalculation calculation, TestAssignment assignment, Gate gate) {
            super(calculation, assignment, new NoOpLocalSearch(),
                    new TestInsertion(calculation, new AlwaysFeasibleChecker(), false),
                    ExchangeRelocateType.SIMPLE, 6, 1, false);
            this.gate = gate;
        }

        @Override
        protected boolean supports(TestPlan plan) {
            gate.hold(this::checkCancel);
            return false;
        }

        @Override
        protected boolean doOperation(List<TestPlan> plans, TestPlan firstPlan, TestPlan secondPlan,
                int firstPlanStart, int secondPlanStart, int firstPlanEnd, int secondPlanEnd) {
            return false;
        }

        @Override
        protected String getMessage(TestPlan firstPlan, TestPlan secondPlan) {
            return "";
        }

    }

    /**
     * Destroy-repair template that parks in the gate when it ranks the stops of a group.
     */
    private static final class GatedDestroyRepair extends AbstractDestroyRepairAlgorithm<TestPlan, TestNode> {

        private final Gate gate;

        private GatedDestroyRepair(MatrixCostCalculation calculation, TestAssignment assignment, Gate gate) {
            super(calculation, assignment, new NoOpLocalSearch(),
                    new TestInsertion(calculation, new AlwaysFeasibleChecker(), false), 0, 1);
            this.gate = gate;
        }

        @Override
        protected List<Map.Entry<TestNode, Integer>> getHighestRankNodes(List<TestPlan> plans) {
            gate.hold(this::checkCancel);
            return List.of();
        }

    }

    /**
     * Balance template whose whole group operation is to park in the gate.
     */
    private static final class GatedBalance extends AbstractBalanceAlgorithm<TestPlan, TestNode> {

        private final Gate gate;

        private GatedBalance(MatrixCostCalculation calculation, TestAssignment assignment, Gate gate) {
            super(calculation, assignment);
            this.gate = gate;
        }

        @Override
        public List<TestPlan> doOperation(List<TestPlan> otherPlans, List<TestPlan> plans) {
            gate.hold(this::checkCancel);
            return plans;
        }

        @Override
        protected String getMessage(TestPlan plan) {
            return "";
        }

    }

}
