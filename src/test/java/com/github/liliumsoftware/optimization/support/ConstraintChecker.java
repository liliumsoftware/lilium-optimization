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

import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Every rule of a {@link ConstraintModel} as a {@link FeasibilityChecker}, judged with the unit the plan holds (a plan
 * without a unit is judged against the largest unit of the fleet): what a consumer hands to the templates that hold a
 * checker (2-opt, open 2-opt, Or-opt, 2-opt*, insertion) and wires into the {@code isRouteFeasible} gate of all the
 * others ({@code withRouteFeasibility} on the fixtures and {@link ConstraintAlns}). Side-effect free apart from a
 * thread-safe call counter. Works for any plan type over {@link TestNode}s and {@link TestTrackable}s, so the same rule
 * judges {@link TestPlan}s and {@link CachedCostPlan}s.
 *
 * @param <P> the plan type
 */
public final class ConstraintChecker<P extends Planable<P, TestNode, TestTrackable>> implements FeasibilityChecker<P> {

    private final ConstraintModel model;
    private final boolean anyUnit;
    private final AtomicLong calls = new AtomicLong();

    public ConstraintChecker(ConstraintModel model) {
        this(model, false);
    }

    private ConstraintChecker(ConstraintModel model, boolean anyUnit) {
        this.model = model;
        this.anyUnit = anyUnit;
    }

    /**
     * A checker that judges a route as if it held no unit ({@link ConstraintModel#firstViolationOfAnyUnit}): the load
     * against the largest unit of the fleet. Meant for an insertion nested in a template that re-assigns the resources
     * afterwards (k-medoids, destroy-repair, ALNS, exchange and relocate {@code INSERTION}), which then checks the
     * exact unit through the assignment and the gate; on its own it would let a route outgrow the unit it holds.
     */
    public static ConstraintChecker<TestPlan> ofAnyUnit(ConstraintModel model) {
        return new ConstraintChecker<>(model, true);
    }

    public static ConstraintChecker<TestPlan> forPlans(ConstraintModel model) {
        return new ConstraintChecker<>(model);
    }

    public static ConstraintChecker<CachedCostPlan> forCachedPlans(ConstraintModel model) {
        return new ConstraintChecker<>(model);
    }

    /**
     * How often {@link #getResult} has been asked so far.
     */
    public long calls() {
        return calls.get();
    }

    @Override
    public FeasibilityResult getResult(P plan) {
        calls.incrementAndGet();
        String violation = anyUnit ? model.firstViolationOfAnyUnit(plan) : model.firstViolation(plan);
        if (violation == null) {
            return FeasibilityResult.FEASIBLE;
        }
        return new FeasibilityResult() {
            @Override
            public String getCause() {
                return violation;
            }

            @Override
            public Object[] getParams() {
                return new Object[0];
            }
        };
    }

    @Override
    public String getMessage(String key, Object... params) {
        return key;
    }

}
