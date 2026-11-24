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

package com.github.liliumsoftware.optimization.feasibility;

import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A route rule the resource assignment of the fixtures ({@code TestAssignment}: customer count against seats) does not
 * capture, written the way a consumer writes a {@link FeasibilityChecker}: a maximum route length (the independent
 * Manhattan length of {@link PlanInvariants#referenceCost(TestPlan)}, never the library's cost), a maximum and a
 * minimum load (summed {@link TestNode#getDemand() demand}) and optional precedence pairs (when both stops of a pair
 * are on the route, the first comes first, as a pickup before its delivery). The same predicate is the oracle the
 * tests judge the results with: it reads only coordinates, demands and stop order. Counts how often it is asked, so a
 * test can relate gate calls to the search; thread-safe, because Clarke-Wright asks from the λ/β workers.
 */
final class RouteRule implements FeasibilityChecker<TestPlan> {

    private static final FeasibilityResult VIOLATED = new FeasibilityResult() {
        @Override
        public String getCause() {
            return "route.rule.violated";
        }

        @Override
        public Object[] getParams() {
            return new Object[0];
        }
    };

    private final long maxLength;
    private final long maxDemand;
    private final long minDemand;
    private final List<String[]> precedence = new ArrayList<>();
    private final AtomicLong asked = new AtomicLong();

    RouteRule(long maxLength, long maxDemand, long minDemand) {
        this.maxLength = maxLength;
        this.maxDemand = maxDemand;
        this.minDemand = minDemand;
    }

    static long demand(TestPlan plan) {
        return plan.getCustomers().stream().mapToLong(TestNode::getDemand).sum();
    }

    /**
     * The same length and load limits without the load floor (and without precedences): for a seed holding a single
     * customer, or routes that gave customers away before the operation runs.
     */
    RouteRule withoutFloor() {
        return new RouteRule(maxLength, maxDemand, 0);
    }

    /**
     * The same rule with a different maximum length (and without precedences).
     */
    RouteRule withMaxLength(long newMaxLength) {
        return new RouteRule(newMaxLength, maxDemand, minDemand);
    }

    /**
     * The same rule with a different maximum load (and without precedences).
     */
    RouteRule withMaxDemand(long newMaxDemand) {
        return new RouteRule(maxLength, newMaxDemand, minDemand);
    }

    /**
     * Adds the precedence "{@code first} before {@code second} whenever both are on the route".
     */
    RouteRule withPrecedence(String first, String second) {
        precedence.add(new String[] {first, second});
        return this;
    }

    /**
     * The oracle: whether {@code plan} breaks the rule, from coordinates, demands and stop order alone.
     */
    boolean violates(TestPlan plan) {
        long demand = demand(plan);
        if (PlanInvariants.referenceCost(plan) > maxLength || demand > maxDemand || demand < minDemand) {
            return true;
        }
        List<String> codes = plan.getNodes().stream().map(TestNode::getCode).toList();
        for (String[] pair : precedence) {
            int first = codes.indexOf(pair[0]);
            int second = codes.indexOf(pair[1]);
            if (first >= 0 && second >= 0 && first > second) {
                return true;
            }
        }
        return false;
    }

    long violations(List<TestPlan> plans) {
        return plans.stream().filter(this::violates).count();
    }

    long asked() {
        return asked.get();
    }

    long maxLength() {
        return maxLength;
    }

    long maxDemand() {
        return maxDemand;
    }

    long minDemand() {
        return minDemand;
    }

    @Override
    public FeasibilityResult getResult(TestPlan plan) {
        asked.incrementAndGet();
        return violates(plan) ? VIOLATED : FeasibilityResult.FEASIBLE;
    }

    @Override
    public String getMessage(String key, Object... params) {
        return key;
    }

    @Override
    public String toString() {
        return "RouteRule[length<=" + maxLength + ", " + minDemand + "<=demand<=" + maxDemand + ", precedence="
                + precedence.size() + "]";
    }

}
