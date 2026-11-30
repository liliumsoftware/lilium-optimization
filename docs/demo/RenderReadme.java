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

import tools.jackson.databind.json.JsonMapper;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Renders the README's Atlas animations ({@code docs/images/routing-*.gif} and their PNG stills) from the verified
 * snapshots that {@code ExportRoutingDemo} writes. Usage, from the repository root (JDK 22+ for multi-file source
 * programs; the classpath provides Jackson):
 *
 * <pre>
 * java -cp "$(cat target/demo-classpath.txt)" docs/demo/RenderReadme.java target/routing-demo.json
 * </pre>
 */
public final class RenderReadme {

    private static final int FRAMES = 26;
    private static final int TRANSITION = 4;
    private static final int DURATION = 90;
    private static final int OUT_WIDTH = 1000;
    private static final int OUT_HEIGHT = 600;

    private RenderReadme() {
    }

    public static void main(String[] args) throws Exception {
        java.util.Locale.setDefault(java.util.Locale.ROOT);
        Atlas.Story[] stories = JsonMapper.builder().build().readValue(Files.readString(Path.of(args[0])),
                Atlas.Story[].class);
        Map<String, Atlas.Stop> customers = new LinkedHashMap<>();
        for (Atlas.Story story : stories) {
            for (Atlas.Stage stage : story.stages()) {
                stage.customers().forEach(stop -> customers.putIfAbsent(stop.code(), stop));
            }
        }
        Atlas.Streets streets = new Atlas.Streets(new ArrayList<>(customers.values()));
        Path output = Path.of(args.length > 1 ? args[1] : "docs/images");
        Files.createDirectories(output);
        for (Atlas.Story story : stories) {
            validate(story);
            generate(story, streets, output);
        }
    }

    /** Independently check costs, customers, coordinates, vehicles and capacity before rendering. */
    static void validate(Atlas.Story story) {
        long previous = Long.MAX_VALUE;
        Map<String, int[]> coordinates = new HashMap<>();
        for (int index = 0; index < story.stages().size(); index++) {
            Atlas.Stage stage = story.stages().get(index);
            Set<String> required = new HashSet<>();
            for (Atlas.Stop stop : stage.customers()) {
                Atlas.require(required.add(stop.code()), "duplicate customer " + stop.code());
                int[] location = coordinates.computeIfAbsent(stop.code(), k -> new int[] {stop.x(), stop.y()});
                Atlas.require(location[0] == stop.x() && location[1] == stop.y(), "a customer moved");
            }
            if (stage.routes().isEmpty()) {
                Atlas.require(story.id().equals("routing-construction") && index == 0 && stage.cost() == 0,
                        "only the first construction stage may have no routes");
                continue;
            }
            List<String> codes = new ArrayList<>();
            Set<String> vehicles = new HashSet<>();
            long total = 0;
            for (Atlas.Route route : stage.routes()) {
                List<Atlas.Stop> stops = route.stops();
                Atlas.Stop first = stops.getFirst();
                Atlas.Stop last = stops.getLast();
                Atlas.require(first.code().equals("O") && last.code().equals("D"), "a route must use the depot");
                Atlas.require(first.x() == 0 && first.y() == 0 && last.x() == 0 && last.y() == 0, "depot moved");
                Atlas.require(stops.size() - 2 > 0 && stops.size() - 2 <= route.capacity(), "capacity exceeded");
                long cost = 0;
                for (int i = 0; i + 1 < stops.size(); i++) {
                    cost += Math.abs(stops.get(i).x() - stops.get(i + 1).x())
                            + Math.abs(stops.get(i).y() - stops.get(i + 1).y());
                }
                for (Atlas.Stop stop : stops.subList(1, stops.size() - 1)) {
                    int[] location = coordinates.get(stop.code());
                    Atlas.require(location != null && location[0] == stop.x() && location[1] == stop.y(),
                            "a routed stop moved: " + stop.code());
                    codes.add(stop.code());
                }
                Atlas.require(cost == route.cost(), "wrong route cost for " + route.vehicle());
                Atlas.require(vehicles.add(route.vehicle()), "a vehicle is booked twice");
                total += cost;
            }
            Atlas.require(new HashSet<>(codes).equals(required) && codes.size() == required.size(),
                    "every customer must be served exactly once");
            Atlas.require(total == stage.cost(), "wrong total cost");
            if (story.id().equals("routing-demo")) {
                Set<String> all = new HashSet<>();
                for (int i = 1; i <= 18; i++) {
                    all.add("%02d".formatted(i));
                }
                Atlas.require(required.equals(all), "the improvement demo serves all eighteen stops");
                Atlas.require(stage.cost() < previous, "every improvement stage must lower the cost");
                previous = stage.cost();
            }
        }
    }

