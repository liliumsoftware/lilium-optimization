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

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;
import com.github.liliumsoftware.optimization.domain.Nodeable;
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.exception.CancelException;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BiFunction;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

/**
 * Runs an inter-plan optimizer over the independent zone groups of a plan set, in parallel and deterministically,
 * while the groups share one fleet.
 *
 * <p><strong>Phase 1, parallel.</strong> Every group is optimized at the same time, each limited to the units its own
 * plans hold ({@link TrackableAssignment#withoutIdleUnits}): units held by other groups and idle units are both out of
 * reach. The groups therefore never compete for a unit, and each group's result depends only on its own input.
 *
 * <p><strong>Phase 2, ordered.</strong> Every group that was seen to want an idle unit in phase 1 (an assignment was
 * refused, or left more expensive, for want of one; see {@link TrackableAssignment#wantedIdleUnits}) is optimized
 * once more while the fleet still has idle units, one after the other in the order of its first plan in the input,
 * now against the current plans of all other groups: a group may take an idle unit, and the groups after it see that
 * unit as taken. With exact idle-unit detection ({@link TrackableAssignment#wantedFreedUnits}) a group that saw a
 * refusal also gets that pass when a unit another group held at the start is idle by its turn. The other groups are
 * not run again. By default the test is a heuristic (see {@link TrackableAssignment#wantedIdleUnits} for what it
 * misses); even the exact test only asks whether the refused assignments themselves could have succeeded, not what
 * the optimizer would have tried instead. A grouped run can therefore stop short of what the same optimizer finds on
 * all plans as a single group; it never returns an invalid result.
 * Phase 2 is skipped altogether when one unit may back several plans ({@link TrackableAssignment#sharesUnits()}).
 *
 * <p>Both phases have a fixed outcome for a given input, so the result never depends on thread timing or hash order;
 * no unit is ever booked twice. Groups come back in the order of their first plan in the input. A single group runs
 * directly, once, with an empty plain {@code otherPlans} (so the whole pool, idle units included, is in reach), and an
 * empty input returns at once without calling the optimizer.
 *
 * <p><strong>Optimizer contract.</strong> The phase-1 {@code otherPlans} lists read the units of the other groups from
 * those groups' original plan objects while all groups run, so the optimizer must assign resources on copies of its
 * group's plans, or otherwise never leave an original plan object without its unit (not even transiently, as the
 * greedy step of {@link TrackableAssignment#assign(List, List)} may when it reassigns the given plan objects in
 * place). Otherwise a concurrent group could see that unit as free and book it too. The optimizer runs concurrently on
 * different groups, so it must be safe to call from several threads at once.
 *
 * <p><strong>Failures and cancellation.</strong> Phase 1 always waits for every group before it reports an exception
 * of the optimizer, so no group is still running (and still calling the optimizer's hooks) once {@code apply} has
 * thrown. The exception thrown is the one that occurred first; exceptions of other groups are attached to it as
 * suppressed exceptions (except that the {@link CancelException}s of the other groups are not attached to a
 * {@code CancelException}: they are echoes of one cancellation); an {@link Error} takes precedence over them. The
 * calling thread runs the first group and then waits for the others, which run on pool threads
 * ({@link java.util.concurrent.ForkJoinPool#commonPool()}) and do not see an interrupt of the calling thread. An
 * interrupt of the calling thread during phase 1 is therefore handled here as well, also while it only waits: it
 * counts as a cancellation, as it does for a {@code BaseAlgorithm}, and ends the call with a {@link CancelException}
 * (the thread's interrupt status stays set). In both cases, a group that is cancelled
 * (it throws a {@link CancelException}) and an interrupted caller, the {@code onCancel} action of the six-argument
 * {@code apply} is run once so that the groups on the other threads stop as well; the algorithms of this library pass
 * their own {@code cancel()}. Without it the other groups run to completion first.
 */
public final class ZoneGroups {

    private ZoneGroups() {
    }

