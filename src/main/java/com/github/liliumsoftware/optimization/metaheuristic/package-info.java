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

/**
 * Metaheuristic improvement: searches that may accept worse intermediate solutions to escape the local optima of the
 * descent algorithms in {@link com.github.liliumsoftware.optimization.optimization}.
 *
 * <ul>
 *   <li>{@link AbstractAlnsAlgorithm}: adaptive large neighbourhood search (Ropke and Pisinger 2006) with
 *       simulated-annealing or improvement-only acceptance. Built-in destroy operators ({@link AlnsDestroyOperator});
 *       the repair operators are the consumer's
 *       {@link com.github.liliumsoftware.optimization.insertion.AbstractInsertionAlgorithm}s (for example cheapest and
 *       regret insertion), chosen adaptively.</li>
 *   <li>{@link AlnsParameters}: the immutable, validated run configuration, including the seed.</li>
 * </ul>
 * The search takes a complete plan set (for example from Clarke-Wright and the descent algorithms) and returns the best
 * plan set it found: never more expensive than the input, serving the same customers, every candidate assignable by the
 * {@link com.github.liliumsoftware.optimization.assignment.TrackableAssignment} and every changed route accepted by the
 * repair's feasibility checker and the {@code isRouteFeasible} gate. It is deterministic for a given seed and input,
 * honours {@code cancel()} (abort) and {@code interrupt()} (returns the best plan set so far), and, like the other
 * inter-plan algorithms, mutates the list passed to {@code apply(List)} by replacing its elements, never the caller's
 * plan objects.
 *
 * @since 3.2.0
 */
package com.github.liliumsoftware.optimization.metaheuristic;
