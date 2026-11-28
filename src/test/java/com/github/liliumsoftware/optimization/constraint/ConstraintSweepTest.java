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

import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Algorithm;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Stats;
import com.github.liliumsoftware.optimization.support.ConstraintAlgorithms.Wiring;
import com.github.liliumsoftware.optimization.support.ConstraintInstances;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The contract of a consumer-defined constraint, checked for every route-changing algorithm on seeded instances of one
 * {@link ConstraintInstances.Kind} on which the constraint binds (12 customers, open and closed routes unless the
 * subclass says otherwise). Each subclass names its kind; the four sweeps are the same for all:
 * <ul>
 *   <li>wired through the route gate (unit rules in the assignment, every rule in the checkers and the gates), with
 *       and without the augmenting-path assignment repair, on two seeds per shape: every returned route obeys the rule
 *       with the unit it holds, every customer is served exactly once (or, where the algorithm documents dropping
 *       customers it cannot serve, the served ones are a subset; insertion's missing ones are exactly those it did not
 *       report inserted), every route holds a unit of the fleet, no unit is booked twice, the route shape is kept, and
 *       the results differ from the input (the gate lets the feasible moves through);</li>
 *   <li>wired through the assignment alone (gates at their default), one seed per shape: the same validation;</li>
 *   <li>wired through the checkers and gates alone (the assignment hands out any unit), one seed per shape: the same
 *       validation;</li>
 *   <li>not wired at all, two seeds per shape: the same instances break the rule, except for the algorithms that do
 *       not break it here (the subclass names them and why), so the wired sweeps are not vacuous.</li>
 * </ul>
 * Every result is validated by {@link ConstraintAlgorithms#runAndValidate} against the independent oracle
 * {@code ConstraintModel}, never against a cost or verdict of the library.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(120)
abstract class ConstraintSweepTest {

    static final int SEEDS = 2;
    static final int CUSTOMERS = 12;

    /**
     * The kind of instance the subclass sweeps.
     */
    abstract ConstraintInstances.Kind kind();

    /**
     * The route shapes swept: {@code false} for open, {@code true} for closed routes.
     */
    boolean[] shapes() {
        return new boolean[] {false, true};
    }

    /**
     * The algorithms that do not break the rule even unwired on these instances; the subclass gives the reason.
     */
    abstract Set<Algorithm> notBrokenUnwired();

    /**
     * The algorithms that, wired, find no feasible move on any of these instances (none by default).
     */
    Set<Algorithm> unchangedWhenWired() {
        return Set.of();
    }

    Stream<Algorithm> algorithms() {
        return Arrays.stream(Algorithm.values()).filter(this::applies);
    }

    private boolean applies(Algorithm algorithm) {
        for (boolean closed : shapes()) {
            if (algorithm.appliesTo(ConstraintInstances.generate(kind(), 1, CUSTOMERS, closed))) {
                return true;
            }
        }
        return false;
    }

    private Stats sweep(Algorithm algorithm, Wiring wiring, boolean augmentingPaths) {
        return sweep(algorithm, wiring, augmentingPaths, SEEDS);
    }

    private Stats sweep(Algorithm algorithm, Wiring wiring, boolean augmentingPaths, int seeds) {
        Stats total = new Stats(0, 0, 0, 0);
        for (boolean closed : shapes()) {
            Stats stats = ConstraintAlgorithms.sweep(algorithm, kind(), closed, seeds, CUSTOMERS, wiring,
                    augmentingPaths);
            total = new Stats(total.runs() + stats.runs(), total.violations() + stats.violations(),
                    total.changed() + stats.changed(), total.missing() + stats.missing());
        }
        assertThat(total.runs()).as("%s ran", algorithm).isPositive();
        return total;
    }

    private void assertNotVacuous(Algorithm algorithm, Stats stats) {
        if (unchangedWhenWired().contains(algorithm)) {
            assertThat(stats.changed()).as("%s finds no feasible move here", algorithm).isZero();
        } else {
            assertThat(stats.changed()).as("%s results that differ from the input", algorithm).isPositive();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("algorithms")
    void wiredThroughTheGateEveryRouteObeysTheRule(Algorithm algorithm) {
        Stats plain = sweep(algorithm, Wiring.GATE, false);
        Stats augmenting = sweep(algorithm, Wiring.GATE, true);
        assertThat(plain.violations() + augmenting.violations()).isZero();
        assertNotVacuous(algorithm, plain);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("algorithms")
    void wiredThroughTheAssignmentAloneEveryRouteObeysTheRule(Algorithm algorithm) {
        Stats stats = sweep(algorithm, Wiring.ASSIGNMENT, false, 1);
        assertThat(stats.violations()).isZero();
    }

    /**
     * The rules in the checkers and the gates only, none in the assignment, which hands out any unit: the gate's own
     * guarantee. Not run for 2-opt* on instances with a resource-dependent rule: it fails there, see
     * {@link ConstraintDefectTest}.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("algorithms")
    void wiredThroughTheGateAloneEveryRouteObeysTheRule(Algorithm algorithm) {
        assumeFalse(algorithm == Algorithm.TWO_OPT_STAR && kind().hasResourceRules(),
                "defect: 2-opt* does not gate the routes its re-assignment moves (ConstraintDefectTest)");
        Stats stats = sweep(algorithm, Wiring.GATE_ONLY, false, 1);
        assertThat(stats.violations()).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("algorithms")
    void unwiredTheSameInstancesBreakTheRule(Algorithm algorithm) {
        Stats stats = sweep(algorithm, Wiring.NONE, false);
        if (notBrokenUnwired().contains(algorithm)) {
            assertThat(stats.violations()).as("%s does not break this rule here", algorithm).isZero();
        } else {
            assertThat(stats.violations()).as("routes %s breaks unwired", algorithm).isPositive();
        }
    }

}
