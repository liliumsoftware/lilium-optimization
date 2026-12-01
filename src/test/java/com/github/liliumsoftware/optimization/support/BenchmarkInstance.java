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

import com.github.liliumsoftware.optimization.assignment.TrackableAssignment;
import com.github.liliumsoftware.optimization.feasibility.FeasibilityChecker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * One generated evaluation instance ({@link InstanceFamilies}): a depot that is both the origin and the return
 * destination of every route, the customers, the fleet and the definition of cost and capacity. It is the single
 * source of truth for the evaluation's independent checks: {@link #cost(List)} sums the instance's own edge costs
 * (its {@link EdgeCostModel}, or the Manhattan distance of {@link PlanInvariants#edgeCost} when it has none), never
 * the library's matrix, and {@link SolutionValidator} judges capacity by {@link #load}.
 *
 * @param family         the family label, e.g. {@code uniform}
 * @param seed           the seed it was generated from
 * @param origin         the depot every route starts at
 * @param destination    the depot every route returns to (same position as {@code origin})
 * @param customers      the customers, codes {@code C0 … C(n-1)}
 * @param fleet          the vehicles, one unit each, distinct codes {@code T0 …}
 * @param edgeCosts      the edge cost model; {@code null} for the Manhattan distance of the coordinates
 * @param demandCapacity {@code true} when capacities are in demand units ({@link DemandAssignment}); {@code false}
 *                       when they count customers ({@link TestAssignment})
 */
public record BenchmarkInstance(String family, long seed, TestNode origin, TestNode destination,
                                List<TestNode> customers, List<TestTrackable> fleet, EdgeCostModel edgeCosts,
                                boolean demandCapacity) {

    /**
     * A readable identifier, e.g. {@code uniform(seed=1, n=100)}.
     *
     * @return the name
     */
    public String name() {
        return family + "(seed=" + seed + ", n=" + customers.size() + ")";
    }

    /**
     * Every node the cost matrix must know: origin, customers, destination.
     *
     * @return the nodes in that order
     */
    public List<TestNode> allNodes() {
        List<TestNode> nodes = new ArrayList<>(customers.size() + 2);
        nodes.add(origin);
        nodes.addAll(customers);
        nodes.add(destination);
        return nodes;
    }

    /**
     * A fresh cost calculation over this instance's edge costs, initialized with {@link #allNodes()}.
     *
     * @return the calculation; the edge-additive capability is not declared
     */
    public MatrixCostCalculation calculation() {
        MatrixCostCalculation calculation = new MatrixCostCalculation(edgeCosts);
        calculation.initializeCostMatrix(allNodes());
        return calculation;
    }

    /**
     * A fresh resource assignment with this instance's capacity rule and the default preference (smallest fitting
     * unit first).
     *
     * @param augmentingPaths whether refused assignments are completed by augmenting paths
     * @return the assignment
     */
    public TrackableAssignment<TestPlan, TestTrackable> assignment(boolean augmentingPaths) {
        if (demandCapacity) {
            DemandAssignment assignment = new DemandAssignment(fleet);
            return augmentingPaths ? assignment.withAugmentingPaths() : assignment;
        }
        TestAssignment assignment = new TestAssignment(fleet);
        return augmentingPaths ? assignment.withAugmentingPaths() : assignment;
    }

    /**
     * A route-level necessary condition of feasibility for operators that change routes without assigning resources
     * (insertion repairs): the load of a route may not exceed the largest vehicle.
     *
     * @return the checker
     */
    public FeasibilityChecker<TestPlan> largestVehicleChecker() {
        return demandCapacity ? new DemandFeasibilityChecker(maxCapacity())
                : new MaxCustomersFeasibilityChecker(maxCapacity());
    }

    /**
     * The load a customer puts on a vehicle: its demand, or {@code 1} when capacities count customers.
     *
     * @param customer the customer
     * @return the load
     */
    public int load(TestNode customer) {
        return demandCapacity ? customer.getDemand() : 1;
    }

    /**
     * The summed load of the customers among {@code nodes} (depots carry none).
     *
     * @param nodes the stops of a route
     * @return the load
     */
    public long load(List<TestNode> nodes) {
        long load = 0;
        for (TestNode node : nodes) {
            if (node.getType() == TestNode.Type.CUSTOMER) {
                load += load(node);
            }
        }
        return load;
    }

    /**
     * The summed load of every customer.
     *
     * @return the total load
     */
    public long totalLoad() {
        return load(customers);
    }

    /**
     * The summed capacity of the fleet.
     *
     * @return the total capacity
     */
    public long totalCapacity() {
        return fleet.stream().mapToLong(TestTrackable::getCapacity).sum();
    }

    /**
     * The capacity of the largest vehicle.
     *
     * @return the capacity
     */
    public int maxCapacity() {
        return fleet.stream().mapToInt(TestTrackable::getCapacity).max().orElse(0);
    }

    /**
     * The instance's own cost of the directed edge {@code from -> to}.
     *
     * @param from the tail
     * @param to   the head
     * @return the cost
     */
    public long edgeCost(TestNode from, TestNode to) {
        return edgeCosts == null ? PlanInvariants.edgeCost(from, to) : edgeCosts.cost(from, to);
    }

    /**
     * The instance's own cost of driving {@code nodes} in order.
     *
     * @param nodes the stops
     * @return the summed edge costs
     */
    public long cost(List<TestNode> nodes) {
        long cost = 0;
        for (int i = 0; i + 1 < nodes.size(); i++) {
            cost += edgeCost(nodes.get(i), nodes.get(i + 1));
        }
        return cost;
    }

    /**
     * The instance's own total cost of a solution.
     *
     * @param plans the routes
     * @return the summed route costs
     */
    public long totalCost(Collection<TestPlan> plans) {
        long cost = 0;
        for (TestPlan plan : plans) {
            cost += cost(plan.getNodes());
        }
        return cost;
    }

    /**
     * A route {@code origin, customers…, destination} carrying this instance's edge cost model.
     *
     * @param code          the plan code
     * @param planCustomers the customers in route order
     * @return the plan, without a resource
     */
    public TestPlan plan(String code, List<TestNode> planCustomers) {
        List<TestNode> nodes = new ArrayList<>(planCustomers.size() + 2);
        nodes.add(origin);
        nodes.addAll(planCustomers);
        nodes.add(destination);
        TestPlan plan = new TestPlan(code, nodes);
        plan.setEdgeCosts(edgeCosts);
        return plan;
    }

}
