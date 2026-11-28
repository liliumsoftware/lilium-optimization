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

package com.github.liliumsoftware.optimization.constraint;

import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;

import java.util.Set;

/**
 * Time windows with waiting, service times and a depot horizon: an order-dependent rule, so every operator must put the
 * route to the gate (or its checker) in its final order, after any reversal, relocation or local search. Unwired, every
 * algorithm breaks it, the local searches included. See {@link ConstraintSweepTest}; the hand-made cases of
 * {@link ConstraintTimeWindowOrderTest} show the order dependence move by move.
 */
class ConstraintTimeWindowTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.TIME_WINDOWS;
    }

    /**
     * Every algorithm can break a time window, a reordering included.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of();
    }

    /**
     * The input routes of the local searches are their most expensive feasible orders; under these windows reversing
     * a stretch of one never yields a cheaper feasible order, so 2-opt keeps them (Or-opt does find moves).
     */
    @Override
    Set<Algorithm> unchangedWhenWired() {
        return Set.of(Algorithm.TWO_OPT);
    }

}
