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
import com.github.liliumsoftware.optimization.domain.Planable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongBiFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The consumer's side of realistic routing constraints, which the library itself knows nothing about: it has no notion
 * of demand, time, distance, time windows or depots. A consumer expresses them through two hooks only, the resource
 * assignment ({@code TrackableAssignment#assign}, see {@link ConstraintAssignment}) and route feasibility
 * ({@code FeasibilityChecker} and the {@code isRouteFeasible} gate, see {@link ConstraintChecker}). This class is the
 * single definition both hooks delegate to, and the independent oracle the tests judge results with: it reads only
 * coordinates (or an explicit travel matrix), demands, its own side tables and the stop order, never a cost the
 * library computed.
 *
 * <p>The rules, each switched on separately:
 * <ul>
 *   <li><b>demand capacity</b> ({@link #withDemandCapacity}): the summed {@link TestNode#getDemand()} of a route's
 *       customers is at most the {@link TestTrackable#getCapacity() capacity} of its unit, in demand units; a route
 *       without a unit is judged against the largest capacity of the fleet, the necessary condition;</li>
 *   <li><b>maximum distance</b> ({@link #withMaxDistance}): the sum of the route's directed edge distances
 *       ({@link PlanInvariants#edgeCost} by default);</li>
 *   <li><b>maximum duration</b> ({@link #withMaxDuration}): travel time of every edge plus the service time of every
 *       customer, from a side table keyed by node code ({@link #withServiceTimes}); waiting is not counted;</li>
 *   <li><b>time windows</b> ({@link #withTimeWindows}): the vehicle leaves the first stop at time {@code 0}, arrives
 *       after the travel time, waits until the earliest start when early, must not arrive after the latest start,
 *       serves for the service time and leaves; a closed route must reach its destination, and an open route must
 *       finish its last service, by the depot horizon ({@link #withHorizon});</li>
 *   <li><b>depots</b> ({@link #withDepots}): every unit is bound to one origin depot and may only drive a route that
 *       starts there; a closed route must end at the return depot of its origin.</li>
 * </ul>
 * Travel time and distance default to the Manhattan distance of the nodes; {@link #withTravel} plugs in an explicit,
 * possibly asymmetric matrix (both then follow the matrix).
 *
 * <p>Configure an instance completely before handing it to an algorithm; it is never modified afterwards, so it may be
 * read from the parallel Clarke-Wright workers.
 */
public final class ConstraintModel {

    /**
     * The value of a limit that is switched off.
     */
    public static final long OFF = Long.MAX_VALUE;

    private boolean demandCapacity;
    private long fleetCapacity = OFF;
    private long maxDistance = OFF;
    private long maxDuration = OFF;
    private long horizon = OFF;
    private final Map<String, Long> serviceTimes = new HashMap<>();
    private final Map<String, long[]> windows = new HashMap<>();
    private final Map<String, String> unitDepots = new HashMap<>();
    private final Map<String, String> returnDepots = new HashMap<>();
    private ToLongBiFunction<TestNode, TestNode> travel = PlanInvariants::edgeCost;
    private ToLongBiFunction<TestNode, TestNode> distance = PlanInvariants::edgeCost;

    // ---------------------------------------------------------------- configuration

    /**
     * Switches the demand capacity on; {@code fleet} supplies the largest capacity, used for a route without a unit.
     */
    public ConstraintModel withDemandCapacity(Collection<TestTrackable> fleet) {
        this.demandCapacity = true;
        this.fleetCapacity = fleet.stream().mapToLong(TestTrackable::getCapacity).max().orElse(0);
        return this;
    }

    public ConstraintModel withMaxDistance(long limit) {
        this.maxDistance = limit;
        return this;
    }

    public ConstraintModel withMaxDuration(long limit) {
        this.maxDuration = limit;
        return this;
    }

    /**
     * The service time of each customer, by code; customers not listed take no time.
     */
    public ConstraintModel withServiceTimes(Map<String, Long> times) {
        this.serviceTimes.putAll(times);
        return this;
    }

    /**
     * The time window {@code [earliest, latest]} of the start of service of each customer, by code; customers not
     * listed have none.
     */
    public ConstraintModel withTimeWindows(Map<String, long[]> timeWindows) {
        timeWindows.forEach((code, window) -> this.windows.put(code, window.clone()));
        return this;
    }

    /**
     * The depot horizon: the latest arrival at the destination of a closed route, or the latest end of the last
     * service of an open route.
     */
    public ConstraintModel withHorizon(long latest) {
        this.horizon = latest;
        return this;
    }

    /**
     * Binds every unit (by code) to the origin depot (by code) it starts from, and every origin to the destination its
     * closed routes return to ({@code returnDepots} may be empty for open routes).
     */
    public ConstraintModel withDepots(Map<String, String> unitDepot, Map<String, String> returnDepot) {
        this.unitDepots.putAll(unitDepot);
        this.returnDepots.putAll(returnDepot);
        return this;
    }

    /**
     * Uses {@code edge} as both travel time and distance of a directed edge.
     */
    public ConstraintModel withTravel(ToLongBiFunction<TestNode, TestNode> edge) {
        this.travel = edge;
        this.distance = edge;
        return this;
    }

    // ---------------------------------------------------------------- side tables

    public long serviceTime(TestNode node) {
        return serviceTimes.getOrDefault(node.getCode(), 0L);
    }

    public long travel(TestNode from, TestNode to) {
        return travel.applyAsLong(from, to);
    }

    /**
     * The origin depot a unit is bound to, or {@code null} when depots are not modelled.
     */
    public String depotOf(TestTrackable unit) {
        return unitDepots.get(unit.getCode());
    }

    // ---------------------------------------------------------------- measures

    public static long load(Planable<?, TestNode, TestTrackable> plan) {
        long load = 0;
        for (TestNode customer : plan.getCustomers()) {
            load += customer.getDemand();
        }
        return load;
    }

    public long distance(List<TestNode> nodes) {
        long sum = 0;
        for (int i = 0; i + 1 < nodes.size(); i++) {
            sum += distance.applyAsLong(nodes.get(i), nodes.get(i + 1));
        }
        return sum;
    }

    /**
     * Travel time of every edge plus the service time of every customer.
     */
    public long duration(List<TestNode> nodes) {
        long sum = 0;
        for (int i = 0; i < nodes.size(); i++) {
            if (i + 1 < nodes.size()) {
                sum += travel.applyAsLong(nodes.get(i), nodes.get(i + 1));
            }
            if (nodes.get(i).getType() == Nodeable.Type.CUSTOMER) {
                sum += serviceTime(nodes.get(i));
            }
        }
        return sum;
    }

    /**
     * The start of service at every customer of {@code nodes} in order (waiting included), or the first violated
     * time-window rule.
     */
    public Schedule schedule(List<TestNode> nodes) {
        List<Long> starts = new ArrayList<>();
        long time = 0;
        for (int i = 1; i < nodes.size(); i++) {
            TestNode previous = nodes.get(i - 1);
            time += travel.applyAsLong(previous, nodes.get(i));
            TestNode node = nodes.get(i);
            if (node.getType() != Nodeable.Type.CUSTOMER) {
                continue;
            }
            long[] window = windows.get(node.getCode());
            if (window != null) {
                if (time > window[1]) {
                    return new Schedule(starts, time, "time.window " + node.getCode() + " arrival " + time + " > "
                            + window[1]);
                }
                time = Math.max(time, window[0]);
            }
            starts.add(time);
            time += serviceTime(node);
        }
        // a closed route: time is the arrival at the destination; an open route: the end of the last service
        if (time > horizon) {
            return new Schedule(starts, time, "horizon " + time + " > " + horizon);
        }
        return new Schedule(starts, time, null);
    }

    // ---------------------------------------------------------------- the rules

    /**
     * Whether {@code unit} may drive {@code plan}: its depot is the route's origin and it carries the route's load.
     * The unit-dependent rules only.
     */
    public boolean fitsUnit(Planable<?, TestNode, TestTrackable> plan, TestTrackable unit) {
        return unitViolation(plan, unit) == null;
    }

    /**
     * Whether {@code plan} obeys the rules that do not depend on its unit (distance, duration, time windows, return
     * depot).
     */
    public boolean fitsRoute(Planable<?, TestNode, TestTrackable> plan) {
        List<String> violations = new ArrayList<>();
        routeViolations(plan, violations, true);
        return violations.isEmpty();
    }

    /**
     * Whether {@code plan} obeys every rule, judged with the unit it holds.
     */
    public boolean isFeasible(Planable<?, TestNode, TestTrackable> plan) {
        return firstViolation(plan) == null;
    }

    /**
     * The first rule {@code plan} breaks with the unit it holds, or {@code null}.
     */
    public String firstViolation(Planable<?, TestNode, TestTrackable> plan) {
        String unit = unitViolation(plan, plan.getTrackable());
        if (unit != null) {
            return unit;
        }
        List<String> violations = new ArrayList<>();
        routeViolations(plan, violations, true);
        return violations.isEmpty() ? null : violations.getFirst();
    }

    /**
     * The first rule {@code plan} breaks when judged as if it held no unit (the load against the largest unit of the
     * fleet, no depot binding), or {@code null}: a necessary condition that leaves the exact unit to the assignment.
     */
    public String firstViolationOfAnyUnit(Planable<?, TestNode, TestTrackable> plan) {
        String unit = unitViolation(plan, null);
        if (unit != null) {
            return unit;
        }
        List<String> violations = new ArrayList<>();
        routeViolations(plan, violations, true);
        return violations.isEmpty() ? null : violations.getFirst();
    }

    /**
     * Every rule {@code plan} breaks with the unit it holds, for readable assertion messages.
     */
    public List<String> violations(Planable<?, TestNode, TestTrackable> plan) {
        List<String> violations = new ArrayList<>();
        String unit = unitViolation(plan, plan.getTrackable());
        if (unit != null) {
            violations.add(unit);
        }
        routeViolations(plan, violations, false);
        return violations;
    }

    public long violatingRoutes(Collection<? extends Planable<?, TestNode, TestTrackable>> plans) {
        return plans.stream().filter(plan -> !isFeasible(plan)).count();
    }

    /**
     * The independent validation: no route breaks a rule with the unit it holds.
     */
    public void assertSatisfied(Collection<? extends Planable<?, TestNode, TestTrackable>> plans) {
        for (Planable<?, TestNode, TestTrackable> plan : plans) {
            assertThat(violations(plan)).as("rules broken by %s on %s", plan.getNodes(), plan.getTrackable())
                    .isEmpty();
        }
    }

    private String unitViolation(Planable<?, TestNode, TestTrackable> plan, TestTrackable unit) {
        if (demandCapacity) {
            long load = load(plan);
            long capacity = unit == null ? fleetCapacity : unit.getCapacity();
            if (load > capacity) {
                return "capacity " + load + " > " + capacity;
            }
        }
        if (unit != null && !unitDepots.isEmpty()) {
            String depot = unitDepots.get(unit.getCode());
            TestNode origin = plan.getOrigin();
            if (origin == null || !origin.getCode().equals(depot)) {
                return "depot unit " + unit + " of " + depot + " on a route from " + origin;
            }
        }
        return null;
    }

    private void routeViolations(Planable<?, TestNode, TestTrackable> plan, List<String> violations, boolean first) {
        List<TestNode> nodes = plan.getNodes();
        if (!returnDepots.isEmpty() && plan.getOrigin() != null && plan.getDestination() != null
                && !plan.getDestination().getCode().equals(returnDepots.get(plan.getOrigin().getCode()))) {
            violations.add("depot route from " + plan.getOrigin() + " returns to " + plan.getDestination());
            if (first) {
                return;
            }
        }
        if (maxDistance != OFF && distance(nodes) > maxDistance) {
            violations.add("distance " + distance(nodes) + " > " + maxDistance);
            if (first) {
                return;
            }
        }
        if (maxDuration != OFF && duration(nodes) > maxDuration) {
            violations.add("duration " + duration(nodes) + " > " + maxDuration);
            if (first) {
                return;
            }
        }
        if (!windows.isEmpty() || horizon != OFF) {
            String timing = schedule(nodes).violation();
            if (timing != null) {
                violations.add(timing);
            }
        }
    }

    /**
     * The timing of a route.
     *
     * @param starts    the start of service at each customer reached before a violation, in route order
     * @param end       the arrival at the destination (closed route) or the end of the last service (open route), or
     *                  the late arrival that broke a window
     * @param violation the first broken time rule, or {@code null}
     */
    public record Schedule(List<Long> starts, long end, String violation) {
    }

}