    /**
     * Partitions {@code plans} into at most {@code maxSplitCount} zone groups (see {@link ZoneSplitAlgorithm#groups})
     * and runs {@code optimizer} over them in the two phases described above. An empty {@code plans} yields an empty
     * list and a single group is optimized once, directly. A cancelled group does not stop the others (see
     * {@link #apply(PathCostCalculation, TrackableAssignment, int, List, BiFunction, Runnable)}).
     *
     * @param <P>                 the plan type
     * @param <N>                 the node type
     * @param costCalculation     the zone predicates the groups are formed by
     * @param trackableAssignment the shared fleet: builds the phase-1 {@code otherPlans} lists
     *                            ({@link TrackableAssignment#withoutIdleUnits}) and decides, per group, whether phase 2
     *                            runs ({@link TrackableAssignment#sharesUnits},
     *                            {@link TrackableAssignment#wantedIdleUnits},
     *                            {@link TrackableAssignment#wantedFreedUnits},
     *                            {@link TrackableAssignment#hasIdleUnits})
     * @param maxSplitCount       upper bound on the number of groups; at least {@code 1}
     * @param plans               the plans to optimize; not modified, but the plan objects are handed to the optimizer
     * @param optimizer           {@code (otherPlans, group) -> optimized group}: receives a new mutable list per group,
     *                            may mutate and return it, and must assign resources against {@code otherPlans} through
     *                            {@link TrackableAssignment} (see the optimizer contract above)
     * @return a new mutable list holding every group's result, groups in the order of their first plan in
     *         {@code plans}
     * @throws IllegalArgumentException if {@code maxSplitCount < 1}
     */
    public static <P extends Planable<P, N, ?>, N extends Nodeable<N>> List<P> apply(
            PathCostCalculation<P, N, ?> costCalculation, TrackableAssignment<P, ?> trackableAssignment,
            int maxSplitCount, List<P> plans, BiFunction<List<P>, List<P>, List<P>> optimizer) {
        return apply(costCalculation, trackableAssignment, maxSplitCount, plans, optimizer, () -> {
        });
    }

