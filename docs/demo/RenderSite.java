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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Turns verified Java snapshots into the website's route-player data, map backgrounds and posters. Usage, from the
 * repository root (JDK 22+; the classpath provides Jackson):
 *
 * <pre>
 * java -cp "$(cat target/demo-classpath.txt)" docs/demo/RenderSite.java target/routing-demo.json target/site-demos.json
 * </pre>
 *
 * <p>Reads the README stories ({@code ExportRoutingDemo}) and the per-algorithm stories ({@code ExportSiteDemos}),
 * validates every stage independently of the library, and writes into {@code docs/assets/demos/}:
 * {@code atlas-light.png} and {@code atlas-dark.png} (the shared map without routes, the README map cropped, two
 * themes); {@code <story>.json} (stops and, per stage, the routes as SVG path data along the illustrated streets); and
 * {@code <story>.png} (a poster of the story's last stage, shown before the player starts and without JavaScript).
 */
public final class RenderSite {

    /** The map region of the README canvas, in its layout units. */
    private static final int LEFT = 20;
    private static final int TOP = 133;
    private static final int RIGHT = 740;
    private static final int BOTTOM = 588;
    private static final Map<String, int[]> CANONICAL = new TreeMap<>();
    private static final Path OUTPUT = Path.of("docs/assets/demos");

    static {
        int[][] coordinates = {{-70, 35}, {-55, 65}, {-90, 62}, {-100, 25}, {-68, 7}, {-40, 40}, {45, 55}, {75, 70},
                {100, 40}, {68, 20}, {105, 5}, {40, 5}, {-40, -45}, {-20, -80}, {10, -60}, {38, -85}, {55, -40},
                {-5, -30}};
        for (int i = 0; i < coordinates.length; i++) {
            CANONICAL.put("%02d".formatted(i + 1), coordinates[i]);
        }
    }

    private RenderSite() {
    }

    public static void main(String[] args) throws Exception {
        java.util.Locale.setDefault(java.util.Locale.ROOT);
        JsonMapper mapper = JsonMapper.builder().build();
        Atlas.Story[] readme = mapper.readValue(Files.readString(Path.of(args[0])), Atlas.Story[].class);
        Atlas.Story[] site = mapper.readValue(Files.readString(Path.of(args[1])), Atlas.Story[].class);
        List<Atlas.Stop> stops = CANONICAL.entrySet().stream()
                .map(e -> new Atlas.Stop(e.getKey(), e.getValue()[0], e.getValue()[1], null)).toList();
        Atlas.Streets streets = new Atlas.Streets(stops);
        Files.createDirectories(OUTPUT);
        Map<String, String> light = Atlas.theme("bg", Atlas.THEME.get("land"));
        Map<String, String> dark = Atlas.theme("bg", "#1b2c33", "land", "#1b2c33", "water", "#1d4250",
                "bank", "#20373e", "park", "#1e3a32", "tree", "#28483c", "building", "#26383f",
                "building_edge", "#2f444b", "road", "#3a525b", "curb", "#16252b", "muted", "#8aa0a6");
        BufferedImage lightMap = Atlas.mapBackground(light, streets);
        for (Object[] entry : new Object[][] {{"atlas-light", lightMap}, {"atlas-dark",
                Atlas.mapBackground(dark, streets)}}) {
            Path path = OUTPUT.resolve(entry[0] + ".png");
            Atlas.writePng(crop((BufferedImage) entry[1]), path, 128);
            System.out.printf("%s: %,d bytes%n", path.getFileName(), Files.size(path));
        }
        List<Atlas.Story> stories = new ArrayList<>();
        for (Atlas.Story story : readme) {
            if (story.id().equals("routing-demo")) {
                RenderReadme.validate(story);
                stories.add(new Atlas.Story("pipeline", "Improvement pipeline", null, story.stages()));
            }
        }
        for (Atlas.Story story : site) {
            validate(story);
            stories.add(story);
        }
        for (Atlas.Story story : stories) {
            Path json = OUTPUT.resolve(story.id() + ".json");
            Files.writeString(json, mapper.writeValueAsString(playerData(story, streets)) + "\n");
            Path poster = OUTPUT.resolve(story.id() + ".png");
            Atlas.writePng(poster(story, streets, light, lightMap), poster, 128);
            System.out.printf("%s: %d stages, %,d + %,d bytes%n", story.id(), story.stages().size(), Files.size(json),
                    Files.size(poster));
        }
    }

    static long manhattan(List<Atlas.Stop> stops) {
        long cost = 0;
        for (int i = 0; i + 1 < stops.size(); i++) {
            cost += Math.abs(stops.get(i).x() - stops.get(i + 1).x()) + Math.abs(
                    stops.get(i).y() - stops.get(i + 1).y());
        }
        return cost;
    }

    /** Check every stage without trusting the library: layout, costs, coverage, vehicles and capacity. */
    static void validate(Atlas.Story story) {
        for (Atlas.Stage stage : story.stages()) {
            String where = story.id() + "/" + stage.name();
            Set<String> shown = new HashSet<>();
            for (Atlas.Stop stop : stage.customers()) {
                Atlas.require(shown.add(stop.code()), where + ": duplicate stop shown");
                int[] at = CANONICAL.get(stop.code());
                Atlas.require(at != null && at[0] == stop.x() && at[1] == stop.y(), where + ": moved stop "
                        + stop.code());
            }
            List<String> served = new ArrayList<>();
            Set<String> vehicles = new HashSet<>();
            long total = 0;
            for (Atlas.Route route : stage.routes()) {
                List<Atlas.Stop> stops = route.stops();
                Atlas.Stop first = stops.getFirst();
                Atlas.Stop last = stops.getLast();
                Atlas.require(first.code().equals("O") && last.code().equals("D"), where + ": route leaves the depot");
                Atlas.require(first.x() == 0 && first.y() == 0 && last.x() == 0 && last.y() == 0, where + ": depot");
                List<Atlas.Stop> customers = stops.subList(1, stops.size() - 1);
                Atlas.require(!customers.isEmpty(), where + ": empty route");
                for (Atlas.Stop stop : customers) {
                    int[] at = CANONICAL.get(stop.code());
                    Atlas.require(at != null && at[0] == stop.x() && at[1] == stop.y(), where + ": moved stop");
                    served.add(stop.code());
                }
                Atlas.require(manhattan(stops) == route.cost(), where + ": route cost " + route.cost() + " is wrong");
                if (route.vehicle() != null) {
                    Atlas.require(vehicles.add(route.vehicle()), where + ": a vehicle is booked twice");
                    Atlas.require(customers.size() <= route.capacity(), where + ": over capacity");
                }
                total += route.cost();
            }
            Atlas.require(served.size() == new HashSet<>(served).size(), where + ": a stop is served twice");
            Atlas.require(shown.containsAll(served), where + ": a served stop is not shown");
            Atlas.require(total == stage.cost(), where + ": total cost " + stage.cost() + " is wrong");
        }
    }

    /** Ramer-Douglas-Peucker: drop points that do not change the drawn line. */
    static List<double[]> simplify(List<double[]> points, double tolerance) {
        if (points.size() < 3) {
            return points;
        }
        boolean[] keep = new boolean[points.size()];
        keep[0] = true;
        keep[points.size() - 1] = true;
        List<int[]> stack = new ArrayList<>();
        stack.add(new int[] {0, points.size() - 1});
        while (!stack.isEmpty()) {
            int[] range = stack.removeLast();
            double best = 0;
            int index = -1;
            for (int i = range[0] + 1; i < range[1]; i++) {
                double distance = Atlas.pointSegmentDistance(points.get(i), points.get(range[0]), points.get(range[1]));
                if (distance > best) {
                    best = distance;
                    index = i;
                }
            }
            if (index >= 0 && best > tolerance) {
                keep[index] = true;
                stack.add(new int[] {range[0], index});
                stack.add(new int[] {index, range[1]});
            }
        }
        List<double[]> result = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (keep[i]) {
                result.add(points.get(i));
            }
        }
        return result;
    }

    static String pathData(List<double[]> points) {
        List<double[]> simple = simplify(points, 0.25);
        StringBuilder d = new StringBuilder("M%.1f %.1f".formatted(simple.getFirst()[0], simple.getFirst()[1]));
        for (double[] p : simple.subList(1, simple.size())) {
            d.append("L%.1f %.1f".formatted(p[0], p[1]));
        }
        return d.toString();
    }

    /** Paths are computed per display key: the vehicle, or the route code while a route has no vehicle yet. */
    static String key(Atlas.Route route) {
        return route.vehicle() != null ? route.vehicle() : route.code();
    }

    static Map<String, Object> playerData(Atlas.Story story, Atlas.Streets streets) {
        Map<String, Integer> paths = new LinkedHashMap<>();
        List<Map<String, Object>> stages = new ArrayList<>();
        for (Atlas.Stage stage : story.stages()) {
            stage.routes().forEach(streets::validateRoute);
            Map<String, List<double[]>> drawn = stage.routes().isEmpty() ? Map.of()
                    : streets.displayRoutes(stage.routes(), RenderSite::key);
            Set<String> served = new HashSet<>();
            List<Map<String, Object>> routes = new ArrayList<>();
            for (Atlas.Route route : stage.routes()) {
                List<String> codes = route.stops().subList(1, route.stops().size() - 1).stream()
                        .map(Atlas.Stop::code).toList();
                served.addAll(codes);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("code", route.code());
                data.put("vehicle", route.vehicle());
                data.put("capacity", route.capacity());
                data.put("cost", route.cost());
                data.put("stops", codes);
                data.put("path", paths.computeIfAbsent(pathData(drawn.get(key(route))), k -> paths.size()));
                routes.add(data);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("name", stage.name());
            data.put("description", stage.description());
            data.put("detail", stage.detail());
            data.put("cost", stage.cost());
            data.put("shown", stage.customers().stream().map(Atlas.Stop::code).toList());
            data.put("unrouted", stage.customers().stream().map(Atlas.Stop::code).filter(c -> !served.contains(c))
                    .toList());
            data.put("routes", routes);
            stages.add(data);
        }
        Map<String, String> zones = new TreeMap<>();
        Set<String> codes = new TreeSet<>();
        for (Atlas.Stage stage : story.stages()) {
            for (Atlas.Stop stop : stage.customers()) {
                codes.add(stop.code());
                if (stop.zone() != null) {
                    zones.put(stop.code(), stop.zone());
                }
            }
        }
        Map<String, Object> stops = new LinkedHashMap<>();
        for (String code : codes) {
            double[] p = Atlas.point(CANONICAL.get(code)[0], CANONICAL.get(code)[1]);
            stops.put(code, List.of(round(p[0]), round(p[1])));
        }
        double[] depot = Atlas.point(0, 0);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", story.id());
        data.put("title", story.title());
        data.put("viewBox", List.of(LEFT, TOP, RIGHT - LEFT, BOTTOM - TOP));
        data.put("depot", List.of(round(depot[0]), round(depot[1])));
        data.put("stops", stops);
        // Stops are coloured by zone only in the zones story; the other stories ignore their zone.
        data.put("zones", story.id().equals("zones") && !zones.isEmpty() ? zones : null);
        data.put("paths", new ArrayList<>(paths.keySet()));
        data.put("stages", stages);
        return data;
    }

    static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    static BufferedImage crop(BufferedImage image) {
        return image.getSubimage(LEFT * Atlas.SCALE, TOP * Atlas.SCALE, (RIGHT - LEFT) * Atlas.SCALE,
                (BOTTOM - TOP) * Atlas.SCALE);
    }

    /** The story's last stage over the light map, at the player's resolution. */
    static BufferedImage poster(Atlas.Story story, Atlas.Streets streets, Map<String, String> theme,
            BufferedImage background) {
        Atlas.Stage stage = story.stages().getLast();
        Map<String, List<double[]>> paths = streets.displayRoutes(stage.routes(), RenderSite::key);
        // Colour routes by vehicle number; routes without a vehicle take the palette in order.
        List<String> keys = new ArrayList<>(new TreeSet<>(paths.keySet()));
        Map<String, String> colors = new LinkedHashMap<>();
        for (String key : keys) {
            int index = key.matches("V\\d+") ? Integer.parseInt(key.substring(1)) - 1 : keys.indexOf(key);
            colors.put(key, Atlas.COLORS[index % Atlas.COLORS.length]);
        }
        BufferedImage image = Atlas.over(background, Atlas.routeLayer(stage, theme, paths, colors));
        for (int i = 0; i < stage.routes().size(); i++) {
            String key = key(stage.routes().get(i));
            double[] at = Atlas.positionOnRoute(paths.get(key), (0.31 + i * .137) % 1);
            Atlas.pasteCar(image, at[0], at[1], colors.get(key), at[2], .7);
        }
        return Atlas.copy(crop(image));
    }
}
