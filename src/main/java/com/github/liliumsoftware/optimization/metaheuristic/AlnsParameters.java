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
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;

/**
 * The immutable configuration of an {@link AbstractAlnsAlgorithm} run: termination, destruction size, operators,
 * adaptive weights and acceptance. Every component is validated by the constructor; {@link #defaults()} gives the
 * values of Ropke and Pisinger (2006) scaled to this library's cost per iteration, and the {@code with…} methods return
 * modified copies.
 *
 * <p><strong>Removal count.</strong> With {@code n} removable customers, an iteration removes {@code q} customers drawn
 * uniformly from {@code [lower, upper]}, where {@code upper = min(n, max(1, min(floor(maxRemovalFraction * n),
 * maxRemovalCount)))} and {@code lower = min(upper, max(1, ceil(minRemovalFraction * n)))}. Route removal may remove
 * more (see {@link AlnsDestroyOperator#ROUTE}).
 *
 * <p><strong>Adaptive weights.</strong> Every destroy operator and every repair operator has a weight, initially
 * {@code 1}; each iteration picks one of each by roulette wheel (probability proportional to the weight). The pair
 * earns {@link #newBestScore()} when the candidate is a new best solution, otherwise {@link #betterScore()} when it is
 * accepted and cheaper than the current solution, otherwise {@link #acceptedScore()} when it is accepted, otherwise
 * nothing. After every {@link #segmentLength()} iterations each operator used in the segment gets the weight
 * {@code (1 - r) * w + r * score / uses}, {@code r} being the {@link #reactionFactor()}; an unused operator keeps its
 * weight. Destroy and repair weights are independent.
 *
 * @param seed                             the seed of the run's random generator; the same seed and input give the
 *                                         same result
 * @param iterations                       the maximum number of destroy-and-repair iterations; {@code 0} returns the
 *                                         input unchanged
 * @param maxIterationsWithoutImprovement  the run stops after this many consecutive iterations that found no new best
 *                                         solution; {@link Integer#MAX_VALUE} for no such limit
 * @param minRemovalFraction               the lower bound of the removal count as a fraction of the removable
 *                                         customers, in {@code [0, maxRemovalFraction]}
 * @param maxRemovalFraction               the upper bound of the removal count as a fraction of the removable
 *                                         customers, in {@code [minRemovalFraction, 1]}
 * @param maxRemovalCount                  an absolute upper bound of the removal count, at least {@code 1}; it bounds
 *                                         the repair work per iteration on large instances (the library's insertion
 *                                         copies and re-costs a route per probed slot, so a regret repair of
 *                                         {@code q} customers costs about {@code q²/2} cheapest insertions)
 * @param destroyOperators                 the destroy operators to choose from: not empty, without duplicates; the
 *                                         list is copied
 * @param worstRemovalRandomness           the exponent {@code p} of {@link AlnsDestroyOperator#WORST}, at least
 *                                         {@code 1}; larger is greedier
 * @param relatedRemovalRandomness         the exponent {@code p} of {@link AlnsDestroyOperator#RELATED}, at least
 *                                         {@code 1}; larger is greedier
 * @param segmentLength                    the number of iterations between two weight updates, at least {@code 1}
 * @param reactionFactor                   how far a weight update moves towards the segment's mean score, in
 *                                         {@code [0, 1]}; {@code 0} keeps the weights fixed
 * @param newBestScore                     the score σ1 for a new best solution; finite, not negative
 * @param betterScore                      the score σ2 for an accepted candidate cheaper than the current solution;
 *                                         finite, not negative
 * @param acceptedScore                    the score σ3 for any other accepted candidate; finite, not negative
 * @param acceptance                       the acceptance criterion
 * @param startTemperatureControl          the fraction {@code w}: a candidate {@code w * cost(input)} more expensive
 *                                         than the current solution is accepted with probability one half at the start
 *                                         temperature; finite, not negative ({@code 0} starts cold); simulated
 *                                         annealing only
 * @param coolingRate                      the factor the temperature is multiplied by after every iteration, in
 *                                         {@code (0, 1]}; simulated annealing only
 * @since 3.2.0
 */
