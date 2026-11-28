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
 * Maximum route distance (the longest single-customer route plus a quarter of the span, Manhattan): a rule on the route
 * alone. See {@link ConstraintSweepTest}.
 */
class ConstraintDistanceTest extends ConstraintSweepTest {

    @Override
    ConstraintInstances.Kind kind() {
        return ConstraintInstances.Kind.DISTANCE;
    }

    /**
     * The local searches only accept shorter routes, and the distance is the cost; k-medoids re-seeds around the
     * medoids and re-inserts every customer at its cheapest position, which keeps every route short enough on these
     * instances.
     */
    @Override
    Set<Algorithm> notBrokenUnwired() {
        return Set.of(Algorithm.TWO_OPT, Algorithm.OR_OPT, Algorithm.K_MEDOIDS);
    }

}