    static Map<String, String> colors(Atlas.Stage stage) {
        Map<String, String> colors = new HashMap<>();
        for (Atlas.Route route : stage.routes()) {
            colors.put(route.vehicle(), Atlas.COLORS[Integer.parseInt(route.vehicle().substring(1)) - 1]);
        }
        return colors;
    }

    static BufferedImage furniture(Atlas.Story story, int index, Map<String, String> theme) {
        Atlas.Stage stage = story.stages().get(index);
        BufferedImage layer = Atlas.image(Atlas.WIDTH * Atlas.SCALE, Atlas.HEIGHT * Atlas.SCALE);
        Atlas.Canvas c = new Atlas.Canvas(layer);
        c.text(34, 22, "LILIUM  /  ROUTE OPTIMIZATION", 10, theme.get("muted"), true, "la");
        boolean improvement = story.id().equals("routing-demo");
        String title = improvement ? "Every stop. A smarter way there." : "From delivery stops to dispatch.";
        String subtitle = improvement ? "18 stops  /  Five improvement heuristics  /  One continuous run"
                : "13 initial stops  /  Five new requests  /  Same three vehicles";
        c.text(32, 49, title, 30, theme.get("ink"), true, "la");
        c.text(34, 96, subtitle, 13, theme.get("muted"));
        c.box(763, 133, 1070, 588, theme.get("card"), 20, theme.get("border"), 1);
        c.text(786, 155, "%02d  /  %02d".formatted(index + 1, story.stages().size()), 11, theme.get("muted"));
        c.text(786, 185, stage.name(), 22, theme.get("ink"), true, "la");
        c.text(786, 224, stage.description(), 11, theme.get("muted"));
        c.text(786, 244, stage.detail(), 11, theme.get("muted"));
        c.line(new double[][] {{786, 277}, {1047, 277}}, theme.get("border"), 1);
        c.text(786, 295, "TOTAL ROUTE COST", 10, theme.get("muted"), true, "la");
        c.text(782, 315, stage.routes().isEmpty() ? "—" : "%,d".formatted(stage.cost()), 44, theme.get("ink"), true,
                "la");
        String badge;
        if (improvement) {
            double percent = 100 * (1 - (double) stage.cost() / story.stages().getFirst().cost());
            badge = index == 0 ? "Feasible starting plans" : "%.0f%% lower than starting cost".formatted(percent);
        } else {
            badge = List.of("13 stops awaiting construction", "13 stops planned on three routes",
                    "5 new stops · same three vehicles").get(index);
        }
        c.box(786, 379, 1047, 407, theme.get("badge"), 7);
        c.text(916, 393, badge, 11, theme.get("accent"), true, "mm");
        for (int i = 0; i < stage.routes().size(); i++) {
            Atlas.Route route = stage.routes().get(i);
            String color = Atlas.COLORS[Integer.parseInt(route.vehicle().substring(1)) - 1];
            double y = 427 + i * 23;
            c.box(786, y + 2, 790, y + 15, color, 2);
            Atlas.pasteCar(layer, 809, y + 8, color, 0, .52);
            c.text(830, y + 1, "%s   %d/%d stops".formatted(route.vehicle(), route.stops().size() - 2,
                    route.capacity()), 11, theme.get("muted"));
            c.text(1046, y + 1, "%,d".formatted(route.cost()), 12, theme.get("ink"), true, "ra");
        }
        if (stage.routes().isEmpty()) {
            for (int i = 0; i < 3; i++) {
                Atlas.pasteCar(layer, 815 + i * 88, 446, Atlas.COLORS[i], 0, .85);
            }
            c.text(786, 483, "Three vehicles ready at the depot.", 11, theme.get("muted"));
        }
        int served = stage.routes().stream().mapToInt(route -> route.stops().size() - 2).sum();
        c.text(785, 567, "%d/%d served".formatted(served, stage.customers().size()), 10, theme.get("muted"));
        c.text(1047, 567, "%d vehicles".formatted(stage.routes().size()), 10, theme.get("muted"), false, "ra");
        // A compact stepper keeps motion/progress legible without a pause at stage boundaries.
        double stepWidth = 1044.0 / story.stages().size();
        for (int i = 0; i < story.stages().size(); i++) {
            String label = story.stages().get(i).name().replace("Cheapest insertion", "Insertion");
            double x = 34 + i * stepWidth;
            c.box(x, 613, x + stepWidth - 12, 616, i < index ? theme.get("accent") : theme.get("border"), 1);
            c.text(x, 630, label, 10, i == index ? theme.get("ink") : theme.get("muted"), i == index, "la");
        }
        return layer;
    }

