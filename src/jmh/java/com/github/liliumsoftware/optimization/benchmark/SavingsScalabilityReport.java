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

import com.github.liliumsoftware.optimization.OptimizationType;
import com.github.liliumsoftware.optimization.clarkewright.AbstractClarkeWrightAlgorithm;
import com.github.liliumsoftware.optimization.localsearch.LocalSearchAlgorithm;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.NoOpLocalSearch;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.Problems;
import com.github.liliumsoftware.optimization.support.TestAssignment;
import com.github.liliumsoftware.optimization.support.TestClarkeWright;
import com.github.liliumsoftware.optimization.support.TestNode;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Scalability of the Clarke-Wright savings: one measurement per JVM, so that heap figures and an
 * {@link OutOfMemoryError} belong to that measurement alone. Usage:
 * {@code java -Xmx4g … SavingsScalabilityReport <stage> <kind> <customers> <neighbors> [seed]} where {@code stage} is
 * {@code savings} (generating and sorting the savings of λ = 1 alone), {@code cw} (the construction with an identity
 * local search) or {@code cw2opt} (the construction with 2-opt on every merged route); {@code kind} is {@code uniform}
 * (customers uniform in the square, vehicles of 20 customers, two spare) or {@code clustered} (ten clusters, same
 * fleet), both from {@link BenchmarkProblems}; {@code neighbors} is {@code 0} for every pair or the {@code k} of
 * granular savings ({@code AbstractClarkeWrightAlgorithm#savingsNeighbors()}).
 *
 * <p>Prints one {@code RESULT} line: wall time; bytes allocated by the calling thread and by all threads together
 * ({@code com.sun.management.ThreadMXBean}, the sort runs on fork-join workers); peak heap use, sampled every 5 ms
 * (garbage not yet collected included) and the peak of the old generation; for {@code savings} the heap the savings
 * list retains after a full collection and its length; for the constructions the customers served, the routes and the
 * total cost recomputed independently ({@link PlanInvariants#referenceTotalCost}). {@code OOM} when the heap is
 * exhausted. The granular variant is created reflectively, so the same source also compiles against builds without
 * the hook (it then prints {@code UNSUPPORTED}).
 */
public final class SavingsScalabilityReport {

    private static final String GRANULAR = "com.github.liliumsoftware.optimization.support.TestGranularClarkeWright";

    private SavingsScalabilityReport() {
    }

    /**
     * Runs one measurement.
     *
     * @param args stage, kind, customers, neighbors and an optional seed (default 42)
     * @throws Exception if the measurement cannot be set up
     */
    public static void main(String[] args) throws Exception {
        String stage = args[0];
        String kind = args[1];
        int customers = Integer.parseInt(args[2]);
        int neighbors = Integer.parseInt(args[3]);
        long seed = args.length > 4 ? Long.parseLong(args[4]) : 42L;
        Problems.Problem problem = "clustered".equals(kind)
                ? BenchmarkProblems.clustered(seed, customers, 10, 20, 2)
                : BenchmarkProblems.uniform(seed, customers, 20, 2);
        MatrixCostCalculation calculation = problem.calculation();
        String label = String.format(Locale.ROOT, "%-8s %-9s n=%-5d k=%-3d", stage, kind, customers, neighbors);
        LocalSearchAlgorithm<TestPlan> localSearch = "cw2opt".equals(stage) ? Algorithms.twoOpt(calculation)
                : new NoOpLocalSearch();
        AbstractClarkeWrightAlgorithm<TestPlan, TestNode> clarkeWright;
        try {
            clarkeWright = construction(problem, calculation, localSearch, neighbors);
        } catch (ClassNotFoundException e) {
            System.out.println("RESULT " + label + " UNSUPPORTED");
            return;
        }
        warmUp(stage, kind, neighbors);

        final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory
                .getThreadMXBean();
        MemoryPoolMXBean oldGeneration = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(p -> p.getType() == MemoryType.HEAP && p.getName().contains("Old")).findFirst()
                .orElseThrow();
        System.gc();
        System.gc();
        long baseline = heapUsed();
        oldGeneration.resetPeakUsage();
        AtomicLong peak = new AtomicLong(baseline);
        Thread sampler = Thread.ofPlatform().daemon().start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                peak.accumulateAndGet(heapUsed(), Math::max);
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        long threadBytes = threads.getCurrentThreadAllocatedBytes();
        long totalBytes = threads.getTotalThreadAllocatedBytes();
        long start = System.nanoTime();
        Object result;
        try {
            result = "savings".equals(stage) ? savings(clarkeWright, problem)
                    : invokePlan(clarkeWright, problem);
        } catch (OutOfMemoryError | InvocationTargetException e) {
            if (e instanceof InvocationTargetException wrapped && !(wrapped.getCause() instanceof OutOfMemoryError)) {
                throw e;
            }
            sampler.interrupt();
            System.out.println("RESULT " + label + " OOM after " + (System.nanoTime() - start) / 1_000_000 + " ms");
            return;
        }
        final long millis = (System.nanoTime() - start) / 1_000_000;
        threadBytes = threads.getCurrentThreadAllocatedBytes() - threadBytes;
        totalBytes = threads.getTotalThreadAllocatedBytes() - totalBytes;
        sampler.interrupt();
        sampler.join();
        long oldPeak = oldGeneration.getPeakUsage().getUsed();
        StringBuilder line = new StringBuilder(String.format(Locale.ROOT,
                "RESULT %s ms=%-7d allocThreadMB=%-7d allocAllMB=%-7d peakHeapMB=%-5d oldPeakMB=%-5d baseMB=%-4d",
                label, millis, threadBytes >> 20, totalBytes >> 20, peak.get() >> 20, oldPeak >> 20,
                baseline >> 20));
        if (result instanceof List<?> savings && "savings".equals(stage)) {
            System.gc();
            System.gc();
            long retained = heapUsed() - baseline;
            line.append(String.format(Locale.ROOT, " savings=%-9d retainedMB=%-5d bytesPerSaving=%.1f",
                    savings.size(), retained >> 20, savings.isEmpty() ? 0.0 : (double) retained / savings.size()));
        } else if (result instanceof List<?> list) {
            List<TestPlan> plans = new ArrayList<>();
            for (Object plan : list) {
                plans.add((TestPlan) plan);
            }
            line.append(String.format(Locale.ROOT, " served=%-5d routes=%-4d cost=%d",
                    PlanInvariants.customersOf(plans).size(), plans.size(),
                    PlanInvariants.referenceTotalCost(plans)));
        }
        System.out.println(line);
    }

    /**
     * Runs the same stage twice on a 300-customer instance of another seed, so the measured run is not the
     * interpreter's.
     */
    private static void warmUp(String stage, String kind, int neighbors) throws ReflectiveOperationException {
        for (int round = 0; round < 2; round++) {
            Problems.Problem problem = "clustered".equals(kind) ? BenchmarkProblems.clustered(7, 300, 10, 20, 2)
                    : BenchmarkProblems.uniform(7, 300, 20, 2);
            MatrixCostCalculation calculation = problem.calculation();
            AbstractClarkeWrightAlgorithm<TestPlan, TestNode> clarkeWright = construction(problem, calculation,
                    "cw2opt".equals(stage) ? Algorithms.twoOpt(calculation) : new NoOpLocalSearch(), neighbors);
            Object result = "savings".equals(stage) ? savings(clarkeWright, problem) : invokePlan(clarkeWright,
                    problem);
            if (result == null) {
                throw new IllegalStateException("no result");
            }
        }
    }

    private static long heapUsed() {
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    @SuppressWarnings("unchecked")
    private static AbstractClarkeWrightAlgorithm<TestPlan, TestNode> construction(Problems.Problem problem,
            MatrixCostCalculation calculation, LocalSearchAlgorithm<TestPlan> localSearch, int neighbors)
            throws ReflectiveOperationException {
        TestAssignment assignment = problem.assignment();
        if (neighbors == 0) {
            return new TestClarkeWright(calculation, assignment, localSearch, problem.destination(),
                    OptimizationType.NO_RESTRICTION);
        }
        Class<?> granular = Class.forName(GRANULAR);
        for (Constructor<?> candidate : granular.getConstructors()) {
            if (candidate.getParameterCount() == 5) {
                return (AbstractClarkeWrightAlgorithm<TestPlan, TestNode>) candidate.newInstance(calculation,
                        assignment, localSearch, problem.destination(), neighbors);
            }
        }
        throw new NoSuchMethodException(granular.getName() + " has no five-argument constructor");
    }

    private static Object savings(AbstractClarkeWrightAlgorithm<TestPlan, TestNode> clarkeWright,
            Problems.Problem problem) throws ReflectiveOperationException {
        Method savings = clarkeWright.getClass().getMethod("savings", TestNode.class, List.class, double.class,
                double.class);
        return savings.invoke(clarkeWright, problem.origin(), problem.customers(), 1.0, 0.0);
    }

    private static Object invokePlan(AbstractClarkeWrightAlgorithm<TestPlan, TestNode> clarkeWright,
            Problems.Problem problem) {
        return clarkeWright.plan(problem.origin(), problem.customers());
    }

}