    /**
     * Like {@link #apply(PathCostCalculation, TrackableAssignment, int, List, BiFunction)}, with an action that stops
     * the remaining groups when one of them is cancelled (see the class description).
     *
     * @param <P>                 the plan type
     * @param <N>                 the node type
     * @param costCalculation     the zone predicates the groups are formed by
     * @param trackableAssignment the shared fleet
     * @param maxSplitCount       upper bound on the number of groups; at least {@code 1}
     * @param plans               the plans to optimize; not modified, but the plan objects are handed to the optimizer
     * @param optimizer           {@code (otherPlans, group) -> optimized group}, as in the five-argument overload
     * @param onCancel            run once, when the first group of phase 1 throws a {@link CancelException} (on that
     *                            group's thread) or the calling thread is interrupted while it waits (on the calling
     *                            thread); it should make the optimizer stop on every thread (for a
     *                            {@code BaseAlgorithm}, its {@code cancel()}) and must not throw
     * @return a new mutable list holding every group's result, groups in the order of their first plan in
     *         {@code plans}
     * @throws IllegalArgumentException if {@code maxSplitCount < 1}
     * @throws NullPointerException     if {@code onCancel} is {@code null}
     * @throws CancelException          if the calling thread is interrupted during the parallel phase, or a group is
     *                                  cancelled
     * @since 3.2.0
     */
    // The futures of the group tasks are not kept: a task reports its outcome and its end itself (see runGroup).
    // runGroup catches RuntimeException and Error on purpose: whatever a group throws is held until every group has
    // ended, then rethrown.
    @SuppressWarnings({"FutureReturnValueIgnored", "PMD.AvoidCatchingGenericException"})
    public static <P extends Planable<P, N, ?>, N extends Nodeable<N>> List<P> apply(
            PathCostCalculation<P, N, ?> costCalculation, TrackableAssignment<P, ?> trackableAssignment,
            int maxSplitCount, List<P> plans, BiFunction<List<P>, List<P>, List<P>> optimizer, Runnable onCancel) {
        Objects.requireNonNull(onCancel, "onCancel");
        List<List<P>> groups = new ZoneSplitAlgorithm<>(costCalculation, maxSplitCount).groups(plans);
        if (groups.isEmpty()) {
            return new ArrayList<>();
        }
        if (groups.size() == 1) {
            return new ArrayList<>(optimizer.apply(new ArrayList<>(), groups.getFirst()));
        }
        List<List<P>> heldUnitsOnly = new ArrayList<>(groups.size());
        for (int g = 0; g < groups.size(); g++) {
            heldUnitsOnly.add(trackableAssignment.withoutIdleUnits(others(groups, g), groups.get(g)));
        }
        // A failing group must not end the phase while other groups are still running, so each failure is caught
        // where it happens and rethrown only when every group has ended. The calling thread runs the first group
        // itself and then waits for the others on a latch: unlike the join of a parallel stream, that wait can be
        // interrupted, so an interrupt is noticed even after the caller's own group has ended.
        AtomicReference<RuntimeException> firstFailure = new AtomicReference<>();
        AtomicReference<Error> firstError = new AtomicReference<>();
        AtomicReferenceArray<Outcome<P>> outcomes = new AtomicReferenceArray<>(groups.size());
        CountDownLatch running = new CountDownLatch(groups.size());
        IntConsumer runGroup = index -> {
            try {
                outcomes.set(index, new Outcome<>(new ArrayList<>(
                        optimizer.apply(heldUnitsOnly.get(index), groups.get(index))), null));
            } catch (CancelException e) {
                outcomes.set(index, new Outcome<>(null, e));
                if (firstFailure.compareAndSet(null, e)) {
                    onCancel.run();
                }
            } catch (RuntimeException e) {
                // deliberately general: whatever the optimizer throws is held until every group has ended
                outcomes.set(index, new Outcome<>(null, e));
                firstFailure.compareAndSet(null, e);
            } catch (Error e) {
                firstError.compareAndSet(null, e);
            } finally {
                running.countDown();
            }
        };
        for (int g = 1; g < groups.size(); g++) {
            int index = g;
            // runAsync rather than the common pool directly: it still runs the task when that pool has no threads
            CompletableFuture.runAsync(() -> runGroup.accept(index));
        }
        runGroup.accept(0);
        await(running, firstFailure, onCancel);
        if (firstError.get() != null) {
            throw firstError.get();
        }
        RuntimeException failure = firstFailure.get();
        if (failure != null) {
            for (int g = 0; g < outcomes.length(); g++) {
                RuntimeException other = outcomes.get(g).failure();
                // the other groups' CancelExceptions are echoes of one cancellation, not further failures
                if (other != null && other != failure
                        && !(failure instanceof CancelException && other instanceof CancelException)) {
                    failure.addSuppressed(other);
                }
            }
            throw failure;
        }
        List<List<P>> results = new ArrayList<>(groups.size());
        for (int g = 0; g < outcomes.length(); g++) {
            results.add(outcomes.get(g).plans());
        }
        if (!trackableAssignment.sharesUnits()) {
            for (int g = 0; g < results.size(); g++) {
                if ((trackableAssignment.wantedIdleUnits(heldUnitsOnly.get(g))
                        || trackableAssignment.wantedFreedUnits(heldUnitsOnly.get(g), flatten(results)))
                        && trackableAssignment.hasIdleUnits(flatten(results))) {
                    results.set(g, new ArrayList<>(optimizer.apply(others(results, g), results.get(g))));
                }
            }
        }
        return flatten(results);
    }

    /**
     * Waits until every group has ended. An interrupt of the waiting thread is a cancellation of the whole run, as it
     * is for a {@code BaseAlgorithm}: it is recorded as the failure (unless a group failed first), {@code onCancel} is
     * run so that the groups stop, and the wait goes on until they all have; the thread's interrupt status is left set.
     */
    private static void await(CountDownLatch running, AtomicReference<RuntimeException> firstFailure,
            Runnable onCancel) {
        boolean interrupted = false;
        while (true) {
            try {
                running.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
                if (firstFailure.compareAndSet(null, new CancelException("Algorithm cancelled"))) {
                    onCancel.run();
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static <P> List<P> others(List<List<P>> groups, int group) {
        List<P> others = new ArrayList<>();
        for (int h = 0; h < groups.size(); h++) {
            if (h != group) {
                others.addAll(groups.get(h));
            }
        }
        return others;
    }

    private static <P> List<P> flatten(List<List<P>> groups) {
        return groups.stream().flatMap(List::stream).collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * What phase 1 produced for one group: its plans, or the exception that ended it.
     */
    private record Outcome<P>(List<P> plans, RuntimeException failure) {
    }

}
