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

package com.github.liliumsoftware.optimization.support;

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * {@link TrackableAssignment} over an arbitrary compatibility relation, for checking the augmenting-path matching
 * against an independent brute-force matcher: a unit fits a plan when {@code accepts} says so, the list hook takes the
 * first fitting unit of the offered order, and every unit is its own category (so the exchange and reassign passes
 * probe every pair; the plans' cost does not depend on the unit, so they never move one). Every call of the
 * single-unit hook is recorded with the plan object it was given, so tests can tell probes on copies from the final
 * assignment of the plans themselves.
 */
public final class CompatibilityAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

    private final BiPredicate<TestPlan, TestTrackable> accepts;
    private final Comparator<TestTrackable> comparator;
    private final boolean augmentingPaths;
    private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    private long listCalls;

    public CompatibilityAssignment(List<TestTrackable> trackables, BiPredicate<TestPlan, TestTrackable> accepts,
            Comparator<TestTrackable> comparator, boolean augmentingPaths) {
        super(trackables);
        this.accepts = accepts;
        this.comparator = comparator;
        this.augmentingPaths = augmentingPaths;
    }

    /**
     * Whether {@code plan} accepts {@code unit} under the relation, without recording a call.
     */
    public boolean fits(TestPlan plan, TestTrackable unit) {
        return accepts.test(plan, unit);
    }

    /**
     * Every call of {@code assign(plan, unit)} so far, in call order.
     */
    public List<Call> unitCalls() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    /**
     * The number of calls of both hooks so far.
     */
    public synchronized long hookCalls() {
        return listCalls + calls.size();
    }

    @Override
    protected boolean isAugmentingPathRepair() {
        return augmentingPaths;
    }

    @Override
    protected boolean assign(TestPlan plan, TestTrackable trackable) {
        calls.add(new Call(plan, trackable));
        boolean fits = accepts.test(plan, trackable);
        plan.setTrackable(fits ? trackable : null);
        return fits;
    }

    @Override
    protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
        synchronized (this) {
            listCalls++;
        }
        for (TestTrackable trackable : trackables) {
            if (accepts.test(plan, trackable)) {
                plan.setTrackable(trackable);
                return true;
            }
        }
        plan.setTrackable(null);
        return false;
    }

    @Override
    protected Comparator<TestTrackable> comparator(TestPlan plan) {
        return comparator;
    }

    @Override
    protected TrackableCategory getCategory(TestTrackable trackable) {
        return new UnitCategory(trackable.toString());
    }

    /**
     * One call of the single-unit hook: the plan object it was given and the unit.
     *
     * @param plan the plan object (a copy when the call was a probe)
     * @param unit the unit offered
     */
    public record Call(TestPlan plan, TestTrackable unit) {
    }

    private record UnitCategory(String unit) implements TrackableCategory {
    }

}
