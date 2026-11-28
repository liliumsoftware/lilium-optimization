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
import com.github.liliumsoftware.optimization.domain.Planable;
import com.github.liliumsoftware.optimization.domain.TrackableCategory;

import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A demand-aware, depot-aware {@link TrackableAssignment} over a {@link ConstraintModel}: the resource side of the
 * consumer's constraints. A unit fits a route when the model's unit rules accept it (its capacity in demand units
 * carries the route's load, it is bound to the route's origin depot); in {@link Scope#ROUTE} it must also obey the
 * model's route rules (distance, duration, time windows), which is how a rule every route must obey is enforced by the
 * assignment alone, as the README recommends for templates whose gate is not wired. Units are offered smallest capacity
 * first (code as tie-break); a unit's category is its depot and capacity, so the exchange and reassign repair passes
 * only swap units that differ in one of them.
 *
 * <p>Plans have no common resource setter, so the factory for each plan type passes one in.
 *
 * @param <P> the plan type
 */
public final class ConstraintAssignment<P extends Planable<P, TestNode, TestTrackable>>
        extends TrackableAssignment<P, TestTrackable> {

    private static final Comparator<TestTrackable> SMALLEST_FIRST =
            Comparator.comparingInt(TestTrackable::getCapacity).thenComparing(TestTrackable::getCode);

    private final ConstraintModel model;
    private final Scope scope;
    private final BiConsumer<P, TestTrackable> setter;
    private volatile boolean augmentingPaths;

    public ConstraintAssignment(List<TestTrackable> trackables, ConstraintModel model, Scope scope,
            BiConsumer<P, TestTrackable> setter) {
        super(trackables);
        this.model = model;
        this.scope = scope;
        this.setter = setter;
    }

    public static ConstraintAssignment<TestPlan> forPlans(List<TestTrackable> trackables, ConstraintModel model,
            Scope scope) {
        return new ConstraintAssignment<>(trackables, model, scope, TestPlan::setTrackable);
    }

    public static ConstraintAssignment<CachedCostPlan> forCachedPlans(List<TestTrackable> trackables,
            ConstraintModel model, Scope scope) {
        return new ConstraintAssignment<>(trackables, model, scope, CachedCostPlan::setTrackable);
    }

    /**
     * Completes refused assignments by augmenting paths ({@code isAugmentingPathRepair() == true}).
     */
    public ConstraintAssignment<P> withAugmentingPaths() {
        this.augmentingPaths = true;
        return this;
    }

    /**
     * Whether {@code unit} fits {@code plan} under this assignment's scope, without assigning it.
     */
    public boolean fits(P plan, TestTrackable unit) {
        return switch (scope) {
            case NONE -> true;
            case UNIT -> model.fitsUnit(plan, unit);
            case ROUTE -> model.fitsUnit(plan, unit) && model.fitsRoute(plan);
        };
    }

    @Override
    protected boolean isAugmentingPathRepair() {
        return augmentingPaths;
    }

    @Override
    protected boolean assign(P plan, TestTrackable trackable) {
        boolean fits = fits(plan, trackable);
        setter.accept(plan, fits ? trackable : null);
        return fits;
    }

    @Override
    protected boolean assign(P plan, List<TestTrackable> trackables) {
        for (TestTrackable trackable : trackables) {
            if (fits(plan, trackable)) {
                setter.accept(plan, trackable);
                return true;
            }
        }
        setter.accept(plan, null);
        return false;
    }

    @Override
    protected Comparator<TestTrackable> comparator(P plan) {
        return SMALLEST_FIRST;
    }

    @Override
    protected TrackableCategory getCategory(TestTrackable trackable) {
        return new UnitCategory(model.depotOf(trackable), trackable.getCapacity());
    }

    /**
     * Which of the model's rules the {@code assign} hooks enforce.
     */
    public enum Scope {
        /** None: every unit fits every route (the contrast runs that show a rule binds). */
        NONE,
        /** The unit rules: demand capacity and depot binding. */
        UNIT,
        /** The unit rules and the route rules (distance, duration, time windows, return depot). */
        ROUTE
    }

    private record UnitCategory(String depot, int capacity) implements TrackableCategory {
    }

}
