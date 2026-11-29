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
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;
import com.github.liliumsoftware.optimization.support.TestTrackable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Pins the {@code onCancel} action of the six-argument {@link ZoneGroups#apply}: it runs once, on the thread of the
 * first group of the parallel phase that is cancelled, and for no other outcome.
 */
class ZoneGroupsOnCancelTest {

    private static final long GUARD_SECONDS = 10;

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
            Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
    private final TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5),
            new TestTrackable("Y", 5)));
    private final List<TestPlan> plans = new ArrayList<>();
    private final AtomicInteger cancels = new AtomicInteger();

    private static void meet(CyclicBarrier barrier) {
        try {
            barrier.await(GUARD_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
            throw new AssertionError("the two groups did not run at the same time", e);
        }
    }

    @BeforeEach
    void twoIsolatedGroups() {
        for (String zone : List.of("Z1", "Z2")) {
            plans.add(new TestPlan("p" + zone, List.of(origin, TestNode.customer("c" + zone, zone, 10, 0, 1)), zone));
        }
        assertThat(assignment.assign(plans)).isTrue();
    }

    @Test
    void onCancelRunsOnceOnTheThreadOfTheFirstCancelledGroup() throws InterruptedException {
        // Group Z1 is cancelled first. Group Z2 is cancelled only once onCancel has run, which is after Z1's
        // exception was recorded as the first, so the order is fixed without any sleep.
        CancelException first = new CancelException("group Z1 cancelled");
        CancelException second = new CancelException("group Z2 cancelled");
        CyclicBarrier bothRunning = new CyclicBarrier(2);
        CountDownLatch cancelSeen = new CountDownLatch(1);
        AtomicReference<Thread> cancelledGroupThread = new AtomicReference<>();
        AtomicReference<Thread> onCancelThread = new AtomicReference<>();

        Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                (others, group) -> {
                    meet(bothRunning);
                    if (group.getFirst().getZone().equals("Z1")) {
                        cancelledGroupThread.set(Thread.currentThread());
                        throw first;
                    }
                    try {
                        assertThat(cancelSeen.await(GUARD_SECONDS, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    throw second;
                }, () -> {
                    cancels.incrementAndGet();
                    onCancelThread.set(Thread.currentThread());
                    cancelSeen.countDown();
                }));

        assertThat(thrown).isSameAs(first);
        // the other group's CancelException is an echo of the same cancellation, not a further failure
        assertThat(thrown.getSuppressed()).isEmpty();
        assertThat(cancels).as("onCancel runs for the first cancelled group only").hasValue(1);
        assertThat(onCancelThread.get()).isNotNull().isSameAs(cancelledGroupThread.get());
    }

    @Test
    void onCancelIsNotRunWhenAGroupFailsWithAnotherException() {
        IllegalStateException failure = new IllegalStateException("group Z1 failed");

        Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                (others, group) -> {
                    if (group.getFirst().getZone().equals("Z1")) {
                        throw failure;
                    }
                    return group;
                }, cancels::incrementAndGet));

        assertThat(thrown).isSameAs(failure);
        assertThat(cancels).hasValue(0);
    }

    @Test
    void onCancelIsNotRunWhenEveryGroupSucceeds() {
        List<TestPlan> result = ZoneGroups.apply(calculation, assignment, 2, plans, (others, group) -> group,
                cancels::incrementAndGet);

        assertThat(result).containsExactlyElementsOf(plans);
        assertThat(cancels).hasValue(0);
    }

    @Test
    void aNullOnCancelIsRejectedBeforeAnythingRuns() {
        AtomicInteger runs = new AtomicInteger();

        assertThatThrownBy(() -> ZoneGroups.apply(calculation, assignment, 2, plans, (others, group) -> {
            runs.incrementAndGet();
            return group;
        }, null)).isInstanceOf(NullPointerException.class).hasMessageContaining("onCancel");
        assertThatThrownBy(() -> ZoneGroups.apply(calculation, assignment, 2, new ArrayList<TestPlan>(),
                (others, group) -> group, null)).isInstanceOf(NullPointerException.class);

        assertThat(runs).hasValue(0);
    }

}