public record AlnsParameters(long seed, int iterations, int maxIterationsWithoutImprovement,
                             double minRemovalFraction, double maxRemovalFraction, int maxRemovalCount,
                             List<AlnsDestroyOperator> destroyOperators, double worstRemovalRandomness,
                             double relatedRemovalRandomness, int segmentLength, double reactionFactor,
                             double newBestScore, double betterScore, double acceptedScore,
                             AlnsAcceptance acceptance, double startTemperatureControl, double coolingRate) {

    /**
     * Validates every component and copies the operator list.
     *
     * @throws IllegalArgumentException if a component is out of the range documented on the class
     * @throws NullPointerException     if {@code destroyOperators}, one of its elements or {@code acceptance} is
     *                                  {@code null}
     */
    public AlnsParameters {
        require(iterations >= 0, "iterations must not be negative: " + iterations);
        require(maxIterationsWithoutImprovement >= 1,
                "maxIterationsWithoutImprovement must be at least 1: " + maxIterationsWithoutImprovement);
        require(minRemovalFraction >= 0 && minRemovalFraction <= maxRemovalFraction && maxRemovalFraction <= 1,
                "removal fractions must satisfy 0 <= min <= max <= 1: " + minRemovalFraction + ", "
                        + maxRemovalFraction);
        require(maxRemovalCount >= 1, "maxRemovalCount must be at least 1: " + maxRemovalCount);
        destroyOperators = List.copyOf(destroyOperators);
        require(!destroyOperators.isEmpty(), "destroyOperators must not be empty");
        require(EnumSet.copyOf(destroyOperators).size() == destroyOperators.size(),
                "destroyOperators must not contain duplicates: " + destroyOperators);
        require(worstRemovalRandomness >= 1 && Double.isFinite(worstRemovalRandomness),
                "worstRemovalRandomness must be finite and at least 1: " + worstRemovalRandomness);
        require(relatedRemovalRandomness >= 1 && Double.isFinite(relatedRemovalRandomness),
                "relatedRemovalRandomness must be finite and at least 1: " + relatedRemovalRandomness);
        require(segmentLength >= 1, "segmentLength must be at least 1: " + segmentLength);
        require(reactionFactor >= 0 && reactionFactor <= 1, "reactionFactor must be in [0, 1]: " + reactionFactor);
        requireScore(newBestScore, "newBestScore");
        requireScore(betterScore, "betterScore");
        requireScore(acceptedScore, "acceptedScore");
        Objects.requireNonNull(acceptance, "acceptance");
        require(startTemperatureControl >= 0 && Double.isFinite(startTemperatureControl),
                "startTemperatureControl must be finite and not negative: " + startTemperatureControl);
        require(coolingRate > 0 && coolingRate <= 1, "coolingRate must be in (0, 1]: " + coolingRate);
    }

    /**
     * The default configuration: seed {@code 0}; 1 000 iterations without a limit on iterations without improvement;
     * between 5 % and 40 % of the customers removed per iteration, at most 15; all four destroy operators; randomness
     * 3 (worst) and 6 (related); weights updated every 100 iterations with reaction factor 0.1 and scores 33, 9 and
     * 13 (all as Ropke and Pisinger); simulated annealing starting where a candidate 0.2 % more expensive than the
     * input is accepted with probability one half, cooled by 0.99375 per iteration, which ends 1 000 iterations at
     * about 0.2 % of the start temperature (the end point of Ropke and Pisinger's schedule). Ropke and Pisinger start
     * at 5 % for 25 000 iterations; with the 1 000 to 5 000 iterations this library's copy-and-recost repair affords,
     * and at most 15 customers removed, 5 % was measured to be too hot (the search had not come back below its input
     * after 1 000 iterations on 200 customers), and 0.2 % gave lower costs than 1 % and 5 % on most measured instances.
     * Call {@link #geometricCoolingRate(double, int)} when changing the number of iterations.
     *
     * @return the default parameters
     */
    public static AlnsParameters defaults() {
        return new AlnsParameters(0L, 1000, Integer.MAX_VALUE, 0.05, 0.4, 15,
                List.of(AlnsDestroyOperator.values()), 3, 6, 100, 0.1, 33, 9, 13,
                AlnsAcceptance.SIMULATED_ANNEALING, 0.002, 0.99375);
    }

    /**
     * The geometric cooling rate that takes the temperature to {@code endFraction} of its start value in
     * {@code iterations} iterations: {@code endFraction^(1 / iterations)}.
     *
     * @param endFraction the temperature after {@code iterations} iterations relative to the start temperature, in
     *                    {@code (0, 1]}
     * @param iterations  the number of iterations, at least {@code 1}
     * @return the cooling rate, in {@code (0, 1]}
     * @throws IllegalArgumentException if an argument is out of range
     */
    public static double geometricCoolingRate(double endFraction, int iterations) {
        require(endFraction > 0 && endFraction <= 1, "endFraction must be in (0, 1]: " + endFraction);
        require(iterations >= 1, "iterations must be at least 1: " + iterations);
        return Math.pow(endFraction, 1.0 / iterations);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireScore(double score, String name) {
        require(score >= 0 && Double.isFinite(score), name + " must be finite and not negative: " + score);
    }

    /**
     * A copy with another seed.
     *
     * @param newSeed the seed
     * @return the modified copy
     */
    public AlnsParameters withSeed(long newSeed) {
        return new AlnsParameters(newSeed, iterations, maxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, destroyOperators, worstRemovalRandomness,
                relatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with other termination limits. The cooling rate is not adapted; see
     * {@link #geometricCoolingRate(double, int)}.
     *
     * @param newIterations                      the maximum number of iterations
     * @param newMaxIterationsWithoutImprovement the maximum number of consecutive iterations without a new best
     *                                           solution
     * @return the modified copy
     * @throws IllegalArgumentException if a value is out of range
     */
    public AlnsParameters withIterations(int newIterations, int newMaxIterationsWithoutImprovement) {
        return new AlnsParameters(seed, newIterations, newMaxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, destroyOperators, worstRemovalRandomness,
                relatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with other removal-count bounds.
     *
     * @param newMinRemovalFraction the lower bound as a fraction of the removable customers
     * @param newMaxRemovalFraction the upper bound as a fraction of the removable customers
     * @param newMaxRemovalCount    the absolute upper bound
     * @return the modified copy
     * @throws IllegalArgumentException if a value is out of range
     */
    public AlnsParameters withRemoval(double newMinRemovalFraction, double newMaxRemovalFraction,
            int newMaxRemovalCount) {
        return new AlnsParameters(seed, iterations, maxIterationsWithoutImprovement, newMinRemovalFraction,
                newMaxRemovalFraction, newMaxRemovalCount, destroyOperators, worstRemovalRandomness,
                relatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with other destroy operators, in the given order (the order of the roulette wheel).
     *
     * @param newDestroyOperators the operators; not empty, without duplicates
     * @return the modified copy
     * @throws IllegalArgumentException if the operators are empty or contain a duplicate
     * @throws NullPointerException     if an operator is {@code null}
     */
    public AlnsParameters withDestroyOperators(AlnsDestroyOperator... newDestroyOperators) {
        return new AlnsParameters(seed, iterations, maxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, Arrays.asList(newDestroyOperators), worstRemovalRandomness,
                relatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with other randomness exponents of the worst and related removal.
     *
     * @param newWorstRemovalRandomness   the exponent of {@link AlnsDestroyOperator#WORST}
     * @param newRelatedRemovalRandomness the exponent of {@link AlnsDestroyOperator#RELATED}
     * @return the modified copy
     * @throws IllegalArgumentException if a value is out of range
     */
    public AlnsParameters withRandomness(double newWorstRemovalRandomness, double newRelatedRemovalRandomness) {
        return new AlnsParameters(seed, iterations, maxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, destroyOperators, newWorstRemovalRandomness,
                newRelatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with another weight adaptation.
     *
     * @param newSegmentLength  the iterations between two weight updates
     * @param newReactionFactor the reaction factor
     * @param newNewBestScore   the score σ1 for a new best solution
     * @param newBetterScore    the score σ2 for an accepted candidate cheaper than the current solution
     * @param newAcceptedScore  the score σ3 for any other accepted candidate
     * @return the modified copy
     * @throws IllegalArgumentException if a value is out of range
     */
    public AlnsParameters withAdaptation(int newSegmentLength, double newReactionFactor, double newNewBestScore,
            double newBetterScore, double newAcceptedScore) {
        return new AlnsParameters(seed, iterations, maxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, destroyOperators, worstRemovalRandomness,
                relatedRemovalRandomness, newSegmentLength, newReactionFactor, newNewBestScore, newBetterScore,
                newAcceptedScore, acceptance, startTemperatureControl, coolingRate);
    }

    /**
     * A copy with another acceptance criterion and temperature control.
     *
     * @param newAcceptance              the acceptance criterion
     * @param newStartTemperatureControl the fraction that fixes the start temperature
     * @param newCoolingRate             the cooling rate per iteration
     * @return the modified copy
     * @throws IllegalArgumentException if a value is out of range
     * @throws NullPointerException     if {@code newAcceptance} is {@code null}
     */
    public AlnsParameters withAcceptance(AlnsAcceptance newAcceptance, double newStartTemperatureControl,
            double newCoolingRate) {
        return new AlnsParameters(seed, iterations, maxIterationsWithoutImprovement, minRemovalFraction,
                maxRemovalFraction, maxRemovalCount, destroyOperators, worstRemovalRandomness,
                relatedRemovalRandomness, segmentLength, reactionFactor, newBestScore, betterScore, acceptedScore,
                newAcceptance, newStartTemperatureControl, newCoolingRate);
    }

    /**
     * The bounds {@code [lower, upper]} of the removal count for {@code removable} removable customers, as described
     * on the class; both {@code 0} when there is nothing to remove.
     *
     * @param removable the number of removable customers, not negative
     * @return {@code {lower, upper}}
     */
    int[] removalBounds(int removable) {
        if (removable <= 0) {
            return new int[] {0, 0};
        }
        int upper = (int) Math.min(removable, Math.max(1, Math.min(Math.floor(maxRemovalFraction * removable),
                maxRemovalCount)));
        int lower = (int) Math.min(upper, Math.max(1, Math.ceil(minRemovalFraction * removable)));
        return new int[] {lower, upper};
    }

}
