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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * The validation, defaults, copies and removal-count bounds of {@link AlnsParameters}.
 */
class AlnsParametersTest {

    private static final AlnsParameters DEFAULTS = AlnsParameters.defaults();

    static Stream<UnaryOperator<AlnsParameters>> invalid() {
        return Stream.of(
                p -> p.withIterations(-1, 1),
                p -> p.withIterations(1, 0),
                p -> p.withRemoval(-0.1, 0.4, 30),
                p -> p.withRemoval(0.5, 0.4, 30),
                p -> p.withRemoval(0.1, 1.1, 30),
                p -> p.withRemoval(Double.NaN, 0.4, 30),
                p -> p.withRemoval(0.1, 0.4, 0),
                p -> p.withDestroyOperators(),
                p -> p.withDestroyOperators(AlnsDestroyOperator.WORST, AlnsDestroyOperator.WORST),
                p -> p.withRandomness(0.5, 6),
                p -> p.withRandomness(3, Double.POSITIVE_INFINITY),
                p -> p.withAdaptation(0, 0.1, 33, 9, 13),
                p -> p.withAdaptation(100, -0.1, 33, 9, 13),
                p -> p.withAdaptation(100, 1.1, 33, 9, 13),
                p -> p.withAdaptation(100, 0.1, -1, 9, 13),
                p -> p.withAdaptation(100, 0.1, 33, Double.NaN, 13),
                p -> p.withAdaptation(100, 0.1, 33, 9, Double.POSITIVE_INFINITY),
                p -> p.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, -0.01, 0.99),
                p -> p.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, Double.NaN, 0.99),
                p -> p.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 0.05, 0),
                p -> p.withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 0.05, 1.01));
    }

    @Test
    void theDefaultsAreTheDocumentedValues() {
        assertThat(DEFAULTS.seed()).isZero();
        assertThat(DEFAULTS.iterations()).isEqualTo(1000);
        assertThat(DEFAULTS.maxIterationsWithoutImprovement()).isEqualTo(Integer.MAX_VALUE);
        assertThat(DEFAULTS.minRemovalFraction()).isEqualTo(0.05);
        assertThat(DEFAULTS.maxRemovalFraction()).isEqualTo(0.4);
        assertThat(DEFAULTS.maxRemovalCount()).isEqualTo(15);
        assertThat(DEFAULTS.destroyOperators()).containsExactly(AlnsDestroyOperator.values());
        assertThat(DEFAULTS.worstRemovalRandomness()).isEqualTo(3);
        assertThat(DEFAULTS.relatedRemovalRandomness()).isEqualTo(6);
        assertThat(DEFAULTS.segmentLength()).isEqualTo(100);
        assertThat(DEFAULTS.reactionFactor()).isEqualTo(0.1);
        assertThat(DEFAULTS.newBestScore()).isEqualTo(33);
        assertThat(DEFAULTS.betterScore()).isEqualTo(9);
        assertThat(DEFAULTS.acceptedScore()).isEqualTo(13);
        assertThat(DEFAULTS.acceptance()).isEqualTo(AlnsAcceptance.SIMULATED_ANNEALING);
        assertThat(DEFAULTS.startTemperatureControl()).isEqualTo(0.002);
        assertThat(Math.pow(DEFAULTS.coolingRate(), 1000)).as("end of the default schedule")
                .isCloseTo(0.002, within(0.0002));
    }

    @ParameterizedTest
    @MethodSource("invalid")
    void anOutOfRangeComponentIsRejected(UnaryOperator<AlnsParameters> change) {
        assertThatThrownBy(() -> change.apply(DEFAULTS)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theBoundaryValuesOfEveryRangeAreAccepted() {
        AlnsParameters lowest = DEFAULTS.withIterations(0, 1).withRemoval(0, 0, 1).withRandomness(1, 1)
                .withAdaptation(1, 0, 0, 0, 0).withAcceptance(AlnsAcceptance.SIMULATED_ANNEALING, 0, 1);

        assertThat(lowest).isEqualTo(new AlnsParameters(0, 0, 1, 0, 0, 1, List.of(AlnsDestroyOperator.values()), 1, 1,
                1, 0, 0, 0, 0, AlnsAcceptance.SIMULATED_ANNEALING, 0, 1));
        assertThat(DEFAULTS.withRemoval(1, 1, 1).withAdaptation(1, 1, 0, 0, 0).reactionFactor()).isEqualTo(1.0);
        assertThat(AlnsParameters.geometricCoolingRate(0.25, 1)).isEqualTo(0.25);
    }

    @Test
    void nullOperatorsAndAcceptanceAreRejected() {
        assertThatThrownBy(() -> DEFAULTS.withDestroyOperators((AlnsDestroyOperator) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> DEFAULTS.withAcceptance(null, 0.05, 0.99)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theOperatorListIsCopiedAndUnmodifiable() {
        List<AlnsDestroyOperator> operators = new ArrayList<>(List.of(AlnsDestroyOperator.RANDOM));
        AlnsParameters parameters = new AlnsParameters(1, 10, 10, 0.1, 0.4, 30, operators, 3, 6, 100, 0.1, 33, 9, 13,
                AlnsAcceptance.IMPROVEMENT, 0, 1);
        operators.add(AlnsDestroyOperator.ROUTE);

        assertThat(parameters.destroyOperators()).containsExactly(AlnsDestroyOperator.RANDOM);
        assertThatThrownBy(() -> parameters.destroyOperators().add(AlnsDestroyOperator.WORST))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void theCopiesChangeOnlyTheirComponents() {
        assertThat(DEFAULTS.withSeed(7)).isEqualTo(new AlnsParameters(7, 1000, Integer.MAX_VALUE, 0.05, 0.4, 15,
                List.of(AlnsDestroyOperator.values()), 3, 6, 100, 0.1, 33, 9, 13,
                AlnsAcceptance.SIMULATED_ANNEALING, 0.002, DEFAULTS.coolingRate()));
        AlnsParameters changed = DEFAULTS.withIterations(5, 4).withRemoval(0.2, 0.3, 7)
                .withDestroyOperators(AlnsDestroyOperator.ROUTE, AlnsDestroyOperator.RANDOM).withRandomness(2, 4)
                .withAdaptation(50, 0.2, 10, 5, 1).withAcceptance(AlnsAcceptance.IMPROVEMENT, 0.1, 0.9);
        assertThat(changed).isEqualTo(new AlnsParameters(0, 5, 4, 0.2, 0.3, 7,
                List.of(AlnsDestroyOperator.ROUTE, AlnsDestroyOperator.RANDOM), 2, 4, 50, 0.2, 10, 5, 1,
                AlnsAcceptance.IMPROVEMENT, 0.1, 0.9));
    }

    @Test
    void theGeometricCoolingRateReachesTheEndFraction() {
        double rate = AlnsParameters.geometricCoolingRate(0.002, 5000);

        assertThat(Math.pow(rate, 5000)).isCloseTo(0.002, within(1e-9));
        assertThat(AlnsParameters.geometricCoolingRate(1, 10)).isEqualTo(1.0);
        assertThatThrownBy(() -> AlnsParameters.geometricCoolingRate(0, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AlnsParameters.geometricCoolingRate(1.5, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AlnsParameters.geometricCoolingRate(0.5, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theRemovalBoundsFollowTheDocumentedFormula() {
        assertThat(DEFAULTS.removalBounds(0)).containsExactly(0, 0);
        assertThat(DEFAULTS.removalBounds(1)).containsExactly(1, 1);
        assertThat(DEFAULTS.removalBounds(5)).as("ceil(0.25), floor(2)").containsExactly(1, 2);
        assertThat(DEFAULTS.removalBounds(20)).containsExactly(1, 8);
        assertThat(DEFAULTS.removalBounds(100)).as("capped at 15").containsExactly(5, 15);
        assertThat(DEFAULTS.removalBounds(1000)).as("the lower bound never passes the cap").containsExactly(15, 15);
        assertThat(DEFAULTS.withRemoval(0, 0, 30).removalBounds(50)).as("at least one").containsExactly(1, 1);
        assertThat(DEFAULTS.withRemoval(1, 1, 1000).removalBounds(50)).containsExactly(50, 50);
    }

}
