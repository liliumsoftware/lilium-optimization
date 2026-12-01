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

package com.github.liliumsoftware.optimization.benchmark;

import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestTrackable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Seeded benchmark instances: a depot in the middle of a square, closed tours (every route returns to the depot) and a
 * homogeneous fleet whose capacity is a number of customers. The seed fully determines an instance, so the baseline
 * and the improved code are always measured on identical data.
 */
public final class BenchmarkProblems {

    /**
     * Side of the square the customers are drawn from; Manhattan costs therefore stay far inside the {@code int} range.
     */
    public static final int SPAN = 10_000;

    private BenchmarkProblems() {
    }

    /**
     * Customers drawn uniformly from the square.
     *
     * @param seed          the random seed
     * @param customerCount the number of customers
     * @param capacity      the customers one vehicle can serve
     * @param spareVehicles vehicles beyond the {@code ceil(customerCount / capacity)} a perfect packing needs
     * @return the instance
     */
    public static Problems.Problem uniform(long seed, int customerCount, int capacity, int spareVehicles) {
        Random random = new Random(seed);
        List<TestNode> customers = new ArrayList<>(customerCount);
        for (int i = 0; i < customerCount; i++) {
            customers.add(TestNode.customer("C" + i, random.nextInt(SPAN) - SPAN / 2, random.nextInt(SPAN) - SPAN / 2,
                    1));
        }
        return problem("uniform", seed, customers, capacity, spareVehicles);
    }

    /**
     * Customers drawn around {@code clusterCount} uniformly placed centres (a tenth of the square wide each), the
     * shape of real delivery data.
     *
     * @param seed          the random seed
     * @param customerCount the number of customers
     * @param clusterCount  the number of cluster centres
     * @param capacity      the customers one vehicle can serve
     * @param spareVehicles vehicles beyond the {@code ceil(customerCount / capacity)} a perfect packing needs
     * @return the instance
     */
    public static Problems.Problem clustered(long seed, int customerCount, int clusterCount, int capacity,
            int spareVehicles) {
        Random random = new Random(seed);
        int[][] centres = new int[clusterCount][2];
        for (int[] centre : centres) {
            centre[0] = random.nextInt(SPAN) - SPAN / 2;
            centre[1] = random.nextInt(SPAN) - SPAN / 2;
        }
        int spread = SPAN / 10;
        List<TestNode> customers = new ArrayList<>(customerCount);
        for (int i = 0; i < customerCount; i++) {
            int[] centre = centres[random.nextInt(clusterCount)];
            customers.add(TestNode.customer("C" + i, centre[0] + random.nextInt(spread) - spread / 2,
                    centre[1] + random.nextInt(spread) - spread / 2, 1));
        }
        return problem("clustered", seed, customers, capacity, spareVehicles);
    }

    private static Problems.Problem problem(String kind, long seed, List<TestNode> customers, int capacity,
            int spareVehicles) {
        int vehicles = (customers.size() + capacity - 1) / capacity + spareVehicles;
        List<TestTrackable> fleet = new ArrayList<>(vehicles);
        for (int i = 0; i < vehicles; i++) {
            fleet.add(new TestTrackable("T" + i, capacity));
        }
        return new Problems.Problem(kind + "(seed=" + seed + ", n=" + customers.size() + ")",
                TestNode.origin("O", 0, 0), TestNode.destination("D", 0, 0),
                Collections.unmodifiableList(customers), fleet);
    }

}
