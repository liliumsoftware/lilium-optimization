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
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.support.ExposedBaseAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that an interrupt of the calling thread stops a zone-grouped run even when it arrives after the group on that
 * thread has ended: the calling thread then only waits for the groups on pool threads, and that wait must notice the
 * interrupt, cancel the remaining groups and end the call with a {@link CancelException}. With the join of a parallel
 * stream nothing polled the interrupt flag at that point, and the run went on until every group had finished.
 */
class ZoneGroupsLateInterruptTest {

    @Test
    void anInterruptAfterTheCallersOwnGroupHasEndedStopsTheGroupsOnPoolThreads() throws InterruptedException {
        TestNode origin = TestNode.origin("O", 0, 0);
        MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
                Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
        TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5), new TestTrackable("Y", 5)));
        List<TestPlan> plans = new ArrayList<>();
        for (String zone : List.of("Z1", "Z2")) {
            plans.add(new TestPlan("p" + zone, List.of(origin, TestNode.customer("c" + zone, zone, 10, 0, 1)), zone));
        }
        assertThat(assignment.assign(plans)).isTrue();
        ExposedBaseAlgorithm algorithm = new ExposedBaseAlgorithm();
        CountDownLatch poolGroupRunning = new CountDownLatch(1);
        CountDownLatch callerGroupDone = new CountDownLatch(1);
        AtomicBoolean giveUp = new AtomicBoolean();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicReference<Thread> callerRef = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                ZoneGroups.apply(calculation, assignment, 2, plans, (others, group) -> {
                    if (Thread.currentThread() == callerRef.get()) {
                        try {
                            assertThat(poolGroupRunning.await(10, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException e) {
                            throw new AssertionError(e);
                        }
                        callerGroupDone.countDown();
                        return group;
                    }
                    poolGroupRunning.countDown();
                    while (!giveUp.get()) {
                        algorithm.triggerCheckCancel();   // the hot loop of a BaseAlgorithm
                        LockSupport.parkNanos(100_000);
                    }
                    return group;
                }, algorithm::cancel);
            } catch (RuntimeException e) {
                thrown.set(e);
            }
        }, "planning-thread");
        callerRef.set(caller);
        caller.start();
        assertThat(callerGroupDone.await(10, TimeUnit.SECONDS)).isTrue();

        // Whether the caller is already waiting or still returning from its own group does not matter: the interrupt
        // status stays set until the wait sees it.
        caller.interrupt();
        caller.join(2_000);
        boolean stillRunning = caller.isAlive();
        giveUp.set(true);
        caller.join(10_000);

        assertThat(stillRunning).as("the run is still going 2 s after its thread was interrupted").isFalse();
        assertThat(thrown.get()).isInstanceOf(CancelException.class);
    }

}
