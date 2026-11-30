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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes the website's architecture diagrams as inline-SVG partials ({@code docs/demo/diagrams/*.html}). Usage, from
 * the repository root: {@code java docs/demo/Diagrams.java}.
 *
 * <p>The pages include the partials with pymdownx.snippets. The SVG is inline rather than an {@code <img>}, so it
 * uses the site's typeface and its colours come from CSS variables ({@code site.css}, {@code .lo-dg}): one drawing
 * serves the light and the dark scheme. A partial contains no blank line, because Markdown would end the raw HTML
 * block there.
 */
public final class Diagrams {

    private static final Path OUTPUT = Path.of("docs/demo/diagrams");
    private static final int WIDTH = 760;
    /** The drawings render at about 80 % of their width in the text column. */
    private static final double TYPE_SCALE = 1.15;

    private Diagrams() {
    }

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        Files.createDirectories(OUTPUT);
        for (Diagram diagram : List.of(domain(), composition(), pipeline(), acceptance(), costMatrix())) {
            String content = diagram.render();
            if (content.contains("\n\n")) {
                throw new IllegalStateException("a blank line would end the raw HTML block");
            }
            Path path = OUTPUT.resolve(diagram.file + ".html");
            Files.writeString(path, content);
            System.out.printf("%s: %,d bytes%n", path.getFileName(), content.length());
        }
    }

    static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#x27;");
    }

    static String n(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    static String path(double[][] points) {
        List<String> parts = new ArrayList<>();
        for (double[] p : points) {
            parts.add(n(p[0]) + " " + n(p[1]));
        }
        return "M" + String.join("L", parts);
    }

    private static double[] p(double x, double y) {
        return new double[] {x, y};
    }

    static Diagram domain() {
        Diagram d = new Diagram("domain", 286, "What you write and what the library supplies",
                "Six classes you write: Stop implements Nodeable, Route implements Planable, Vehicle implements "
                        + "Trackable, Costs extends PathCostCalculation, Fleet extends TrackableAssignment, Rules "
                        + "implements "
                        + "FeasibilityChecker; plus algorithm subclasses with a few hooks each. The library supplies "
                        + "the search "
                        + "loops, moves on deep copies, acceptance by cost, the cost matrix with neighbour ranking, "
                        + "vehicle "
                        + "bookkeeping and repair, cancellation, interruption and determinism.",
                "Your classes describe the domain and answer a few questions; the templates run the search on them.");
        d.text(20, 22, "You write", 12, "lo-dg-muted", 700, "start");
        String[][] cards = {{"Stop", "Nodeable", "v1"}, {"Route", "Planable", "v2"}, {"Vehicle", "Trackable", "v3"},
                {"Costs", "PathCostCalculation", "v4"}, {"Fleet", "TrackableAssignment", "v5"},
                {"Rules", "FeasibilityChecker", "v6"}};
        for (int i = 0; i < cards.length; i++) {
            d.card(20 + (i % 3) * 174, 36 + (i / 3) * 74, 166, 62, cards[i][0], cards[i][1], cards[i][2], 13);
        }
        d.box(20, 184, 514, 82, "lo-dg-box", 10, "brand", false);
        d.bold(32, 210, "Algorithm subclasses", 13, 700);
        d.text(32, 230, "a few hooks each: getInitialPlans, getNewPlan,", 11, "lo-dg-muted lo-dg-mono");
        d.text(32, 248, "twoOptSwap, createInsertionCandidate, …", 11, "lo-dg-muted lo-dg-mono");
        d.arrow(false, p(540, 150), p(556, 150));
        d.box(562, 36, 178, 230, "lo-dg-wash");
        d.bold(574, 62, "The library supplies", 13, 700);
        String[] items = {"Search loops", "Moves on deep copies", "Acceptance by cost", "The cost matrix",
                "Neighbour ranking", "Vehicle bookkeeping", "Cancel and interrupt", "Determinism"};
        for (int i = 0; i < items.length; i++) {
            int y = 90 + i * 22;
            d.add("<circle cx=\"579\" cy=\"%d\" r=\"3\" class=\"lo-dg-dot\"/>".formatted(y - 4));
            d.text(589, y, items[i], 11.5, "");
        }
        return d;
    }

    static Diagram composition() {
        Diagram d = new Diagram("composition", 262, "How an inter-route algorithm is composed",
                "An inter-route algorithm such as exchange is built from four collaborators: the cost model prices "
                        + "every candidate, the resource assignment finds vehicles for it, a local search tidies "
                        + "every route a "
                        + "move changes, and an insertion algorithm repairs. It turns a plan list into a plan list "
                        + "that is never "
                        + "more expensive.",
                "Exchange, relocate, destroy-and-repair, merge, 2-opt* and ALNS are assembled from the same parts; "
                        + "Clarke-Wright takes the local search.");
        String[][] parts = {{"PathCostCalculation", "prices every candidate", "v1"},
                {"TrackableAssignment", "finds vehicles for it", "v2"},
                {"LocalSearchAlgorithm", "tidies the changed routes", "v3"},
                {"AbstractInsertionAlgorithm", "repairs by insertion", "v4"}};
        for (int i = 0; i < parts.length; i++) {
            int y = 14 + i * 60;
            d.box(20, y, 250, 50, "lo-dg-box", 10, parts[i][2], false);
            d.text(32, y + 24, parts[i][0], 12, "lo-dg-mono", 700, "start");
            d.text(32, y + 41, parts[i][1], 11, "lo-dg-muted");
            d.line("lo-dg-line lo-dg-join", p(270, y + 25), p(300, y + 25), p(300, 131), p(318, 131));
        }
        d.add("<circle cx=\"300\" cy=\"131\" r=\"3.5\" class=\"lo-dg-dot\"/>");
        d.arrow(false, p(304, 131), p(334, 131));
        d.box(342, 76, 180, 110, "lo-dg-wash");
        d.text(432, 120, "Exchange", 16, "", 800, "middle");
        d.text(432, 141, "or any inter-route", 11, "lo-dg-muted", null, "middle");
        d.text(432, 157, "algorithm", 11, "lo-dg-muted", null, "middle");
        d.arrow(false, p(530, 131), p(570, 131));
        d.box(578, 96, 162, 70, "lo-dg-box");
        d.bold(590, 122, "Plans", 13, 700);
        d.text(590, 141, "never more expensive", 11, "lo-dg-muted");
        d.text(590, 156, "than the input", 11, "lo-dg-muted");
        d.text(432, 214, "apply(plans)", 12, "lo-dg-mono lo-dg-muted", null, "middle");
        d.text(432, 232, "replaces list elements, never your plan objects", 11, "lo-dg-muted", null, "middle");
        return d;
    }

    static Diagram pipeline() {
        Diagram d = new Diagram("pipeline", 214, "The canonical pipeline",
                "Customers go through Clarke-Wright with 2-opt, then exchange, relocate, destroy and repair, merge and "
                        + "optionally ALNS, and come out as plans. Every step shares the cost model, the resource "
                        + "assignment and "
                        + "your route rule.",
                "Construct, divide the work, escape the local optimum, consolidate, and search wider when time allows"
                        + ".");
        String[][] steps = {{"Customers", "your input", null}, {"Clarke-Wright", "+ 2-opt", "v1"},
                {"Exchange", "swap stops", "v2"}, {"Relocate", "move stops", "v3"},
                {"Destroy & repair", "larger moves", "v4"}, {"Merge", "fewer vehicles", "v5"},
                {"ALNS", "optional", "v6"}, {"Plans", "your output", null}};
        int[] xs = new int[steps.length];
        for (int i = 0; i < steps.length; i++) {
            xs[i] = 40 + i * 97;
        }
        d.line("lo-dg-route", p(xs[0], 78), p(xs[xs.length - 2], 78));
        d.line("lo-dg-route lo-dg-dashed", p(xs[xs.length - 2], 78), p(xs[xs.length - 1], 78));
        for (int i = 0; i < steps.length; i++) {
            int x = xs[i];
            if (steps[i][2] != null) {
                d.add(("<circle cx=\"%d\" cy=\"78\" r=\"11\" class=\"lo-dg-ring\"/>"
                        + "<circle cx=\"%d\" cy=\"78\" r=\"8\" style=\"fill:var(--lo-%s)\"/>").formatted(x, x,
                        steps[i][2]));
            } else {
                d.add("<rect x=\"%d\" y=\"67\" width=\"22\" height=\"22\" rx=\"6\" class=\"lo-dg-depot\"/>"
                        .formatted(x - 11));
            }
            d.text(x, 46, steps[i][0], 12, "", 700, "middle");
            d.text(x, 112, steps[i][1], 11, "lo-dg-muted", null, "middle");
        }
        d.text(20, 160, "Shared by every step", 11, "lo-dg-muted", 700, "start");
        String[] shared = {"PathCostCalculation", "TrackableAssignment", "FeasibilityChecker"};
        for (int i = 0; i < shared.length; i++) {
            int x = 20 + i * 192;
            d.box(x, 172, 180, 30, "lo-dg-box", 8, null, false);
            d.text(x + 90, 192, shared[i], 11, "lo-dg-mono", null, "middle");
        }
        return d;
    }

    static Diagram acceptance() {
        Diagram d = new Diagram("acceptance", 214, "How a move is accepted",
                "A move is built on copies of the plans. It is discarded unless it is cheaper, the fleet can still be "
                        + "assigned, and your route rule accepts every route it changed. An accepted move replaces "
                        + "elements of "
                        + "your plan list.",
                "Cheap tests first: your route rule is only asked about cheaper candidates that found vehicles, and "
                        + "only "
                        + "for the routes they changed.");
        String[][] steps = {{"Copy", "the plans", null}, {"Build", "a candidate move", null},
                {"Cheaper?", "cost comparison", "v1"}, {"Vehicles?", "assignment", "v2"},
                {"Route rule?", "isRouteFeasible", "v3"}, {"Accept", "replace in list", "brand"}};
        int w = 110;
        int gap = 12;
        for (int i = 0; i < steps.length; i++) {
            int x = 20 + i * (w + gap);
            String accent = steps[i][2];
            d.box(x, 30, w, 64, "brand".equals(accent) ? "lo-dg-wash" : "lo-dg-box", 10, accent, false);
            d.text(x + w / 2.0, 60, steps[i][0], 13, "", 700, "middle");
            boolean mono = steps[i][1].equals("isRouteFeasible");
            d.text(x + w / 2.0, 79, steps[i][1], mono ? 9.6 : 10.5, "lo-dg-muted" + (mono ? " lo-dg-mono" : ""), null,
                    "middle");
            if (i < steps.length - 1) {
                d.arrow(false, p(x + w + 2, 62), p(x + w + gap - 2, 62));
            }
            if (accent != null && accent.startsWith("v")) {
                d.arrow(true, p(x + w / 2.0, 96), p(x + w / 2.0, 142));
                d.text(x + w / 2.0 + 6, 124, "no", 10.5, "lo-dg-muted");
            }
        }
        d.box(20 + 2 * (w + gap), 148, 3 * w + 2 * gap, 34, "lo-dg-box", 8, null, true);
        d.text(20 + 2 * (w + gap) + (3 * w + 2 * gap) / 2.0, 170, "discard the candidate, try the next move", 11.5,
                "lo-dg-muted", null, "middle");
        return d;
    }

    static Diagram costMatrix() {
        Diagram d = new Diagram("cost-matrix", 236, "How the cost matrix is built and shared",
                "initializeCostMatrix calls your getCostMatrix hook once with every node, stores the costs as a flat "
                        + "int array (or long when a cell overflows) and ranks the nearest neighbours of every node, "
                        + "then "
                        + "publishes both as one immutable snapshot that every algorithm reads from any thread.",
                "Built once per run with every node; read by every algorithm, from any thread.");
        d.card(20, 30, 170, 64, "getCostMatrix", "your hook", "v1", 13);
        d.arrow(false, p(192, 62), p(214, 62));
        d.box(220, 30, 196, 64, "lo-dg-box");
        d.text(230, 55, "initializeCostMatrix", 12, "lo-dg-mono", 700, "start");
        d.text(230, 76, "every node, once", 11, "lo-dg-muted");
        d.arrow(false, p(418, 52), p(440, 30), p(452, 30));
        d.arrow(false, p(418, 72), p(440, 104), p(452, 104));
        d.card(460, 4, 144, 54, "int[] or long[]", "flat, row-major", "v2", 12);
        d.card(460, 78, 144, 54, "Ranking", "per node", "v3", 12);
        d.line("lo-dg-line lo-dg-join", p(606, 31), p(628, 31), p(628, 105), p(606, 105));
        d.arrow(false, p(628, 68), p(646, 68));
        d.box(652, 26, 88, 84, "lo-dg-wash");
        d.text(696, 58, "Snapshot", 12, "", 700, "middle");
        d.text(696, 78, "immutable,", 10.5, "lo-dg-muted", null, "middle");
        d.text(696, 94, "one reference", 10.5, "lo-dg-muted", null, "middle");
        d.arrow(false, p(696, 114), p(696, 152));
        d.box(234, 160, 506, 52, "lo-dg-box", 8, null, false);
        d.text(487, 182, "Every algorithm, from any thread", 12, "", 700, "middle");
        d.text(487, 202, "calculateCost, getClosestNodes, getMedoid", 11, "lo-dg-mono lo-dg-muted", null, "middle");
        return d;
    }

    static final class Diagram {

        final String name;
        final String file;
        final int height;
        final String title;
        final String description;
        final String caption;
        final StringBuilder parts = new StringBuilder();

        Diagram(String file, int height, String title, String description, String caption) {
            this.name = "dg-" + file;
            this.file = file;
            this.height = height;
            this.title = title;
            this.description = description;
            this.caption = caption;
        }

        void add(String markup) {
            parts.append(markup);
        }

        void text(double x, double y, String value, double size, String cls, Integer weight, String anchor) {
            add("<text x=\"%s\" y=\"%s\" font-size=\"%.1f\" class=\"%s\" text-anchor=\"%s\"%s>%s</text>".formatted(
                    n(x), n(y), size * TYPE_SCALE, cls, anchor, weight == null ? "" : " font-weight=\"" + weight + "\"",
                    escape(value)));
        }

        void text(double x, double y, String value, double size, String cls) {
            text(x, y, value, size, cls, null, "start");
        }

        void bold(double x, double y, String value, double size, int weight) {
            text(x, y, value, size, "", weight, "start");
        }

        void box(double x, double y, double w, double h, String cls, double radius, String accent, boolean dashed) {
            add("<rect x=\"%s\" y=\"%s\" width=\"%s\" height=\"%s\" rx=\"%s\" class=\"%s\"%s/>".formatted(n(x), n(y),
                    n(w), n(h), n(radius), cls, dashed ? " stroke-dasharray=\"5 4\"" : ""));
            if (accent != null) {
                add("<rect x=\"%s\" y=\"%s\" width=\"%s\" height=\"4\" rx=\"2\" style=\"fill:var(--lo-%s)\"/>"
                        .formatted(n(x), n(y), n(w), accent));
            }
        }

        void box(double x, double y, double w, double h, String cls) {
            box(x, y, w, h, cls, 10, null, false);
        }

        void card(double x, double y, double w, double h, String name, String kind, String accent, double size) {
            box(x, y, w, h, "lo-dg-box", 10, accent, false);
            bold(x + 10, y + 26, name, size, 700);
            if (kind != null) {
                text(x + 10, y + 46, kind, 11, "lo-dg-muted lo-dg-mono");
            }
        }

        void arrow(boolean dashed, double[]... points) {
            add("<path d=\"%s\" class=\"lo-dg-line\" marker-end=\"url(#%s-arrow)\"%s/>".formatted(path(points), name,
                    dashed ? " stroke-dasharray=\"4 4\"" : ""));
        }

        void line(String cls, double[]... points) {
            add("<path d=\"%s\" class=\"%s\" style=\"\"/>".formatted(path(points), cls));
        }

        String render() {
            String defs =
                    ("<defs><marker id=\"%s-arrow\" viewBox=\"0 0 10 10\" refX=\"9\" refY=\"5\" markerWidth=\"7\" "
                            + "markerHeight=\"7\" orient=\"auto-start-reverse\"><path d=\"M0 0L10 5L0 10z\" "
                            + "class=\"lo-dg-head\"/></marker></defs>").formatted(name);
            String svg =
                    ("<svg class=\"lo-dg\" viewBox=\"0 0 %d %d\" role=\"img\" aria-labelledby=\"%s-title %s-desc\">"
                            + "<title id=\"%s-title\">%s</title><desc id=\"%s-desc\">%s</desc>%s%s</svg>").formatted(
                            WIDTH,
                            height, name, name, name, escape(title), name, escape(description), defs, parts);
            return "<figure class=\"lo-figure lo-diagram\">\n" + svg + "\n<figcaption>" + escape(caption)
                    + "</figcaption>\n</figure>\n";
        }
    }
}
