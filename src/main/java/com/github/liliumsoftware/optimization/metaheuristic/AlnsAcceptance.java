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

package com.github.liliumsoftware.optimization.metaheuristic;

/**
 * The criterion by which {@link AbstractAlnsAlgorithm} decides whether a repaired candidate replaces the current
 * solution. Whatever the criterion, the best solution found is kept separately and is what the algorithm returns, so
 * accepting a worse current solution never makes the result worse than the input.
 *
 * @since 3.2.0
 */
public enum AlnsAcceptance {

    /**
     * Simulated annealing (Kirkpatrick et al. 1983), as used by Ropke and Pisinger (2006): a candidate no more
     * expensive than the current solution is always accepted, a candidate {@code delta > 0} more expensive with
     * probability {@code exp(-delta / T)}. The start temperature is chosen so that a candidate
     * {@link AlnsParameters#startTemperatureControl() w} (a fraction) more expensive than the input is accepted with
     * probability one half, {@code T0 = w * cost(input) / ln 2}, and it is multiplied by the
     * {@link AlnsParameters#coolingRate() cooling rate} after every iteration. The random number of each test is drawn
     * from the run's seeded generator.
     */
    SIMULATED_ANNEALING,
    /**
     * Descent: only a candidate strictly cheaper than the current solution is accepted; the temperature parameters are
     * ignored. The search then never leaves a local optimum of the destroy-and-repair neighbourhood except by
     * randomized destruction.
     */
    IMPROVEMENT

}
