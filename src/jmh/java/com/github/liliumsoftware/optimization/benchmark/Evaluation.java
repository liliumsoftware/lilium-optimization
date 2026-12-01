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

import com.github.liliumsoftware.optimization.benchmark.EvaluationConfigurations.Configuration;
import com.github.liliumsoftware.optimization.benchmark.EvaluationConfigurations.RunContext;
import com.github.liliumsoftware.optimization.exception.CancelException;
import com.github.liliumsoftware.optimization.support.BenchmarkInstance;
import com.github.liliumsoftware.optimization.support.ExactSolver;
import com.github.liliumsoftware.optimization.support.InstanceFamilies;
import com.github.liliumsoftware.optimization.support.InstanceFamilies.Family;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.PlanInvariants;
import com.github.liliumsoftware.optimization.support.SolutionValidator;
import com.github.liliumsoftware.optimization.support.TestPlan;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The reproducible evaluation: runs named configurations ({@link EvaluationConfigurations}) on seeded instance families
 * ({@link InstanceFamilies}) over a grid of sizes and seeds, validates every solution independently, and reports one
 * machine-readable {@code RUN} line per run, aggregate tables and a markdown summary.
 *
 * <p><strong>Per run.</strong> The total cost by the instance's own edge costs ({@link BenchmarkInstance#totalCost},
 * never the library's matrix or {@code getCost()}); customers served; vehicles used (routes with a customer); the
 * constraint violations counted by {@link SolutionValidator} (duplicates, unknown customers, depot layout, missing,
 * foreign or shared vehicles, capacity or demand overload, and routes whose cost by the library's matrix differs from
 * the instance's; there should be none, and every one is reported); for tiny instances ({@code n <=}
 * {@value InstanceFamilies#TINY}) the optimality gap against {@link ExactSolver}; the wall time; the bytes allocated by
 * all live threads during the run (the Clarke-Wright sweep and zone groups allocate on pool threads; threads that end
 * during the run are not counted, so this is a lower bound); and a digest of the whole solution (routes, vehicles,
 * stops; the scheme of {@link SolutionReport}), so two builds can be compared with {@code diff} after dropping the
 * {@code ms=} and {@code MB=} fields. The cost matrix is built once per instance, outside the measured time.
 *
 * <p><strong>Aggregates.</strong> Per family, size and configuration: completed and skipped runs, mean served and
 * vehicles, mean, median, minimum and maximum cost, the mean paired difference to the {@code pipeline} configuration
 * on the same instances (only instances where both serve the same customers), win/tie/loss counts against it (more
 * customers served wins; at equal service the lower cost wins), violations, gaps, mean and maximum time, mean
 * allocation.
 *
 * <p><strong>Time budget.</strong> Sizes run in ascending order. Before a configuration runs on a family at a new
 * size, its time there is predicted from the slowest seed at the largest size already run, scaled by
 * {@code (n / m)^e} with the exponent {@code e} measured between the two largest sizes already run (clamped to
 * [1, 3], 2 before there are two); if the prediction exceeds {@code --budget} seconds the configuration is SKIPPED
 * on that family and size (reported with the prediction), and so on every larger size. A run that exceeds
 * {@code --hard} seconds is cancelled through {@code BaseAlgorithm#cancel()} and reported as TIMEOUT, and the
 * configuration is skipped on that family for the remaining seeds and sizes; an {@code OutOfMemoryError} is
 * reported as OOM and handled the same way. A configuration that continues from another
 * ({@code pipeline+alns}) is skipped when its parent did not complete, and its time includes the parent's.
 *
 * <p><strong>Usage</strong> (after {@code ./mvnw -q -Pbenchmark test-compile dependency:build-classpath
 * -Dmdep.includeScope=test -Dmdep.outputFile=target/cp.txt}):
 * <pre>
 * java -Xmx8g -cp "target/classes:target/test-classes:$(cat target/cp.txt)" \
 *     com.github.liliumsoftware.optimization.benchmark.Evaluation [options]
 * </pre>
 * Options ({@code --name=value}; lists comma separated):
 * <ul>
 * <li>{@code --families} (default every family except {@code long-routes}): labels of {@link Family}.</li>
 * <li>{@code --sizes} (default {@code 100,500,1000,2000,5000}).</li>
 * <li>{@code --seeds} (default {@code 3}): a count (seeds 1 to n) or a list of seeds.</li>
 * <li>{@code --configs} (default all): configuration names; the parent of a listed configuration is added.</li>
 * <li>{@code --budget} (default {@code 60}): seconds a run is predicted to take at most.</li>
 * <li>{@code --hard} (default three times the budget): seconds after which a run is cancelled.</li>
 * <li>{@code --alns} (default {@code 0}): ALNS iterations; {@code 0} for 5&nbsp;000 up to 200 customers and 1&nbsp;000
 *     beyond.</li>
 * <li>{@code --warmup} (default {@code true}): one unrecorded run of every configuration on a 40-customer instance
 *     first, so the first measured runs do not pay for class loading and compilation.</li>
 * <li>{@code --out} (default none): a path prefix; the run lines go to {@code <prefix>.runs.txt} and the summary to
 *     {@code <prefix>.md} as well as to the standard output.</li>
 * </ul>
 * The tables of the README were produced by these commands (one per table; {@code -Xmx3g} unless noted):
 * <pre>
 * Evaluation --sizes=8 --seeds=20 --budget=30 --out=target/eval-tiny
 * Evaluation --sizes=100 --seeds=3 --budget=60 --out=target/eval-100
 * Evaluation --sizes=500 --seeds=1 --budget=300 --hard=400 --out=target/eval-500
 * Evaluation --families=uniform,clustered,geographical,demand --sizes=1000,2000,5000 --seeds=1
 *     --configs=cw,cw+2opt,cw+2opt+oropt --budget=120 --hard=300 --out=target/eval-scale        (-Xmx8g)
 * Evaluation --families=long-routes --sizes=500,1000,2000 --seeds=1 --budget=120 --hard=300
 *     --out=target/eval-long                                                                   (-Xmx4g)
 * Evaluation --families=long-routes --sizes=1000 --seeds=1 --configs=optimized --budget=600 --hard=900
 *     --out=target/eval-long-opt                                                               (-Xmx4g)
 * Evaluation --families=uniform --sizes=1000 --seeds=1 --configs=optimized --budget=600 --hard=900
 *     --out=target/eval-opt-1000                                                               (-Xmx4g)
 * </pre>
 *
 * <p>On a quiet machine, more seeds ({@code --seeds=5}) and larger budgets give the full grid; every run is
 * deterministic except its time and allocation.
 *
 * <p>Memory: 2&nbsp;000 customers ran in {@code -Xmx8g} (the fixture's boxed matrix, the library's {@code int} matrix
 * and Clarke-Wright's two million savings are the large live objects; a run allocates about 40&nbsp;GB in total,
 * mostly short-lived). 5&nbsp;000 customers have not been run: every configuration was skipped by the budget there,
 * and the live set (about 25 million boxed cells plus 12.5 million savings) is an estimate, not a measurement.
 */
public final class Evaluation {

    private static final java.io.PrintStream NOWHERE = new PrintStream(java.io.OutputStream.nullOutputStream());

    private Evaluation() {
    }

    /**
     * Runs the evaluation.
     *
     * @param args the options described in the class description
     */
    public static void main(String[] args) {
        Options options = Options.parse(args);
        List<String> header = header(args, options);
        PrintStream out = System.out;
        List<String> runLines = new ArrayList<>();
        header.forEach(out::println);
        if (options.warmup) {
            Runner warmUp = new Runner(options, NOWHERE, new ArrayList<>());
            warmUp.instance(InstanceFamilies.generate(Family.UNIFORM, 0, 40));
        }
        Runner runner = new Runner(options, out, runLines);
        for (int n : options.sizes) {
            for (Family family : options.families) {
                for (long seed : options.seeds) {
                    runner.instance(InstanceFamilies.generate(family, seed, n));
                }
            }
        }
        List<String> summary = new ArrayList<>(header);
        summary.add("");
        summary.add("Finished " + Instant.now() + ", load average " + loadAverage() + ".");
        summary.addAll(EvaluationTables.render(runner.records(), options.configurations()));
        out.println();
        summary.forEach(out::println);
        if (options.out != null) {
            write(Path.of(options.out + ".runs.txt"), concat(header, runLines));
            write(Path.of(options.out + ".md"), summary);
        }
        runner.shutdown();
    }

    private static List<String> header(String[] args, Options options) {
        List<String> header = new ArrayList<>();
        header.add("# Evaluation " + String.join(" ", args));
        header.add("");
        header.add("Started " + Instant.now() + " on " + Runtime.getRuntime().availableProcessors()
                + " processors, load average " + loadAverage() + ", Java " + System.getProperty("java.version") + " ("
                + System.getProperty("java.vm.name") + "), max heap "
                + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB, JVM flags "
                + ManagementFactory.getRuntimeMXBean().getInputArguments() + ".");
        header.add("Families " + options.families.stream().map(Family::label).toList() + ", sizes " + options.sizes
                + ", seeds " + options.seeds + ", configurations " + options.configurations.stream()
                .map(Configuration::name).toList() + ", budget " + options.budget + " s, hard limit " + options.hard
                + " s, ALNS iterations " + (options.alns == 0 ? "5000 (n <= 200) / 1000" : options.alns) + ".");
        return header;
    }

    private static String loadAverage() {
        return String.format(Locale.ROOT, "%.1f", ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage());
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }

    private static void write(Path path, List<String> lines) {
        try {
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.write(path, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Bytes allocated so far by all live threads.
     */
    static long allocatedBytes() {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long total = 0;
        for (long bytes : bean.getThreadAllocatedBytes(bean.getAllThreadIds())) {
            total += Math.max(bytes, 0);
        }
        return total;
    }

    // ---------------------------------------------------------------- options

    /**
     * The parsed command line.
     */
    static final class Options {
        private List<Family> families = Arrays.stream(Family.values()).filter(f -> f != Family.LONG_ROUTES).toList();
        private List<Integer> sizes = List.of(100, 500, 1000, 2000, 5000);
        private List<Long> seeds = List.of(1L, 2L, 3L);
        private List<Configuration> configurations = EvaluationConfigurations.all();
        private double budget = 60;
        private double hard = -1;
        private int alns;
        private boolean warmup = true;
        private String out;

        static Options parse(String[] args) {
            Options options = new Options();
            for (String arg : args) {
                int equals = arg.indexOf('=');
                if (!arg.startsWith("--") || equals < 0) {
                    throw new IllegalArgumentException("Expected --name=value, got " + arg);
                }
                String name = arg.substring(2, equals);
                String value = arg.substring(equals + 1);
                switch (name) {
                    case "families" -> options.families = Arrays.stream(value.split(",")).map(String::trim)
                            .map(Family::of).toList();
                    case "sizes" -> options.sizes = Arrays.stream(value.split(",")).map(String::trim)
                            .map(Integer::valueOf).sorted().toList();
                    case "seeds" -> options.seeds = seeds(value);
                    case "configs" -> options.configurations = configurations(value);
                    case "budget" -> options.budget = Double.parseDouble(value);
                    case "hard" -> options.hard = Double.parseDouble(value);
                    case "alns" -> options.alns = Integer.parseInt(value);
                    case "warmup" -> options.warmup = Boolean.parseBoolean(value);
                    case "out" -> options.out = value;
                    default -> throw new IllegalArgumentException("Unknown option --" + name);
                }
            }
            if (options.hard < 0) {
                options.hard = 3 * options.budget;
            }
            return options;
        }

        private static List<Long> seeds(String value) {
            if (!value.contains(",")) {
                List<Long> seeds = new ArrayList<>();
                for (long seed = 1; seed <= Long.parseLong(value.trim()); seed++) {
                    seeds.add(seed);
                }
                return seeds;
            }
            return Arrays.stream(value.split(",")).map(String::trim).map(Long::valueOf).toList();
        }

        private static List<Configuration> configurations(String value) {
            Set<String> names = new LinkedHashSet<>(Arrays.stream(value.split(",")).map(String::trim).toList());
            List<Configuration> all = EvaluationConfigurations.all();
            for (Configuration configuration : all) {
                if (names.contains(configuration.name()) && configuration.parent() != null) {
                    names.add(configuration.parent());
                }
            }
            for (String name : names) {
                if (all.stream().noneMatch(c -> c.name().equals(name))) {
                    throw new IllegalArgumentException("Unknown configuration " + name);
                }
            }
            return all.stream().filter(c -> names.contains(c.name())).toList();
        }

        List<Configuration> configurations() {
            return configurations;
        }
    }

    // ---------------------------------------------------------------- running

    /**
     * The outcome of one run (or of one skipped run).
     *
     * @param family        the family label
     * @param n             the customer count
     * @param seed          the seed
     * @param configuration the configuration name
     * @param status        {@code ok}, {@code skipped}, {@code timeout}, {@code oom} or {@code error}
     * @param served        customers served
     * @param vehicles      routes with at least one customer
     * @param routes        plans returned
     * @param cost          the independent total cost
     * @param violations    the violations counted by the validator
     * @param kinds         the violation kinds and counts, {@code -} if none
     * @param optimum       the exact optimum for tiny instances, otherwise {@code -1}
     * @param ms            wall time in milliseconds
     * @param bytes         bytes allocated by all live threads
     * @param digest        the solution digest
     * @param reason        why the run was skipped or failed, otherwise empty
     */
    record Run(String family, int n, long seed, String configuration, String status, int served, int vehicles,
               int routes, long cost, int violations, String kinds, long optimum, double ms, long bytes, String digest,
               String reason) {

        boolean ok() {
            return "ok".equals(status);
        }

        /**
         * The gap to the optimum in percent, or {@code NaN} without an optimum or when not every customer is served.
         */
        double gap() {
            return ok() && optimum > 0 && served == n ? 100.0 * (cost - optimum) / optimum : Double.NaN;
        }

        String line() {
            return String.format(Locale.ROOT, "RUN family=%s n=%d seed=%d config=%s status=%s served=%s vehicles=%s"
                            + " routes=%s cost=%s violations=%s gap=%s ms=%s MB=%s digest=%s%s", family, n, seed,
                    configuration, status, ok() ? served + "/" + n : "-", ok() ? vehicles : "-", ok() ? routes : "-",
                    ok() ? cost : "-", ok() ? violations + (violations > 0 ? "[" + kinds + "]" : "") : "-",
                    Double.isNaN(gap()) ? "-" : String.format(Locale.ROOT, "%.3f%%", gap()),
                    ms >= 0 ? String.format(Locale.ROOT, "%.1f", ms) : "-",
                    ok() ? String.format(Locale.ROOT, "%.1f", bytes / 1e6) : "-", ok() ? digest : "-",
                    reason.isEmpty() ? "" : " reason=" + reason);
        }
    }

    /**
     * Runs configurations instance by instance, applying the time budget.
     */
    static final class Runner {

        private final Options options;
        private final PrintStream out;
        private final List<String> lines;
        private final List<Run> records = new ArrayList<>();
        /**
         * Per family and configuration, the slowest completed run per size.
         */
        private final Map<String, TreeMap<Integer, Double>> slowest = new LinkedHashMap<>();
        /**
         * Per family and configuration, the smallest size at which a run timed out or ran out of memory.
         */
        private final Map<String, Integer> blocked = new LinkedHashMap<>();
        private final ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "evaluation-watchdog");
            thread.setDaemon(true);
            return thread;
        });

        Runner(Options options, PrintStream out, List<String> lines) {
            this.options = options;
            this.out = out;
            this.lines = lines;
        }

        private static boolean isCancel(Throwable e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof CancelException) {
                    return true;
                }
            }
            return false;
        }

        void shutdown() {
            watchdog.shutdownNow();
        }

        /**
         * Runs every applicable configuration on one instance.
         */
        void instance(BenchmarkInstance instance) {
            int n = instance.customers().size();
            long start = System.nanoTime();
            MatrixCostCalculation plain = instance.calculation();
            double matrixMs = (System.nanoTime() - start) / 1e6;
            MatrixCostCalculation[] additive = new MatrixCostCalculation[1];
            long optimum = n <= InstanceFamilies.TINY ? ExactSolver.optimum(instance) : -1;
            emit(String.format(Locale.ROOT, "INSTANCE family=%s n=%d seed=%d vehicles=%d capacity=%d load=%d"
                            + " matrixMs=%.1f optimum=%s", instance.family(), n, instance.seed(),
                    instance.fleet().size(),
                    instance.totalCapacity(), instance.totalLoad(), matrixMs, optimum < 0 ? "-" : optimum));
            Map<String, Result> results = new LinkedHashMap<>();
            for (Configuration configuration : options.configurations()) {
                if (!configuration.applies().test(instance)) {
                    continue;
                }
                String key = instance.family() + " " + configuration.name();
                Result parent = configuration.parent() == null ? null : results.get(configuration.parent());
                String reason = skipReason(key, n, configuration, parent);
                Run run;
                if (reason != null) {
                    run = skipped(instance, configuration, reason);
                } else {
                    RunContext context = new RunContext(instance, plain, () -> {
                        synchronized (additive) {
                            if (additive[0] == null) {
                                additive[0] = instance.calculation().declareEdgeAdditive();
                            }
                            return additive[0];
                        }
                    }, options.alns);
                    Result result = run(instance, configuration, context, parent, plain, optimum);
                    results.put(configuration.name(), result);
                    run = result.run;
                    if (run.ok()) {
                        slowest.computeIfAbsent(key, k -> new TreeMap<>()).merge(n, run.ms(), Math::max);
                    } else {
                        blocked.merge(key, n, Math::min);
                    }
                }
                records.add(run);
                emit(run.line());
            }
        }

        private void emit(String line) {
            lines.add(line);
            out.println(line);
            out.flush();
        }

        private String skipReason(String key, int n, Configuration configuration, Result parent) {
            if (configuration.parent() != null && (parent == null || !parent.run.ok())) {
                return "parent-" + configuration.parent() + "-not-completed";
            }
            Integer failedAt = blocked.get(key);
            if (failedAt != null && failedAt <= n) {
                return "failed-at-n=" + failedAt;
            }
            TreeMap<Integer, Double> history = slowest.get(key);
            if (history == null) {
                return null;
            }
            Map.Entry<Integer, Double> last = history.floorEntry(n - 1);
            if (last == null) {
                return null;
            }
            double exponent = 2;
            Map.Entry<Integer, Double> before = history.lowerEntry(last.getKey());
            if (before != null && before.getValue() > 0 && last.getValue() > 0) {
                exponent = Math.log(last.getValue() / before.getValue())
                        / Math.log((double) last.getKey() / before.getKey());
                exponent = Math.min(3, Math.max(1, exponent));
            }
            double predicted = last.getValue() / 1e3 * Math.pow((double) n / last.getKey(), exponent);
            if (predicted > options.budget) {
                return String.format(Locale.ROOT, "predicted-%.0fs>budget-%.0fs(from-n=%d,exponent=%.2f)", predicted,
                        options.budget, last.getKey(), exponent);
            }
            return null;
        }

        private Run skipped(BenchmarkInstance instance, Configuration configuration, String reason) {
            return new Run(instance.family(), instance.customers().size(), instance.seed(), configuration.name(),
                    "skipped", 0, 0, 0, 0, 0, "-", -1, -1, 0, "-", reason);
        }

        private Result run(BenchmarkInstance instance, Configuration configuration, RunContext context, Result parent,
                MatrixCostCalculation plain, long optimum) {
            int n = instance.customers().size();
            AtomicBoolean fired = new AtomicBoolean();
            List<TestPlan> parentPlans = parent == null ? null : PlanInvariants.deepCopyMutable(parent.plans);
            double parentMs = parent == null ? 0 : parent.run.ms();
            long parentBytes = parent == null ? 0 : parent.run.bytes();
            ScheduledFuture<?> deadline = watchdog.schedule(() -> {
                fired.set(true);
                context.cancelAll();
            }, (long) (options.hard * 1e3), TimeUnit.MILLISECONDS);
            long bytes = allocatedBytes();
            long start = System.nanoTime();
            String status = "ok";
            String reason = "";
            List<TestPlan> plans = null;
            try {
                plans = configuration.pipeline().run(context, parentPlans);
            } catch (OutOfMemoryError e) {
                status = "oom";
                reason = "OutOfMemoryError";
            } catch (RuntimeException e) {
                status = fired.get() || isCancel(e) ? "timeout" : "error";
                reason = fired.get() ? String.format(Locale.ROOT, "hard-limit-%.0fs", options.hard)
                        : e.getClass().getSimpleName();
                if ("error".equals(status)) {
                    e.printStackTrace(System.err);
                }
            } finally {
                deadline.cancel(false);
            }
            double ms = (System.nanoTime() - start) / 1e6 + parentMs;
            bytes = allocatedBytes() - bytes + parentBytes;
            if (plans == null) {
                return new Result(new Run(instance.family(), n, instance.seed(), configuration.name(), status, 0, 0, 0,
                        0, 0, "-", optimum, ms, 0, "-", reason), List.of());
            }
            SolutionValidator.Report report = SolutionValidator.validate(instance, plans, plain);
            int vehicles = 0;
            for (TestPlan plan : plans) {
                vehicles += plan.getCustomerCount() > 0 ? 1 : 0;
            }
            String kinds = report.counts().isEmpty() ? "-" : new TreeMap<>(report.counts()).toString()
                    .replace(" ", "");
            if (report.violations() > 0) {
                report.messages().forEach(message -> System.err.println("VIOLATION " + instance.name() + " "
                        + configuration.name() + ": " + message));
            }
            Run run = new Run(instance.family(), n, instance.seed(), configuration.name(), status,
                    n - report.unserved(), vehicles, plans.size(), instance.totalCost(plans), report.violations(),
                    kinds, optimum, ms, bytes, SolutionReport.digest(plans), reason);
            return new Result(run, plans);
        }

        List<Run> records() {
            return records;
        }
    }

    /**
     * A run and its plans (kept for configurations that continue from it).
     */
    private record Result(Run run, List<TestPlan> plans) {
    }

}
