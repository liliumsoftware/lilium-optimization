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

import com.github.liliumsoftware.optimization.benchmark.Evaluation.Run;
import com.github.liliumsoftware.optimization.benchmark.EvaluationConfigurations.Configuration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Renders the aggregate tables of {@link Evaluation} as markdown: one table per family with a row per size and
 * configuration, then the list of skipped and failed runs. The statistics are described in {@link Evaluation}.
 */
final class EvaluationTables {

    private EvaluationTables() {
    }

    /**
     * The markdown lines.
     *
     * @param runs           every run, skipped ones included, in execution order
     * @param configurations the configurations, in report order
     * @return the lines
     */
    static List<String> render(List<Run> runs, List<Configuration> configurations) {
        Map<String, Run> byKey = new HashMap<>();
        Map<String, Map<Integer, Map<String, List<Run>>>> grouped = new LinkedHashMap<>();
        for (Run run : runs) {
            byKey.put(key(run.family(), run.n(), run.seed(), run.configuration()), run);
            grouped.computeIfAbsent(run.family(), f -> new LinkedHashMap<>())
                    .computeIfAbsent(run.n(), n -> new LinkedHashMap<>())
                    .computeIfAbsent(run.configuration(), c -> new ArrayList<>()).add(run);
        }
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add("Cost: independent total (instance's own edge costs). Δ: mean paired difference to `"
                + EvaluationConfigurations.REFERENCE + "` on the same instances (where both serve the same customers)."
                + " W/T/L: instances better/equal/worse than `" + EvaluationConfigurations.REFERENCE + "` (more"
                + " customers served wins, then lower cost). Viol.: constraint violations (all runs). Gap: to the exact"
                + " optimum (tiny instances), mean / max. Time: wall ms, mean / max (indicative on a shared machine)."
                + " MB: allocated by all live threads, mean.");
        for (var family : grouped.entrySet()) {
            lines.add("");
            lines.add("### " + family.getKey());
            lines.add("");
            lines.add("| n | configuration | runs | skip | served | vehicles | cost mean | median | min | max | Δ vs "
                    + EvaluationConfigurations.REFERENCE + " | W/T/L | viol. | gap % | ms mean / max | MB |");
            lines.add("|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---|---:|---|---:|---:|");
            for (var size : family.getValue().entrySet()) {
                for (Configuration configuration : configurations) {
                    List<Run> cell = size.getValue().get(configuration.name());
                    if (cell != null) {
                        lines.add(row(family.getKey(), size.getKey(), configuration.name(), cell, byKey));
                    }
                }
            }
        }
        List<String> failures = new ArrayList<>();
        for (Run run : runs) {
            if (!run.ok()) {
                failures.add(String.format(Locale.ROOT, "| %s | %d | %d | %s | %s | %s |", run.family(), run.n(),
                        run.seed(), run.configuration(), run.status(), run.reason()));
            }
        }
        if (!failures.isEmpty()) {
            lines.add("");
            lines.add("### Skipped and failed runs");
            lines.add("");
            lines.add("| family | n | seed | configuration | status | reason |");
            lines.add("|---|---:|---:|---|---|---|");
            lines.addAll(failures);
        }
        return lines;
    }

    private static String key(String family, int n, long seed, String configuration) {
        return family + "|" + n + "|" + seed + "|" + configuration;
    }

    private static String row(String family, int n, String configuration, List<Run> cell, Map<String, Run> byKey) {
        List<Run> ok = cell.stream().filter(Run::ok).toList();
        int skipped = cell.size() - ok.size();
        if (ok.isEmpty()) {
            return String.format(Locale.ROOT, "| %d | %s | 0 | %d | | | | | | | | | | | | |", n, configuration,
                    skipped);
        }
        double[] costs = ok.stream().mapToDouble(Run::cost).sorted().toArray();
        double median = costs.length % 2 == 1 ? costs[costs.length / 2]
                : (costs[costs.length / 2 - 1] + costs[costs.length / 2]) / 2;
        int wins = 0;
        int ties = 0;
        int losses = 0;
        double delta = 0;
        int paired = 0;
        for (Run run : ok) {
            Run reference = byKey.get(key(family, n, run.seed(), EvaluationConfigurations.REFERENCE));
            if (reference == null || !reference.ok()) {
                continue;
            }
            int compare = run.served() != reference.served() ? Integer.compare(reference.served(), run.served())
                    : Long.compare(run.cost(), reference.cost());
            wins += compare < 0 ? 1 : 0;
            ties += compare == 0 ? 1 : 0;
            losses += compare > 0 ? 1 : 0;
            if (run.served() == reference.served()) {
                delta += 100.0 * (run.cost() - reference.cost()) / reference.cost();
                paired++;
            }
        }
        boolean reference = EvaluationConfigurations.REFERENCE.equals(configuration);
        List<Double> gaps = ok.stream().map(Run::gap).filter(g -> !Double.isNaN(g)).toList();
        String gap = gaps.isEmpty() ? "" : String.format(Locale.ROOT, "%.2f / %.2f",
                gaps.stream().mapToDouble(Double::doubleValue).average().orElse(0),
                gaps.stream().mapToDouble(Double::doubleValue).max().orElse(0));
        int violations = ok.stream().mapToInt(Run::violations).sum();
        return String.format(Locale.ROOT, "| %d | %s | %d | %d | %.1f | %.1f | %.0f | %.0f | %.0f | %.0f | %s | %s | %d"
                        + " | %s | %.0f / %.0f | %.0f |", n, configuration, ok.size(), skipped,
                mean(ok, Run::served), mean(ok, Run::vehicles), mean(ok, Run::cost), median, costs[0],
                costs[costs.length - 1], reference || paired == 0 ? "" : String.format(Locale.ROOT, "%+.2f %%",
                        delta / paired),
                reference || wins + ties + losses == 0 ? "" : wins + "/" + ties + "/" + losses,
                violations, gap, mean(ok, Run::ms), ok.stream().mapToDouble(Run::ms).max().orElse(0),
                mean(ok, run -> run.bytes() / 1e6));
    }

    private static double mean(List<Run> runs, ToDoubleFunction<Run> value) {
        return runs.stream().mapToDouble(value).average().orElse(0);
    }

}
