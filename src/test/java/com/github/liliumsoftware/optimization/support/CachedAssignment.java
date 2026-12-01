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
 * {@link TrackableAssignment} over {@link CachedCostPlan}s with the rule of {@link TestAssignment}: a unit fits a plan
 * when its capacity is at least the plan's customer count, smallest fitting unit first.
 */
public final class CachedAssignment extends TrackableAssignment<CachedCostPlan, TestTrackable> {

    public CachedAssignment(List<TestTrackable> trackables) {
        super(trackables);
    }

    private static boolean fits(CachedCostPlan plan, TestTrackable trackable) {
        return plan.getCustomerCount() <= trackable.getCapacity();
    }

    @Override
    protected boolean assign(CachedCostPlan plan, TestTrackable trackable) {
        plan.setTrackable(fits(plan, trackable) ? trackable : null);
        return plan.getTrackable() != null;
    }

    @Override
    protected boolean assign(CachedCostPlan plan, List<TestTrackable> trackables) {
        plan.setTrackable(trackables.stream().filter(trackable -> fits(plan, trackable)).findFirst().orElse(null));
        return plan.getTrackable() != null;
    }

    @Override
    protected Comparator<TestTrackable> comparator(CachedCostPlan plan) {
        return CapacityRules.comparator();
    }

    @Override
    protected TrackableCategory getCategory(TestTrackable trackable) {
        return CapacityRules.category(trackable);
    }

}
