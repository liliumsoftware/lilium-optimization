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

import com.github.liliumsoftware.optimization.domain.Planable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * A {@link Planable} whose {@link #getCost()} is a <em>cached field</em>, the pattern a consumer with persistent
 * entities uses: the cost is whatever was last stored by {@link #setCost(long)} and says nothing about the current
 * stops until the cost calculation refreshes it ({@link ExplicitMatrixCostCalculation#calculateCost(CachedCostPlan)}
 * does). A new plan costs {@code 0}, {@link #withNodes(List)} keeps the (now stale) cost of its source and
 * {@link #copy()} copies it, exactly like copying an entity.
 *
 * <p>This is the counterpart of {@link TestPlan}, whose cost is derived from its stops on every read and can
 * therefore never be stale: an algorithm that compares {@code getCost()} without re-costing the plan first passes
 * every {@code TestPlan} test and is only caught here. It is also the reference example for consumers that cache the
 * cost.
 *
 * <p>Equality is by code, zone, stops and resource; the cached cost is derived data and not part of it.
 */
public final class CachedCostPlan implements Planable<CachedCostPlan, TestNode, TestTrackable> {

    private final String code;
    private final List<TestNode> nodes;
    private final String zone;
    private TestTrackable trackable;
    private long cost;

    public CachedCostPlan(String code, List<TestNode> nodes) {
        this(code, nodes, "NoZone");
    }

    public CachedCostPlan(String code, List<TestNode> nodes, String zone) {
        this.code = code;
        this.nodes = new ArrayList<>(nodes);
        this.zone = zone;
    }

    public static CachedCostPlan of(String code, TestNode... nodes) {
        return new CachedCostPlan(code, Arrays.asList(nodes));
    }

    /**
     * A plan with the same code, zone, resource and <em>cached cost</em> but other stops: what the local-search hooks
     * return. The cost is deliberately not recomputed; the library must re-cost the plan before reading it.
     */
    public CachedCostPlan withNodes(List<TestNode> newNodes) {
        CachedCostPlan plan = new CachedCostPlan(code, newNodes, zone);
        plan.trackable = trackable == null ? null : trackable.copy();
        plan.cost = cost;
        return plan;
    }

    @Override
    public String getCode() {
        return code;
    }

    @Override
    public List<TestNode> getNodes() {
        return nodes;
    }

    @Override
    public TestTrackable getTrackable() {
        return trackable;
    }

    public void setTrackable(TestTrackable trackable) {
        this.trackable = trackable;
    }

    /**
     * The cost stored last, whatever the stops are now.
     */
    @Override
    public long getCost() {
        return cost;
    }

    public void setCost(long cost) {
        this.cost = cost;
    }

    @Override
    public String getZone() {
        return zone;
    }

    @Override
    public CachedCostPlan copy() {
        List<TestNode> copiedNodes = new ArrayList<>(nodes.size());
        for (TestNode node : nodes) {
            copiedNodes.add(node.copy());
        }
        return withNodes(copiedNodes);
    }

    /**
     * The codes of the stops in route order, for readable assertions.
     */
    public List<String> route() {
        return nodes.stream().map(TestNode::getCode).toList();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CachedCostPlan p)) {
            return false;
        }
        return Objects.equals(code, p.code) && Objects.equals(zone, p.zone) && Objects.equals(nodes, p.nodes)
                && Objects.equals(trackable, p.trackable);
    }

    @Override
    public int hashCode() {
        return Objects.hash(code, zone, nodes, trackable);
    }

    @Override
    public String toString() {
        return code + route() + "=" + cost;
    }

}