    static BufferedImage frame(BufferedImage background, BufferedImage layer, BufferedImage panel,
            Atlas.Stage stage, Map<String, List<double[]>> paths, Map<String, String> theme, int index,
            double progress, double phase, int stepCount) {
        BufferedImage overlay = Atlas.copy(layer);
        for (int i = 0; i < stage.routes().size(); i++) {
            Atlas.Route route = stage.routes().get(i);
            double[] at = Atlas.positionOnRoute(paths.get(route.vehicle()), (phase + i * .137) % 1);
            Atlas.pasteCar(overlay, at[0], at[1], Atlas.COLORS[Integer.parseInt(route.vehicle().substring(1)) - 1],
                    at[2], .70);
        }
        BufferedImage result = Atlas.over(background, overlay, panel);
        Atlas.Canvas c = new Atlas.Canvas(result);
        double stepWidth = 1044.0 / stepCount;
        double x = 34 + index * stepWidth;
        c.box(x, 613, x + Math.max(2, (stepWidth - 12) * progress), 616, theme.get("accent"), 1);
        return Atlas.resize(result, OUT_WIDTH, OUT_HEIGHT);
    }

    /** 112 colours from the stills plus reserved tints of every vehicle colour, shared by all frames. */
    static Atlas.Palette palette(List<BufferedImage> stills) {
        List<int[]> pixels = stills.stream().map(Atlas::rgb).toList();
        List<Integer> colors = new ArrayList<>(Atlas.medianCut(pixels, 112));
        for (String color : Atlas.COLORS) {
            for (double amount : new double[] {-.3, 0, .12, .35, .55, .75, .9, .94}) {
                colors.add(Atlas.tint(color, amount).getRGB() & 0xffffff);
            }
        }
        return new Atlas.Palette(colors);
    }

    static void generate(Atlas.Story story, Atlas.Streets streets, Path output) throws Exception {
        Map<String, String> theme = Atlas.THEME;
        int count = story.stages().size();
        List<Map<String, List<double[]>>> paths = new ArrayList<>();
        for (Atlas.Stage stage : story.stages()) {
            stage.routes().forEach(streets::validateRoute);
            paths.add(stage.routes().isEmpty() ? Map.of()
                    : streets.displayRoutes(stage.routes(), Atlas.Route::vehicle));
        }
        BufferedImage background = Atlas.mapBackground(theme, streets);
        List<BufferedImage> layers = new ArrayList<>();
        List<BufferedImage> panels = new ArrayList<>();
        List<BufferedImage> stills = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Atlas.Stage stage = story.stages().get(i);
            layers.add(Atlas.routeLayer(stage, theme, paths.get(i), colors(stage)));
            panels.add(furniture(story, i, theme));
            stills.add(frame(background, layers.get(i), panels.get(i), stage, paths.get(i), theme, i, .5, .44,
                    count));
        }
        Atlas.writePng(stills.getLast(), output.resolve(story.id() + ".png"), 255);
        Atlas.Palette palette = palette(stills);
        List<byte[]> frames = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Atlas.Stage stage = story.stages().get(i);
            for (int tick = 0; tick < FRAMES; tick++) {
                double phase = ((i * (FRAMES + TRANSITION) + tick) * .012) % 1;
                frames.add(palette.map(Atlas.rgb(frame(background, layers.get(i), panels.get(i), stage, paths.get(i),
                        theme, i, (tick + 1.0) / FRAMES, phase, count))));
            }
            int following = (i + 1) % count;
            for (int tick = 0; tick < TRANSITION; tick++) {
                double alpha = (tick + 1.0) / (TRANSITION + 1);
                alpha = alpha * alpha * (3 - 2 * alpha);
                double phase = ((i * (FRAMES + TRANSITION) + FRAMES + tick) * .012) % 1;
                int[] before = Atlas.rgb(frame(background, layers.get(i), panels.get(i), stage, paths.get(i), theme,
                        i, 1, phase, count));
                int[] after = Atlas.rgb(frame(background, layers.get(following), panels.get(following),
                        story.stages().get(following), paths.get(following), theme, following, 0, phase, count));
                frames.add(palette.map(blend(before, after, alpha)));
            }
        }
        Path gif = output.resolve(story.id() + ".gif");
        Atlas.writeGif(frames, OUT_WIDTH, OUT_HEIGHT, palette, DURATION, gif);
        System.out.printf("%s: %,d bytes / %d frames / %.1f seconds%n", gif.getFileName(), Files.size(gif),
                frames.size(), frames.size() * DURATION / 1000.0);
    }

    static int[] blend(int[] a, int[] b, double alpha) {
        int[] result = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            int r = (int) Math.round(((a[i] >> 16) & 255) * (1 - alpha) + ((b[i] >> 16) & 255) * alpha);
            int g = (int) Math.round(((a[i] >> 8) & 255) * (1 - alpha) + ((b[i] >> 8) & 255) * alpha);
            int bl = (int) Math.round((a[i] & 255) * (1 - alpha) + (b[i] & 255) * alpha);
            result[i] = r << 16 | g << 8 | bl;
        }
        return result;
    }
}
