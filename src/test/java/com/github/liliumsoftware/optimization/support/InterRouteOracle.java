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

import com.github.liliumsoftware.optimization.domain.Nodeable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Brute-force enumeration of the inter-route neighbourhoods, independent of the algorithms under test: every move is
 * built here from plain lists and costed with {@link PlanInvariants#referenceCost}, never with the library's cost
 * matrix or its move code. Each method returns a description of the first improving move it finds, or {@code null}
 * when the plans are a local optimum of that neighbourhood.
 *
 * <p>"Assignable" is modelled for a homogeneous fleet under the capacity rule of {@link TestAssignment}: a plan set
 * can be resourced when no plan serves more than {@code seats} customers (the moves never add a plan, so the number of
 * units does not come into it).
 */
public final class InterRouteOracle {

    private InterRouteOracle() {
    }

    private static boolean allCustomers(List<TestNode> nodes) {
        return nodes.stream().allMatch(node -> node.getType() == Nodeable.Type.CUSTOMER);
    }

    private static int firstSlot(List<TestNode> nodes) {
        return !nodes.isEmpty() && nodes.getFirst().getType() == Nodeable.Type.ORIGIN ? 1 : 0;
    }

    private static int lastSlot(List<TestNode> nodes) {
        return !nodes.isEmpty() && nodes.getLast().getType() == Nodeable.Type.DESTINATION ? nodes.size() - 1
                : nodes.size();
    }

    private static List<TestNode> spliced(List<TestNode> nodes, int from, int to, List<TestNode> replacement) {
        List<TestNode> result = new ArrayList<>(nodes.subList(0, from));
        result.addAll(replacement);
        result.addAll(nodes.subList(to, nodes.size()));
        return result;
    }

    /**
     * Relocation: a run of up to {@code chain} consecutive customers leaves one plan and is placed, in its order, at
     * any slot of another plan (between the origin and the destination). A donor left without customers is dropped,
     * so its remaining depot-to-depot cost does not count.
     */
    public static String improvingRelocation(List<TestPlan> plans, int chain, int seats) {
        long total = PlanInvariants.referenceTotalCost(plans);
        for (TestPlan donor : plans) {
            for (TestPlan target : plans) {
                if (donor == target) {
                    continue;
                }
                List<TestNode> from = donor.getNodes();
                List<TestNode> into = target.getNodes();
                for (int start = 0; start < from.size(); start++) {
                    for (int end = start + 1; end <= Math.min(from.size(), start + chain); end++) {
                        List<TestNode> segment = from.subList(start, end);
                        if (!allCustomers(segment) || target.getCustomerCount() + segment.size() > seats) {
                            continue;
                        }
                        List<TestNode> rest = spliced(from, start, end, List.of());
                        long restCost = donor.getCustomerCount() == segment.size() ? 0
                                : PlanInvariants.referenceCost(rest);
                        for (int slot = firstSlot(into); slot <= lastSlot(into); slot++) {
                            long candidate = total - PlanInvariants.referenceCost(from)
                                    - PlanInvariants.referenceCost(into) + restCost
                                    + PlanInvariants.referenceCost(spliced(into, slot, slot, segment));
                            if (candidate < total) {
                                return "relocating " + segment + " of " + donor + " to slot " + slot + " of " + target
                                        + " lowers " + total + " to " + candidate;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Exchange: a run of customers of one plan and a run of another plan swap places, each keeping its order. Both
     * runs hold up to {@code chain} customers with {@code cross}; without it one of the two is a single customer.
     */
    public static String improvingExchange(List<TestPlan> plans, int chain, boolean cross, int seats) {
        long total = PlanInvariants.referenceTotalCost(plans);
        for (int first = 0; first < plans.size(); first++) {
            for (int second = first + 1; second < plans.size(); second++) {
                List<TestNode> a = plans.get(first).getNodes();
                List<TestNode> b = plans.get(second).getNodes();
                for (int startA = 0; startA < a.size(); startA++) {
                    for (int endA = startA + 1; endA <= Math.min(a.size(), startA + chain); endA++) {
                        for (int startB = 0; startB < b.size(); startB++) {
                            for (int endB = startB + 1; endB <= Math.min(b.size(), startB + chain); endB++) {
                                List<TestNode> runA = a.subList(startA, endA);
                                List<TestNode> runB = b.subList(startB, endB);
                                int shift = runB.size() - runA.size();
                                if (!allCustomers(runA) || !allCustomers(runB)
                                        || !cross && runA.size() > 1 && runB.size() > 1
                                        || plans.get(first).getCustomerCount() + shift > seats
                                        || plans.get(second).getCustomerCount() - shift > seats) {
                                    continue;
                                }
                                long candidate = total - PlanInvariants.referenceCost(a)
                                        - PlanInvariants.referenceCost(b)
                                        + PlanInvariants.referenceCost(spliced(a, startA, endA, runB))
                                        + PlanInvariants.referenceCost(spliced(b, startB, endB, runA));
                                if (candidate < total) {
                                    return "exchanging " + runA + " of " + plans.get(first) + " with " + runB + " of "
                                            + plans.get(second) + " lowers " + total + " to " + candidate;
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Merge: one plan absorbs another, its stops (without a destination) followed by the other's customers and
     * destination.
     */
    public static String improvingMerge(List<TestPlan> plans, int seats) {
        for (TestPlan absorber : plans) {
            for (TestPlan absorbed : plans) {
                if (absorber == absorbed || absorber.getCustomerCount() + absorbed.getCustomerCount() > seats) {
                    continue;
                }
                List<TestNode> merged = new ArrayList<>(absorber.getNodes().subList(0,
                        lastSlot(absorber.getNodes())));
                merged.addAll(absorbed.getNodes().subList(firstSlot(absorbed.getNodes()),
                        absorbed.getNodes().size()));
                long before = PlanInvariants.referenceCost(absorber) + PlanInvariants.referenceCost(absorbed);
                long after = PlanInvariants.referenceCost(merged);
                if (after < before) {
                    return absorber + " absorbing " + absorbed + " lowers " + before + " to " + after;
                }
            }
        }
        return null;
    }

    /**
     * Destroy and repair: a run of up to {@code chain} consecutive customers (at most all customers of its plan)
     * leaves its plan and is re-inserted into the other plans by {@code insertion}, the collaborator the algorithm
     * under test is given as well (and which has its own tests); the source plan is dropped when emptied.
     */
    public static String improvingDestroy(List<TestPlan> plans, int chain, int seats, TestInsertion insertion) {
        long total = PlanInvariants.referenceTotalCost(plans);
        for (int index = 0; index < plans.size(); index++) {
            List<TestNode> nodes = plans.get(index).getNodes();
            for (int start = 0; start < nodes.size(); start++) {
                for (int end = start + 1; end <= Math.min(nodes.size(), start + chain); end++) {
                    if (!allCustomers(nodes.subList(start, end))) {
                        continue;
                    }
                    List<TestPlan> candidate = PlanInvariants.deepCopyMutable(plans);
                    TestPlan source = candidate.remove(index);
                    List<TestNode> removed = new ArrayList<>(source.getNodes().subList(start, end));
                    source.getNodes().subList(start, end).clear();
                    boolean repaired = insertion.insert(candidate, removed).size() == removed.size();
                    if (source.getCustomerCount() > 0) {
                        candidate.add(index, source);
                    }
                    long after = PlanInvariants.referenceTotalCost(candidate);
                    if (repaired && after < total
                            && candidate.stream().allMatch(plan -> plan.getCustomerCount() <= seats)) {
                        return "destroying " + removed + " of " + plans.get(index) + " lowers " + total + " to "
                                + after;
                    }
                }
            }
        }
        return null;
    }

    /**
     * 2-opt: reversing a run of two or more consecutive customers within one plan.
     */
    public static String improvingReversal(List<TestPlan> plans) {
        for (TestPlan plan : plans) {
            List<TestNode> nodes = plan.getNodes();
            long cost = PlanInvariants.referenceCost(nodes);
            for (int start = firstSlot(nodes); start < lastSlot(nodes); start++) {
                for (int end = start + 2; end <= lastSlot(nodes); end++) {
                    List<TestNode> reversed = new ArrayList<>(nodes.subList(start, end));
                    Collections.reverse(reversed);
                    long after = PlanInvariants.referenceCost(spliced(nodes, start, end, reversed));
                    if (after < cost) {
                        return "reversing " + nodes.subList(start, end) + " of " + plan + " lowers " + cost + " to "
                                + after;
                    }
                }
            }
        }
        return null;
    }

}
