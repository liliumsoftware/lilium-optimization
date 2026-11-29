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

import java.util.Comparator;
import java.util.List;

/**
 * Concrete {@link TrackableAssignment} with the classic CVRP capacity rule: a unit fits a plan when the summed
 * {@linkplain TestNode#getDemand() demand} of the plan's customers ({@link DemandFeasibilityChecker#load}) is at most
 * the unit's {@linkplain TestTrackable#getCapacity() capacity}, which is read in demand units. It is the demand
 * counterpart of {@link TestAssignment} (whose rule counts customers): the smallest fitting unit is preferred, the code
 * breaks ties, and units of one capacity form one category.
 *
 * <p>{@link #withAugmentingPaths()} switches on the opt-in {@code isAugmentingPathRepair} hook.
 */
public final class DemandAssignment extends TrackableAssignment<TestPlan, TestTrackable> {

    private volatile boolean augmentingPaths;

    public DemandAssignment(List<TestTrackable> trackables) {
        super(trackables);
    }

    /**
     * Whether {@code trackable} can carry the demand of {@code plan}.
     */
    public static boolean fits(TestPlan plan, TestTrackable trackable) {
        return DemandFeasibilityChecker.load(plan) <= trackable.getCapacity();
    }

    /**
     * Completes refused assignments by augmenting paths ({@code isAugmentingPathRepair() == true}).
     */
    public DemandAssignment withAugmentingPaths() {
        augmentingPaths = true;
        return this;
    }

    @Override
    protected boolean isAugmentingPathRepair() {
        return augmentingPaths;
    }

    @Override
    protected boolean assign(TestPlan plan, TestTrackable trackable) {
        if (fits(plan, trackable)) {
            plan.setTrackable(trackable);
            return true;
        }
        plan.setTrackable(null);
        return false;
    }

    @Override
    protected boolean assign(TestPlan plan, List<TestTrackable> trackables) {
        for (TestTrackable trackable : trackables) {
            if (fits(plan, trackable)) {
                plan.setTrackable(trackable);
                return true;
            }
        }
        plan.setTrackable(null);
        return false;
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
