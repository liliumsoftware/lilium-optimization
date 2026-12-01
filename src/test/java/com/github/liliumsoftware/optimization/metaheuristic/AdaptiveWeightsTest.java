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

import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * The arithmetic of the adaptive mechanism and of the acceptance test, checked against hand-computed values: roulette
 * wheel selection, the segment update {@code w = (1 - r) * w + r * score / uses}, the start temperature
 * {@code w * cost / ln 2}, the annealing test {@code delta <= -T * ln(u)} and the biased pick {@code floor(y^p * n)}.
 */
class AdaptiveWeightsTest {

    // ---------------------------------------------------------------- roulette wheel

    @Test
    void equalWeightsSplitTheWheelEvenly() {
        AdaptiveWeights weights = new AdaptiveWeights(3, 0.1);

        assertThat(weights.select(0.0)).isZero();
        assertThat(weights.select(0.33)).isZero();
        assertThat(weights.select(0.34)).isEqualTo(1);
        assertThat(weights.select(0.66)).isEqualTo(1);
        assertThat(weights.select(0.67)).isEqualTo(2);
        assertThat(weights.select(Math.nextDown(1.0))).isEqualTo(2);
    }

    @Test
    void aSelectionDrawsExactlyOneNumber() {
        AdaptiveWeights weights = new AdaptiveWeights(4, 0.1);
        Random random = new Random(42);
        Random reference = new Random(42);

        int selected = weights.select(random);

        assertThat(selected).isEqualTo((int) (reference.nextDouble() * 4));
        assertThat(random.nextLong()).isEqualTo(reference.nextLong());
    }

    @Test
    void theSegmentUpdateMovesEachUsedWeightTowardsItsMeanScore() {
        AdaptiveWeights weights = new AdaptiveWeights(3, 0.1);
        weights.record(0, 33);
        weights.record(0, 13);
        weights.record(1, 0);

        weights.endSegment();

        // operator 0: 0.9 * 1 + 0.1 * (33 + 13) / 2 = 3.2; operator 1: 0.9 * 1 + 0.1 * 0 = 0.9; operator 2 unused: 1
        assertThat(weights.weight(0)).isCloseTo(3.2, within(1e-12));
        assertThat(weights.weight(1)).isCloseTo(0.9, within(1e-12));
        assertThat(weights.weight(2)).isEqualTo(1.0);
        // the wheel now spans 5.1: [0, 3.2) for 0, [3.2, 4.1) for 1, [4.1, 5.1) for 2
        assertThat(weights.select(3.19 / 5.1)).isZero();
        assertThat(weights.select(3.21 / 5.1)).isEqualTo(1);
        assertThat(weights.select(4.09 / 5.1)).isEqualTo(1);
        assertThat(weights.select(4.11 / 5.1)).isEqualTo(2);
    }

    @Test
    void scoresStartAgainInEverySegment() {
        AdaptiveWeights weights = new AdaptiveWeights(2, 0.5);
        weights.record(0, 10);
        weights.endSegment();
        assertThat(weights.weight(0)).isCloseTo(0.5 + 5, within(1e-12));

        weights.endSegment();
        assertThat(weights.weight(0)).as("no use in the second segment").isCloseTo(5.5, within(1e-12));

        weights.record(0, 2);
        weights.record(0, 4);
        weights.endSegment();
        assertThat(weights.weight(0)).isCloseTo(0.5 * 5.5 + 0.5 * 3, within(1e-12));
    }

    @Test
    void reactionFactorZeroKeepsTheWeightsAndOneReplacesThem() {
        AdaptiveWeights fixed = new AdaptiveWeights(2, 0);
        fixed.record(0, 33);
        fixed.endSegment();
        assertThat(fixed.weight(0)).isEqualTo(1.0);

        AdaptiveWeights replaced = new AdaptiveWeights(2, 1);
        replaced.record(0, 9);
        replaced.record(1, 0);
        replaced.endSegment();
        assertThat(replaced.weight(0)).isEqualTo(9.0);
        assertThat(replaced.weight(1)).isZero();
        assertThat(replaced.select(0.99)).as("a zero weight is never picked").isZero();
    }

    @Test
    void aDrawOnACumulativeWeightPicksTheNextOperator() {
        // "the first operator whose cumulative weight exceeds u * total": at u * total = 1 the first one (cumulative
        // weight 1) does not exceed it
        AdaptiveWeights weights = new AdaptiveWeights(2, 0.1);

        assertThat(weights.select(Math.nextDown(0.5))).isZero();
        assertThat(weights.select(0.5)).isEqualTo(1);
    }

