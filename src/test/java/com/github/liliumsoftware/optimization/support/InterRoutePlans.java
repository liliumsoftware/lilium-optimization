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

package com.github.liliumsoftware.optimization.support;

import com.github.liliumsoftware.optimization.calculation.PathCostCalculation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Seeded starting solutions and zone checks for the inter-route tests (exchange, relocate, destroy-repair, merge).
 * The improvement algorithms need a plan set to start from; building it with Clarke-Wright would make every such test
 * depend on the construction heuristic, so the customers are dealt out at random instead, which also leaves plenty of
 * improving moves to find.
 */
public final class InterRoutePlans {

    private InterRoutePlans() {
    }

    /**
     * The same instance with a return depot at the origin's position, so every plan built from it is a closed tour.
     */
    public static Problems.Problem closed(Problems.Problem problem) {
        return new Problems.Problem(problem.name() + "-closed", problem.origin(), TestNode.destination("D", 0, 0),
                problem.customers(), problem.trackables());
    }

    /**
     * Deals the customers of {@code problem} out to {@code planCount} plans at random, at most {@code capacity} per
     * plan, and assigns the fleet. Plans that received nothing are left out. The seed fully determines the result.
     *
     * @throws IllegalStateException if the fleet cannot serve the plans, which would make the instance useless
     */
    public static List<TestPlan> random(Problems.Problem problem, long seed, int planCount, int capacity,
            TestAssignment assignment) {
        List<TestNode> shuffled = new ArrayList<>(problem.customers());
        Collections.shuffle(shuffled, new Random(seed * 7919 + 13));
        List<List<TestNode>> buckets = new ArrayList<>();
        for (int i = 0; i < planCount; i++) {
            buckets.add(new ArrayList<>());
        }
        Random random = new Random(seed * 104729 + 7);
        for (TestNode customer : shuffled) {
            int bucket = random.nextInt(planCount);
            for (int tries = 0; buckets.get(bucket).size() >= capacity && tries < planCount; tries++) {
                bucket = (bucket + 1) % planCount;
            }
            buckets.get(bucket).add(customer);
        }
        List<TestPlan> plans = new ArrayList<>();
        for (List<TestNode> bucket : buckets) {
            if (!bucket.isEmpty()) {
                plans.add(problem.plan("P" + plans.size(), bucket));
            }
        }
        if (!assignment.assign(plans)) {
            throw new IllegalStateException("the fleet cannot serve the random plans of seed " + seed);
        }
        return plans;
    }

    /**
     * Every customer that sits in a plan whose zone does not list the customer's zone
     * ({@code isNeighbor(plan zone, customer zone)} is {@code false}), rendered as
     * {@code plan(zone) holds customer:zone}; empty when the plans respect the zone rule insertion applies.
     */
    public static List<String> zoneViolations(PathCostCalculation<TestPlan, TestNode, ?> calculation,
            List<TestPlan> plans) {
        List<String> violations = new ArrayList<>();
        for (TestPlan plan : plans) {
            for (TestNode customer : plan.getCustomers()) {
                if (!calculation.isNeighbor(plan.getZone(), customer.getZone())) {
                    violations.add(plan.getCode() + "(" + plan.getZone() + ") holds " + customer.getCode() + ":"
                            + customer.getZone());
                }
            }
        }
        return violations;
    }

}
