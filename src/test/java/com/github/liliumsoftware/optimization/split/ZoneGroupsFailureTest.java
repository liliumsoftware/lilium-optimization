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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Pins how the parallel phase of {@link ZoneGroups} reports a failing group: only when every group has ended, as the
 * very exception object the group threw, with the failures of the other groups attached as suppressed exceptions, and
 * an {@link Error} of one group ahead of an exception of another. A parallel stream on its own returns as soon as one
 * task fails, leaving the others running, and hands a failure of a pool thread on as a copy.
 *
 * <p>Two groups always run at the same time, one on the calling thread and one on a pool thread; they are told apart
 * by the zone of their plan, not by their thread.
 */
class ZoneGroupsFailureTest {

    private static final long GUARD_SECONDS = 10;
    /**
     * How long a group gives a broken {@code apply} to return before the group ends. A correct {@code apply} cannot
     * return first, so a correct run always waits this long and never fails by timing.
     */
    private static final long STRAGGLER_WINDOW_MILLIS = 200;

    private final TestNode origin = TestNode.origin("O", 0, 0);
    private final MatrixCostCalculation calculation = new MatrixCostCalculation(OptimizationType.LOCATION_ZONE,
            Map.of("Z1", List.of("Z1"), "Z2", List.of("Z2")));
    private final TestAssignment assignment = new TestAssignment(List.of(new TestTrackable("X", 5),
            new TestTrackable("Y", 5)));
    private final List<TestPlan> plans = new ArrayList<>();

    private static boolean await(CountDownLatch latch, long millis) {
        try {
            return latch.await(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static RuntimeException raise(Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }
        throw (RuntimeException) failure;
    }

    @BeforeEach
    void twoIsolatedGroups() {
        for (String zone : List.of("Z1", "Z2")) {
            plans.add(new TestPlan("p" + zone, List.of(origin, TestNode.customer("c" + zone, zone, 10, 0, 1)), zone));
        }
        assertThat(assignment.assign(plans)).isTrue();
    }

    @Test
    void aFailureIsThrownOnlyWhenEveryGroupHasEnded() {
        // An exception and an error alike: neither may end the wait for the group that is still running.
        for (Throwable failure : List.of(new IllegalStateException("group Z1 failed"),
                new UnknownError("group Z1 failed badly"))) {
            CountDownLatch poolGroupRunning = new CountDownLatch(1);
            CountDownLatch applyReturned = new CountDownLatch(1);
            AtomicInteger running = new AtomicInteger();
            AtomicInteger completed = new AtomicInteger();
            AtomicBoolean outlivedApply = new AtomicBoolean();

            Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                    (others, group) -> {
                        if ("Z1".equals(group.getFirst().getZone())) {
                            await(poolGroupRunning, TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
                            throw raise(failure);
                        }
                        running.incrementAndGet();
                        poolGroupRunning.countDown();
                        outlivedApply.set(await(applyReturned, STRAGGLER_WINDOW_MILLIS));
                        running.decrementAndGet();
                        completed.incrementAndGet();
                        return group;
                    }));
            int stillRunning = running.get();
            applyReturned.countDown();

            assertThat(thrown).as("%s", failure).isSameAs(failure);
            assertThat(stillRunning).as("groups still running when apply threw %s", failure).isZero();
            assertThat(completed).as("the other group ran to its end before %s was thrown", failure).hasValue(1);
            assertThat(outlivedApply).as("a group saw apply return while it was running").isFalse();
        }
    }

    @Test
    void aFailureIsThrownAsTheVeryObjectTheGroupThrew() {
        // An exception and an error: both come back unwrapped and uncopied.
        for (Throwable failure : List.of(new IllegalStateException("group Z2 failed"),
                new UnknownError("group Z2 failed badly"))) {
            CountDownLatch poolGroupFailing = new CountDownLatch(1);

            Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                    (others, group) -> {
                        if ("Z1".equals(group.getFirst().getZone())) {
                            await(poolGroupFailing, TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
                            return group;
                        }
                        poolGroupFailing.countDown();
                        throw raise(failure);
                    }));

            assertThat(thrown).isSameAs(failure).hasNoSuppressedExceptions();
        }
    }

    @Test
    void theFailureOfTheOtherGroupIsSuppressedInTheOneThrown() {
        Map<String, RuntimeException> failures = Map.of("Z1", new IllegalStateException("group Z1 failed"),
                "Z2", new IllegalArgumentException("group Z2 failed"));
        CyclicBarrier bothRunning = new CyclicBarrier(2);

        Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                (others, group) -> {
                    try {
                        bothRunning.await(GUARD_SECONDS, TimeUnit.SECONDS);
                    } catch (InterruptedException | BrokenBarrierException | TimeoutException e) {
                        throw new AssertionError("the two groups did not run at the same time", e);
                    }
                    throw failures.get(group.getFirst().getZone());
                }));

        // Which of the two is first is a race; that nothing is lost and nothing is copied is not.
        assertThat(thrown).isIn(failures.values());
        assertThat(thrown.getSuppressed()).hasSize(1);
        assertThat(thrown.getSuppressed()[0]).isNotSameAs(thrown).isIn(failures.values());
    }

    @Test
    void anErrorOfOneGroupIsThrownAheadOfAnExceptionOfAnotherWhicheverCameFirst() {
        // Z1 fails first and Z2 a moment later, once with the exception first and once with the error first. The error
        // is what apply throws in both orders, as the very object, and only after both groups have ended. (The pause
        // only makes the intended order likely; the outcome must be the same in either order.)
        IllegalStateException exception = new IllegalStateException("a group failed");
        for (boolean errorFirst : new boolean[] {false, true}) {
            Error error = new UnknownError("a group failed badly");
            CountDownLatch firstFailing = new CountDownLatch(1);
            AtomicInteger ended = new AtomicInteger();

            Throwable thrown = catchThrowable(() -> ZoneGroups.apply(calculation, assignment, 2, plans,
                    (others, group) -> {
                        boolean first = "Z1".equals(group.getFirst().getZone());
                        if (first) {
                            firstFailing.countDown();
                        } else {
                            await(firstFailing, TimeUnit.SECONDS.toMillis(GUARD_SECONDS));
                            await(new CountDownLatch(1), STRAGGLER_WINDOW_MILLIS / 4);
                        }
                        ended.incrementAndGet();
                        throw raise(first == errorFirst ? error : exception);
                    }));

            assertThat(thrown).as("error first: %s", errorFirst).isSameAs(error);
            assertThat(ended).as("groups that had ended when apply threw").hasValue(2);
        }
    }

}