    @Test
    void allWeightsZeroFallBackToAUniformPick() {
        AdaptiveWeights weights = new AdaptiveWeights(4, 1);
        for (int i = 0; i < 4; i++) {
            weights.record(i, 0);
        }
        weights.endSegment();

        assertThat(weights.select(0.0)).isZero();
        assertThat(weights.select(0.5)).isEqualTo(2);
        assertThat(weights.select(Math.nextDown(1.0))).isEqualTo(3);
    }

    @Test
    void theWheelPicksInProportionToTheWeights() {
        AdaptiveWeights weights = new AdaptiveWeights(2, 1);
        weights.record(0, 3);
        weights.record(1, 1);
        weights.endSegment();
        Random random = new Random(7);
        int first = 0;
        for (int i = 0; i < 20_000; i++) {
            first += weights.select(random) == 0 ? 1 : 0;
        }
        assertThat(first / 20_000.0).isCloseTo(0.75, within(0.01));
    }

    // ---------------------------------------------------------------- acceptance

    @Test
    void theStartTemperatureAcceptsTheControlFractionWorseWithProbabilityOneHalf() {
        double temperature = AbstractAlnsAlgorithm.startTemperature(1000, 0.05);

        assertThat(temperature).isCloseTo(50 / Math.log(2), within(1e-9));
        // exp(-50 / T) = 0.5: accepted exactly when u <= 0.5
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1050, 1000, temperature, 0.49))
                .isTrue();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1050, 1000, temperature, 0.51))
                .isFalse();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1049, 1000, temperature, 0.5))
                .isTrue();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1051, 1000, temperature, 0.5))
                .isFalse();
        assertThat(AbstractAlnsAlgorithm.startTemperature(0, 0.05)).isZero();
        assertThat(AbstractAlnsAlgorithm.startTemperature(-10, 0.05)).isZero();
    }

    @Test
    void annealingAcceptsAWorseCandidateWithTheBoltzmannProbability() {
        double temperature = 100;
        Random random = new Random(3);
        int accepted = 0;
        for (int i = 0; i < 50_000; i++) {
            accepted += AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1200, 1000, temperature,
                    1 - random.nextDouble()) ? 1 : 0;
        }
        assertThat(accepted / 50_000.0).isCloseTo(Math.exp(-2), within(0.01));
    }

    @Test
    void annealingAlwaysAcceptsNoWorseCandidatesAndColdNeverWorse() {
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 999, 1000, 0, 1)).isTrue();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1000, 1000, 0, 1)).isTrue();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1001, 1000, 0, 1e-300))
                .isFalse();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, 1001, 1000, 1e9, 1.0))
                .as("u = 1 accepts nothing worse").isFalse();
        assertThatThrownBy(() -> AbstractAlnsAlgorithm.accepts(AlnsAcceptance.SIMULATED_ANNEALING, Long.MAX_VALUE,
                -2, 1, 0.5)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void improvementOnlyAcceptsStrictlyCheaperCandidates() {
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.IMPROVEMENT, 999, 1000, 1e9, 1e-9)).isTrue();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.IMPROVEMENT, 1000, 1000, 1e9, 1e-9)).isFalse();
        assertThat(AbstractAlnsAlgorithm.accepts(AlnsAcceptance.IMPROVEMENT, 1001, 1000, 1e9, 1e-9)).isFalse();
    }

    // ---------------------------------------------------------------- biased pick

    @Test
    void theRankedPickIsFloorOfYToThePTimesTheSize() {
        assertThat(AbstractAlnsAlgorithm.rankedPick(10, 3, 0)).isZero();
        assertThat(AbstractAlnsAlgorithm.rankedPick(10, 3, 0.5)).isEqualTo(1);
        assertThat(AbstractAlnsAlgorithm.rankedPick(10, 1, 0.55)).isEqualTo(5);
        assertThat(AbstractAlnsAlgorithm.rankedPick(10, 1, Math.nextDown(1.0))).isEqualTo(9);
        assertThat(AbstractAlnsAlgorithm.rankedPick(1, 6, 0.99)).isZero();
        assertThat(AbstractAlnsAlgorithm.rankedPick(7, 1e6, 0.999)).as("a huge exponent is greedy").isZero();
    }

}
