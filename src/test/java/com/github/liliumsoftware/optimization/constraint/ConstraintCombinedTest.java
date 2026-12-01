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
 * Demand capacity on the mixed fleet, time windows and a maximum duration at once, the way a real fleet is constrained:
 * the unit rule in the assignment, the route rules in the checkers and gates. See {@link ConstraintSweepTest}.
 */
class ConstraintCombinedTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.COMBINED;
    }

    /**
     * Every algorithm can break one of the rules.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of();
    }

    /**
     * The local searches find no cheaper feasible order of the most expensive feasible one under all three rules.
     */
    @Override
    Set<Algorithm> unchangedWhenWired() {
        return Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT);
    }

}
