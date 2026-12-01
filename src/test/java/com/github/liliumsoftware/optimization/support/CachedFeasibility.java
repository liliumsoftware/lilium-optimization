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

import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityResult;

import java.util.function.Predicate;

/**
 * Feasibility checker for {@link CachedCostPlan}s decided by a predicate: {@link #always()} isolates cost behaviour
 * from feasibility filtering, {@link #when(Predicate)} states a rule in one line.
 */
public final class CachedFeasibility implements FeasibilityChecker<CachedCostPlan> {

    private static final FeasibilityResult REFUSED = new FeasibilityResult() {
        @Override
        public String getCause() {
            return "refused";
        }

        @Override
        public Object[] getParams() {
            return new Object[0];
        }
    };

    private final Predicate<CachedCostPlan> feasible;

    private CachedFeasibility(Predicate<CachedCostPlan> feasible) {
        this.feasible = feasible;
    }

    public static CachedFeasibility always() {
        return new CachedFeasibility(plan -> true);
    }

    public static CachedFeasibility when(Predicate<CachedCostPlan> feasible) {
        return new CachedFeasibility(feasible);
    }

    @Override
    public FeasibilityResult getResult(CachedCostPlan plan) {
        return feasible.test(plan) ? FeasibilityResult.FEASIBLE : REFUSED;
    }

    @Override
    public String getMessage(String key, Object... params) {
        return key;
    }

}
