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

import java.util.Arrays;
import java.util.random.RandomGenerator;

/**
 * The adaptive operator weights of Ropke and Pisinger (2006) for one family of operators (destroy or repair): roulette
 * wheel selection proportional to the weights, scores accumulated over a segment, and the update
 * {@code w = (1 - r) * w + r * score / uses} for every operator used in the segment. One instance belongs to one run.
 */
final class AdaptiveWeights {

    private final double[] weights;
    private final double[] scores;
    private final int[] uses;
    private final double reactionFactor;

    /**
     * Weights of {@code size} operators, all {@code 1}.
     *
     * @param size           the number of operators, at least {@code 1}
     * @param reactionFactor the reaction factor {@code r}, in {@code [0, 1]}
     */
    AdaptiveWeights(int size, double reactionFactor) {
        this.weights = new double[size];
        Arrays.fill(weights, 1.0);
        this.scores = new double[size];
        this.uses = new int[size];
        this.reactionFactor = reactionFactor;
    }

    /**
     * Picks an operator with probability proportional to its weight, from one draw of {@code random}: the first
     * operator whose cumulative weight exceeds {@code u * total}. Should every weight have decayed to {@code 0} (only
     * possible with a reaction factor of {@code 1} and zero scores), the draw picks uniformly.
     *
     * @param random the run's generator; exactly one {@code nextDouble()} is drawn
     * @return the index of the chosen operator
     */
    int select(RandomGenerator random) {
        return select(random.nextDouble());
    }

    /**
     * The roulette wheel for a given draw {@code u} in {@code [0, 1)}.
     *
     * @param u the uniform draw
     * @return the index of the chosen operator
     */
    int select(double u) {
        double total = 0;
        for (double weight : weights) {
            total += weight;
        }
        if (total <= 0) {
            return Math.min(weights.length - 1, (int) (u * weights.length));
        }
        double point = u * total;
        int last = 0;
        for (int i = 0; i < weights.length; i++) {
            if (weights[i] > 0) {
                last = i;
                point -= weights[i];
                if (point < 0) {
                    return i;
                }
            }
        }
        // rounding: u * total landed on the total itself
        return last;
    }

    /**
     * Records one use of operator {@code index} and the score it earned.
     *
     * @param index the operator
     * @param score the score, not negative
     */
    void record(int index, double score) {
        scores[index] += score;
        uses[index]++;
    }

    /**
     * Ends a segment: every operator used in it moves its weight towards its mean score; the scores and use counts
     * start again from zero.
     */
    void endSegment() {
        for (int i = 0; i < weights.length; i++) {
            if (uses[i] > 0) {
                weights[i] = (1 - reactionFactor) * weights[i] + reactionFactor * scores[i] / uses[i];
            }
        }
        Arrays.fill(scores, 0);
        Arrays.fill(uses, 0);
    }

    /**
     * The current weight of operator {@code index}.
     *
     * @param index the operator
     * @return its weight
     */
    double weight(int index) {
        return weights[index];
    }

}
