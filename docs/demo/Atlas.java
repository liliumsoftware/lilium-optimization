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

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeSet;

/**
 * The "Atlas" artwork shared by the README animations ({@code RenderReadme}) and the website ({@code RenderSite}):
 * one fixed illustrative street network over the eighteen demo stops, the map drawn under it, route overlays, the
 * sedan sprite, and the image utilities both need (resampling, palette quantization, GIF and indexed PNG writers).
 *
 * <p>Everything is drawn with Java2D at twice the layout size and filtered down. The building layout uses a
 * Mersenne Twister seeded like the original Python renderer, so the map stays the same picture.
 * Run the tools with JDK 22+, which launches multi-file source programs ({@code java docs/demo/RenderReadme.java}).
 */
public final class Atlas {

    public static final int WIDTH = 1100;
    public static final int HEIGHT = 660;
    public static final int SCALE = 2;
    public static final String[] COLORS = {"#3067ed", "#e47536", "#079e95", "#9663d7", "#cf4474", "#66832f"};
    /** The README theme; the website uses copies with other surfaces. */
    public static final Map<String, String> THEME = Map.ofEntries(
            Map.entry("bg", "#f3f5f2"), Map.entry("land", "#eaf0e8"), Map.entry("water", "#c9dfe3"),
            Map.entry("bank", "#dbe9df"), Map.entry("park", "#dce8d7"), Map.entry("tree", "#bccfb7"),
            Map.entry("building", "#e0e2da"), Map.entry("building_edge", "#ccd3ca"), Map.entry("road", "#ffffff"),
            Map.entry("curb", "#d1d9d2"), Map.entry("ink", "#1e333d"), Map.entry("muted", "#75858b"),
            Map.entry("card", "#ffffff"), Map.entry("border", "#e1e8e3"), Map.entry("accent", "#227b66"),
            Map.entry("badge", "#e5f2e8"));
    private static final Map<String, Font> FONTS = new HashMap<>();

    // ------------------------------------------------------------------ data (the JSON the exporters write)
    private static final Map<String, BufferedImage> CARS = new HashMap<>();

    private Atlas() {
    }

    public static Map<String, String> theme(String... overrides) {
        Map<String, String> theme = new HashMap<>(THEME);
        for (int i = 0; i < overrides.length; i += 2) {
            theme.put(overrides[i], overrides[i + 1]);
        }
        return theme;
    }

    /** Fixed overhead projection shared by every picture. */
    public static double[] point(double x, double y) {
        return new double[] {362 + 2.55 * x + 0.1 * y, 347 - 1.92 * y};
    }

    public static double[] xy(Stop stop) {
        return point(stop.x(), stop.y());
    }

    // ------------------------------------------------------------------ geometry

    static double dist(double[] a, double[] b) {
        return Math.hypot(a[0] - b[0], a[1] - b[1]);
    }

    /** A smooth street segment through neighbouring junctions (Catmull-Rom). */
    static List<double[]> spline(List<double[]> points, int index, int steps) {
        double[] p0 = points.get(Math.max(0, index - 1));
        double[] p1 = points.get(index);
        double[] p2 = points.get(index + 1);
        double[] p3 = points.get(Math.min(points.size() - 1, index + 2));
        List<double[]> result = new ArrayList<>();
        for (int step = 0; step <= steps; step++) {
            double t = (double) step / steps;
            double[] p = new double[2];
            for (int k = 0; k < 2; k++) {
                double a = p0[k];
                double b = p1[k];
                double c = p2[k];
                double d = p3[k];
                p[k] = 0.5 * ((2 * b) + (-a + c) * t + (2 * a - 5 * b + 4 * c - d) * t * t
                        + (-a + 3 * b - 3 * c + d) * t * t * t);
            }
            result.add(p);
        }
        return result;
    }

    static List<double[]> smooth(List<double[]> points, boolean closed) {
        List<double[]> padded = new ArrayList<>();
        int count;
        if (closed) {
            padded.add(points.getLast());
            padded.addAll(points);
            padded.addAll(points.subList(0, 2));
            count = points.size();
        } else {
            padded.add(points.getFirst());
            padded.addAll(points);
            padded.add(points.getLast());
            count = points.size() - 1;
        }
        List<double[]> result = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            result.addAll(spline(padded, i, 16));
        }
        return result;
    }

    static List<double[]> roundedPath(List<double[]> input, double radius) {
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < input.size(); i++) {
            if (i == 0 || dist(input.get(i), input.get(i - 1)) > 0.01) {
                points.add(input.get(i));
            }
        }
        if (points.size() < 3) {
            return points;
        }
        List<double[]> result = new ArrayList<>();
        result.add(points.getFirst());
        for (int i = 0; i + 2 < points.size(); i++) {
            double[] a = points.get(i);
            double[] b = points.get(i + 1);
            double[] c = points.get(i + 2);
            double before = dist(a, b);
            double after = dist(b, c);
            if (Math.min(before, after) < 0.01) {
                continue;
            }
            double r = Math.min(radius, Math.min(before / 3, after / 3));
            double[] start = {b[0] + (a[0] - b[0]) * r / before, b[1] + (a[1] - b[1]) * r / before};
            double[] end = {b[0] + (c[0] - b[0]) * r / after, b[1] + (c[1] - b[1]) * r / after};
            result.add(start);
            for (int tick = 1; tick < 5; tick++) {
                double t = tick / 4.0;
                result.add(new double[] {
                        (1 - t) * (1 - t) * start[0] + 2 * (1 - t) * t * b[0] + t * t * end[0],
                        (1 - t) * (1 - t) * start[1] + 2 * (1 - t) * t * b[1] + t * t * end[1]});
            }
        }
        result.add(points.getLast());
        return result;
    }

    static double pointSegmentDistance(double[] p, double[] a, double[] b) {
        double dx = b[0] - a[0];
        double dy = b[1] - a[1];
        double norm = dx * dx + dy * dy;
        double t = norm == 0 ? 0 : Math.max(0, Math.min(1, ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / norm));
        return dist(p, new double[] {a[0] + t * dx, a[1] + t * dy});
    }

    /** Position and heading (degrees) at {@code fraction} of the length of a polyline. */
    public static double[] positionOnRoute(List<double[]> points, double fraction) {
        double total = 0;
        for (int i = 0; i + 1 < points.size(); i++) {
            total += dist(points.get(i), points.get(i + 1));
        }
        double remaining = total * fraction;
        for (int i = 0; i + 1 < points.size(); i++) {
            double[] a = points.get(i);
            double[] b = points.get(i + 1);
            double length = dist(a, b);
            if (remaining <= length && length > 0) {
                double ratio = remaining / length;
                return new double[] {a[0] + (b[0] - a[0]) * ratio, a[1] + (b[1] - a[1]) * ratio,
                        Math.toDegrees(Math.atan2(b[1] - a[1], b[0] - a[0]))};
            }
            remaining -= length;
        }
        double[] last = points.getLast();
        return new double[] {last[0], last[1], 0};
    }

    public static Color color(String hex) {
        return new Color(Integer.parseInt(hex.substring(1), 16));
    }

    /** Lighten ({@code amount > 0}) or darken ({@code amount < 0}) a colour, as the original renderer did. */
    public static Color tint(String hex, double amount) {
        Color c = color(hex);
        int[] rgb = {c.getRed(), c.getGreen(), c.getBlue()};
        for (int i = 0; i < 3; i++) {
            rgb[i] = (int) Math.round(rgb[i] + (amount > 0 ? 255 - rgb[i] : rgb[i]) * amount);
        }
        return new Color(rgb[0], rgb[1], rgb[2]);
    }

    // ------------------------------------------------------------------ colours and drawing

    static Font font(double size, boolean bold) {
        return FONTS.computeIfAbsent(size + "/" + bold, key -> {
            if (!Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
                    .contains("DejaVu Sans")) {
                throw new IllegalStateException("Install the DejaVu Sans fonts (regular and bold)");
            }
            return new Font("DejaVu Sans", bold ? Font.BOLD : Font.PLAIN, 1).deriveFont((float) (size * SCALE));
        });
    }

    public static BufferedImage image(int width, int height) {
        return new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
    }

    /** The map without routes: land, river, parks, buildings, roads, district labels and a north arrow. */
    public static BufferedImage mapBackground(Map<String, String> theme, Streets streets) {
        BufferedImage image = image(WIDTH * SCALE, HEIGHT * SCALE);
        Canvas c = new Canvas(image);
        c.box(0, 0, WIDTH, HEIGHT, theme.get("bg"), 0);
        // The map is a continuous cartographic surface, not a floating toy island.
        c.box(20, 133, 740, 588, theme.get("land"), 24);
        List<double[]> river = smooth(List.of(new double[] {38, 140}, new double[] {73, 206},
                new double[] {35, 289}, new double[] {45, 367}, new double[] {29, 444}, new double[] {47, 505},
                new double[] {22, 582}), false);
        c.line(river, theme.get("bank"), 30);
        c.line(river, theme.get("water"), 23);
        // Soft, irregular park contours with fine paths and tree canopies.
        double[][] parks = {{-72, 42, 21, 23}, {72, 39, 20, 24}, {6, -62, 23, 18}, {-8, 56, 16, 11}};
        for (double[] park : parks) {
            double cx = park[0];
            double cy = park[1];
            double rx = park[2];
            double ry = park[3];
            List<double[]> outline = new ArrayList<>();
            for (int i = 0; i < 80; i++) {
                double t = i * 2 * Math.PI / 80;
                outline.add(point(cx + rx * Math.cos(t) * (1 + 0.15 * Math.sin(3 * t)),
                        cy + ry * Math.sin(t) * (1 + 0.18 * Math.cos(2 * t))));
            }
            c.polygon(outline, theme.get("park"));
            c.line(smooth(List.of(point(cx - rx * .65, cy - ry * .6), point(cx, cy + 2),
                    point(cx + rx * .7, cy + ry * .45)), false), theme.get("bank"), 2);
            for (int i = 0; i < 8; i++) {
                double[] p = point(cx + rx * .66 * Math.sin(i * 2.4), cy + ry * .64 * Math.cos(i * 2.4));
                c.circle(p[0], p[1], 2.5 + i % 3, theme.get("tree"));
            }
        }
        // Small building footprints follow nearby streets, with varied setbacks and orientations.
        MersenneTwister rng = new MersenneTwister(42);
        List<double[]> placed = new ArrayList<>();
        for (int n = 0; n < 210; n++) {
            double x = rng.uniform(92, 690);
            double y = rng.uniform(170, 553);
            double[] at = {x, y};
            double[] road = streets.nearestRoad(at);
            if (!(12 < road[0] && road[0] < 32) || placed.stream().anyMatch(p -> dist(at, p) < 16)) {
                continue;
            }
            if (streets.stops.stream().anyMatch(stop -> dist(at, xy(stop)) < 18)) {
                continue;
            }
            double w = rng.uniform(5, 10);
            double h = rng.uniform(3, 6);
            double angle = road[1];
            List<double[]> polygon = new ArrayList<>();
            for (double[] d : new double[][] {{-w, -h}, {w, -h}, {w, h}, {-w, h}}) {
                polygon.add(new double[] {x + d[0] * Math.cos(angle) - d[1] * Math.sin(angle),
                        y + d[0] * Math.sin(angle) + d[1] * Math.cos(angle)});
            }
            c.polygon(polygon, theme.get("building"));
            List<double[]> ring = new ArrayList<>(polygon);
            ring.add(polygon.getFirst());
            c.line(ring, theme.get("building_edge"), .6);
            placed.add(at);
        }
        // Inactive roads stay quiet beneath the saturated route overlays.
        for (Streets.Road road : streets.roads) {
            c.line(road.geometry(), theme.get("curb"), road.width() * .7 + 2);
        }
        for (Streets.Road road : streets.roads) {
            c.line(road.geometry(), theme.get("road"), road.width() * .7);
        }
        // Subtle labels and orientation cues give the map a cartographic hierarchy.
        c.text(152, 159, "WEST GARDENS", 8, theme.get("muted"));
        c.text(516, 163, "EAST BANK", 8, theme.get("muted"));
        c.text(249, 549, "SOUTH QUARTER", 8, theme.get("muted"));
        c.text(708, 160, "N", 9, theme.get("muted"), true, "mm");
        c.line(new double[][] {{708, 173}, {708, 188}}, theme.get("muted"), 1);
        c.polygon(new double[][] {{708, 171}, {705, 178}, {711, 178}}, theme.get("muted"));
        // Everything outside the map's rounded frame is page background.
        BufferedImage clipped = image(image.getWidth(), image.getHeight());
        Graphics2D g = clipped.createGraphics();
        g.setColor(color(theme.get("bg")));
        g.fillRect(0, 0, clipped.getWidth(), clipped.getHeight());
        g.setClip(new RoundRectangle2D.Double(40, 266, 1440, 910, 96, 96));
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return clipped;
    }

    /** Route overlays, stop markers and the depot for one plan set; {@code colors} maps a route to its colour. */
    public static BufferedImage routeLayer(Stage stage, Map<String, String> theme,
            Map<String, List<double[]>> paths, Map<String, String> colors) {
        BufferedImage layer = image(WIDTH * SCALE, HEIGHT * SCALE);
        Canvas c = new Canvas(layer);
        for (List<double[]> path : paths.values()) {
            c.line(path, theme.get("bg"), 6.8);
        }
        for (Map.Entry<String, List<double[]>> entry : paths.entrySet()) {
            c.line(entry.getValue(), colors.get(entry.getKey()), 4.1);
        }
        Map<String, String> assigned = new HashMap<>();
        for (Route route : stage.routes()) {
            String id = route.vehicle() != null ? route.vehicle() : route.code();
            for (Stop stop : route.stops().subList(1, route.stops().size() - 1)) {
                assigned.put(stop.code(), colors.get(id));
            }
        }
        for (Stop stop : stage.customers()) {
            double[] p = xy(stop);
            c.circle(p[0], p[1], 11.3, theme.get("card"));
            c.circle(p[0], p[1], 9, assigned.getOrDefault(stop.code(), theme.get("muted")));
            c.text(p[0], p[1], stop.code(), 9, "#ffffff", true, "mm");
        }
        double[] depot = point(0, 0);
        double x = depot[0];
        double y = depot[1];
        c.box(x - 16, y - 16, x + 16, y + 16, theme.get("card"), 8, theme.get("border"), 1);
        c.box(x - 10, y - 8, x + 10, y + 10, theme.get("ink"), 2);
        c.polygon(new double[][] {{x - 12, y - 7}, {x, y - 15}, {x + 12, y - 7}}, theme.get("ink"));
        c.box(x - 3, y + 1, x + 3, y + 10, theme.get("card"), 1);
        return layer;
    }

    /** A slim sedan with a sculpted silhouette, panoramic glass and restrained paintwork, rotated clockwise. */
    static BufferedImage car(String hex, int angle) {
        return CARS.computeIfAbsent(hex + "@" + angle, k -> {
            BufferedImage sprite = image(58 * SCALE, 34 * SCALE);
            Canvas c = new Canvas(sprite);
            c.ellipse(7, 11, 54, 30, new Color(15, 28, 34, 60));
            for (int x : new int[] {13, 37}) {
                c.box(x, 6, x + 6, 10, "#263b38", 1);
                c.box(x, 23, x + 6, 27, "#263b38", 1);
            }
            List<double[]> hull = List.of(new double[] {8, 11}, new double[] {13, 8}, new double[] {39, 8},
                    new double[] {46, 10}, new double[] {50, 14}, new double[] {50, 20}, new double[] {46, 23},
                    new double[] {39, 25}, new double[] {13, 25}, new double[] {8, 22});
            List<double[]> ring = new ArrayList<>();
            ring.add(hull.getLast());
            ring.addAll(hull);
            ring.addAll(hull.subList(0, 2));
            List<double[]> rounded = roundedPath(ring, 3);
            List<double[]> contour = rounded.subList(3, rounded.size() - 3);
            c.polygon(contour.stream().map(p -> new double[] {p[0], p[1] + 1.2}).toList(), tint(hex, -0.3));
            c.polygon(contour, tint(hex, 0.12));
            c.polygon(new double[][] {{17, 10}, {32, 10}, {39, 12}, {40, 21}, {32, 23}, {17, 23}, {14, 20},
                    {14, 13}}, "#253d3a");
            c.box(21, 11, 32, 22, tint(hex, 0.35), 2);
            c.line(new double[][] {{17, 11}, {19, 11}, {19, 22}}, "#b7ceca", 0.6);
            c.line(new double[][] {{35, 12}, {37, 13}, {37, 20}}, "#9ebdbb", 0.6);
            c.line(new double[][] {{12, 9}, {39, 9}, {45, 11}}, "#ffffff", 0.7);
            c.line(new double[][] {{43, 13}, {47, 14}}, "#ffffff", 0.8);
            c.line(new double[][] {{43, 21}, {47, 20}}, "#ffffff", 0.8);
            c.line(new double[][] {{9, 12}, {9, 15}}, "#ba695d", 0.8);
            c.line(new double[][] {{9, 20}, {9, 22}}, "#ba695d", 0.8);
            return rotate(sprite, angle);
        });
    }

    static BufferedImage rotate(BufferedImage sprite, double degrees) {
        double theta = Math.toRadians(degrees);
        double sin = Math.abs(Math.sin(theta));
        double cos = Math.abs(Math.cos(theta));
        int w = sprite.getWidth();
        int h = sprite.getHeight();
        int nw = (int) Math.ceil(w * cos + h * sin);
        int nh = (int) Math.ceil(w * sin + h * cos);
        BufferedImage result = image(nw, nh);
        Graphics2D g = result.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        AffineTransform transform = new AffineTransform();
        transform.translate(nw / 2.0, nh / 2.0);
        transform.rotate(theta);
        transform.translate(-w / 2.0, -h / 2.0);
        g.drawImage(sprite, transform, null);
        g.dispose();
        return result;
    }

    // ------------------------------------------------------------------ the street network

    /** Paste the sedan centred on a layout position, heading {@code angle} degrees, scaled by {@code scale}. */
    public static void pasteCar(BufferedImage target, double x, double y, String hex, double angle, double scale) {
        BufferedImage sprite = car(hex, (int) (Math.round(angle / 5) * 5));
        if (scale != 1) {
            sprite = resize(sprite, (int) Math.round(sprite.getWidth() * scale),
                    (int) Math.round(sprite.getHeight() * scale));
        }
        new Canvas(target).paste(sprite, (int) Math.round(x * SCALE - sprite.getWidth() / 2.0),
                (int) Math.round(y * SCALE - sprite.getHeight() / 2.0));
    }

    // ------------------------------------------------------------------ the map and its overlays

    /** Composite {@code top} over {@code bottom} into a new image. */
    public static BufferedImage over(BufferedImage bottom, BufferedImage... tops) {
        BufferedImage result = image(bottom.getWidth(), bottom.getHeight());
        Graphics2D g = result.createGraphics();
        g.drawImage(bottom, 0, 0, null);
        for (BufferedImage top : tops) {
            g.drawImage(top, 0, 0, null);
        }
        g.dispose();
        return result;
    }

    public static BufferedImage copy(BufferedImage source) {
        return over(source);
    }

    /** High-quality resampling (separable Lanczos-3 on premultiplied ARGB). */
    public static BufferedImage resize(BufferedImage source, int width, int height) {
        int sw = source.getWidth();
        int sh = source.getHeight();
        int[] pixels = source.getRGB(0, 0, sw, sh, null, 0, sw);
        double[][] planes = new double[4][sw * sh];
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            double a = (p >>> 24) / 255.0;
            planes[3][i] = a * 255;
            planes[0][i] = ((p >> 16) & 255) * a;
            planes[1][i] = ((p >> 8) & 255) * a;
            planes[2][i] = (p & 255) * a;
        }
        Filter horizontal = filter(sw, width);
        Filter vertical = filter(sh, height);
        double[][] mid = new double[4][width * sh];
        for (int ch = 0; ch < 4; ch++) {
            for (int y = 0; y < sh; y++) {
                for (int x = 0; x < width; x++) {
                    double sum = 0;
                    for (int k = 0; k < horizontal.index[x].length; k++) {
                        sum += planes[ch][y * sw + horizontal.index[x][k]] * horizontal.weight[x][k];
                    }
                    mid[ch][y * width + x] = sum;
                }
            }
        }
        int[] out = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double[] v = new double[4];
                for (int ch = 0; ch < 4; ch++) {
                    double sum = 0;
                    for (int k = 0; k < vertical.index[y].length; k++) {
                        sum += mid[ch][vertical.index[y][k] * width + x] * vertical.weight[y][k];
                    }
                    v[ch] = sum;
                }
                int a = clamp(v[3]);
                double scale = a == 0 ? 0 : 255.0 / a;
                out[y * width + x] = (a << 24) | (clamp(v[0] * scale) << 16) | (clamp(v[1] * scale) << 8)
                        | clamp(v[2] * scale);
            }
        }
        BufferedImage result = image(width, height);
        result.setRGB(0, 0, width, height, out, 0, width);
        return result;
    }

    private static Filter filter(int from, int to) {
        double scale = (double) to / from;
        double support = scale < 1 ? 3 / scale : 3;
        int[][] index = new int[to][];
        double[][] weight = new double[to][];
        for (int i = 0; i < to; i++) {
            double center = (i + 0.5) / scale - 0.5;
            int lo = (int) Math.floor(center - support);
            int hi = (int) Math.ceil(center + support);
            List<Integer> idx = new ArrayList<>();
            List<Double> w = new ArrayList<>();
            double total = 0;
            for (int j = lo; j <= hi; j++) {
                double x = (j - center) * Math.min(1, scale);
                double value = lanczos(x);
                if (value == 0) {
                    continue;
                }
                idx.add(Math.max(0, Math.min(from - 1, j)));
                w.add(value);
                total += value;
            }
            index[i] = idx.stream().mapToInt(Integer::intValue).toArray();
            double sum = total;
            weight[i] = w.stream().mapToDouble(v -> v / sum).toArray();
        }
        return new Filter(index, weight);
    }

    private static double lanczos(double x) {
        if (x == 0) {
            return 1;
        }
        if (Math.abs(x) >= 3) {
            return 0;
        }
        double px = Math.PI * x;
        return 3 * Math.sin(px) * Math.sin(px / 3) / (px * px);
    }

    private static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    // ------------------------------------------------------------------ image utilities

    /** Opaque RGB pixels of an image (alpha dropped onto the pixel itself). */
    public static int[] rgb(BufferedImage image) {
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] &= 0xffffff;
        }
        return pixels;
    }

    /**
     * Median-cut quantization: {@code count} representative colours of the given pixels, weighted by frequency.
     */
    public static List<Integer> medianCut(List<int[]> images, int count) {
        Map<Integer, Integer> histogram = new HashMap<>();
        for (int[] pixels : images) {
            for (int p : pixels) {
                histogram.merge(p, 1, Integer::sum);
            }
        }
        int[] colors = histogram.keySet().stream().mapToInt(Integer::intValue).toArray();
        List<int[]> boxes = new ArrayList<>();
        boxes.add(colors);
        while (boxes.size() < count) {
            int best = -1;
            long bestScore = -1;
            for (int i = 0; i < boxes.size(); i++) {
                int[] box = boxes.get(i);
                if (box.length < 2) {
                    continue;
                }
                long weight = 0;
                for (int c : box) {
                    weight += histogram.get(c);
                }
                long score = weight * range(box)[1];
                if (score > bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            if (best < 0) {
                break;
            }
            int[] box = boxes.remove(best);
            int channel = range(box)[0];
            int shift = 16 - 8 * channel;
            Integer[] sorted = Arrays.stream(box).boxed().toArray(Integer[]::new);
            Arrays.sort(sorted, Comparator.comparingInt(c -> (c >> shift) & 255));
            long total = 0;
            for (int c : box) {
                total += histogram.get(c);
            }
            long running = 0;
            int cut = 1;
            for (int i = 0; i < sorted.length - 1; i++) {
                running += histogram.get(sorted[i]);
                if (running * 2 >= total) {
                    cut = i + 1;
                    break;
                }
                cut = i + 1;
            }
            boxes.add(Arrays.stream(sorted, 0, cut).mapToInt(Integer::intValue).toArray());
            boxes.add(Arrays.stream(sorted, cut, sorted.length).mapToInt(Integer::intValue).toArray());
        }
        List<Integer> palette = new ArrayList<>();
        for (int[] box : boxes) {
            long r = 0;
            long g = 0;
            long b = 0;
            long n = 0;
            for (int c : box) {
                int w = histogram.get(c);
                r += (long) ((c >> 16) & 255) * w;
                g += (long) ((c >> 8) & 255) * w;
                b += (long) (c & 255) * w;
                n += w;
            }
            palette.add((int) (((r + n / 2) / n) << 16 | ((g + n / 2) / n) << 8 | ((b + n / 2) / n)));
        }
        return palette;
    }

    /** The channel with the largest spread (0 red, 1 green, 2 blue) and that spread. */
    private static int[] range(int[] box) {
        int[] min = {255, 255, 255};
        int[] max = {0, 0, 0};
        for (int c : box) {
            for (int ch = 0; ch < 3; ch++) {
                int v = (c >> (16 - 8 * ch)) & 255;
                min[ch] = Math.min(min[ch], v);
                max[ch] = Math.max(max[ch], v);
            }
        }
        int channel = 0;
        for (int ch = 1; ch < 3; ch++) {
            if (max[ch] - min[ch] > max[channel] - min[channel]) {
                channel = ch;
            }
        }
        return new int[] {channel, max[channel] - min[channel]};
    }

    private static BufferedImage indexed(byte[] indices, int width, int height, IndexColorModel model) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_INDEXED, model);
        byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
        System.arraycopy(indices, 0, data, 0, indices.length);
        return image;
    }

    /** Write an indexed PNG with a palette of at most 255 colours computed from the image itself. */
    public static void writePng(BufferedImage image, Path path, int colors) throws IOException {
        int[] pixels = rgb(image);
        Palette palette = new Palette(medianCut(List.of(pixels), colors));
        BufferedImage indexed = indexed(palette.map(pixels), image.getWidth(), image.getHeight(), palette.model(-1));
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        javax.imageio.ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0f);   // the smallest file, at the cost of time
        Files.deleteIfExists(path);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(path.toFile())) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(indexed, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    /**
     * Write an animated GIF that loops forever. Each frame stores only the rectangle that changed since the previous
     * one, with unchanged pixels transparent, so the file stays compact.
     */
    public static void writeGif(List<byte[]> frames, int width, int height, Palette palette, int delayMillis,
            Path path) throws IOException {
        int transparent = 255;
        IndexColorModel model = palette.model(transparent);
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        Files.deleteIfExists(path);
        try (ImageOutputStream out = ImageIO.createImageOutputStream(path.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            byte[] previous = null;
            for (byte[] frame : frames) {
                int x0 = 0;
                int y0 = 0;
                int x1 = width - 1;
                int y1 = height - 1;
                if (previous != null) {
                    x0 = width;
                    y0 = height;
                    x1 = -1;
                    y1 = -1;
                    for (int y = 0; y < height; y++) {
                        for (int x = 0; x < width; x++) {
                            if (frame[y * width + x] != previous[y * width + x]) {
                                x0 = Math.min(x0, x);
                                x1 = Math.max(x1, x);
                                y0 = Math.min(y0, y);
                                y1 = Math.max(y1, y);
                            }
                        }
                    }
                    if (x1 < 0) {
                        x0 = 0;
                        y0 = 0;
                        x1 = 0;
                        y1 = 0;
                    }
                }
                int w = x1 - x0 + 1;
                int h = y1 - y0 + 1;
                byte[] patch = new byte[w * h];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int i = (y0 + y) * width + x0 + x;
                        patch[y * w + x] = previous != null && frame[i] == previous[i] ? (byte) transparent : frame[i];
                    }
                }
                BufferedImage image = indexed(patch, w, h, model);
                IIOMetadata metadata = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), null);
                String format = metadata.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) metadata.getAsTree(format);
                IIOMetadataNode descriptor = child(root, "ImageDescriptor");
                descriptor.setAttribute("imageLeftPosition", Integer.toString(x0));
                descriptor.setAttribute("imageTopPosition", Integer.toString(y0));
                descriptor.setAttribute("imageWidth", Integer.toString(w));
                descriptor.setAttribute("imageHeight", Integer.toString(h));
                IIOMetadataNode control = child(root, "GraphicControlExtension");
                control.setAttribute("disposalMethod", "doNotDispose");
                control.setAttribute("userInputFlag", "FALSE");
                control.setAttribute("transparentColorFlag", previous == null ? "FALSE" : "TRUE");
                control.setAttribute("transparentColorIndex", Integer.toString(transparent));
                control.setAttribute("delayTime", Integer.toString(delayMillis / 10));
                if (previous == null) {
                    IIOMetadataNode extensions = child(root, "ApplicationExtensions");
                    IIOMetadataNode loop = new IIOMetadataNode("ApplicationExtension");
                    loop.setAttribute("applicationID", "NETSCAPE");
                    loop.setAttribute("authenticationCode", "2.0");
                    loop.setUserObject(new byte[] {1, 0, 0});
                    extensions.appendChild(loop);
                }
                metadata.setFromTree(format, root);
                // The first frame sets the logical screen size.
                writer.writeToSequence(new IIOImage(image, null, metadata), null);
                previous = frame;
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
    }

    private static IIOMetadataNode child(IIOMetadataNode root, String name) {
        for (int i = 0; i < root.getLength(); i++) {
            if (root.item(i).getNodeName().equals(name)) {
                return (IIOMetadataNode) root.item(i);
            }
        }
        IIOMetadataNode node = new IIOMetadataNode(name);
        root.appendChild(node);
        return node;
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    public record Stop(String code, int x, int y, String zone) {
    }

    public record Route(String code, String vehicle, int capacity, long cost, List<Stop> stops) {
    }

    public record Stage(String name, String description, String detail, long cost, List<Stop> customers,
                        List<Route> routes) {
    }

    public record Story(String id, String title, String subtitle, List<Stage> stages) {
    }

    /** Drawing in layout units on an image twice the layout size. */
    public static final class Canvas {

        final BufferedImage image;
        final Graphics2D g;

        public Canvas(BufferedImage image) {
            this.image = image;
            this.g = image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        }

        private static Color paint(Object value) {
            return value instanceof Color c ? c : color((String) value);
        }

        /** Text whose anchor is left/top ({@code "la"}), centred ({@code "mm"}) or right/top ({@code "ra"}). */
        public void text(double x, double y, String value, double size, Object color, boolean bold, String anchor) {
            g.setFont(font(size, bold));
            g.setColor(paint(color));
            FontMetrics m = g.getFontMetrics();
            double px = x * SCALE;
            double py = y * SCALE;
            double width = m.getStringBounds(value, g).getWidth();
            double baseline;
            switch (anchor) {
                case "mm" -> {
                    px -= width / 2;
                    baseline = py + (m.getAscent() - m.getDescent()) / 2.0;
                }
                case "ra" -> {
                    px -= width;
                    baseline = py + m.getAscent();
                }
                default -> baseline = py + m.getAscent();
            }
            g.drawString(value, (float) px, (float) baseline);
        }

        public void text(double x, double y, String value, double size, Object color) {
            text(x, y, value, size, color, false, "la");
        }

        public void box(double x0, double y0, double x1, double y1, Object fill, double radius, Object outline,
                double width) {
            RoundRectangle2D shape = new RoundRectangle2D.Double(x0 * SCALE, y0 * SCALE, (x1 - x0) * SCALE,
                    (y1 - y0) * SCALE, 2 * radius * SCALE, 2 * radius * SCALE);
            if (fill != null) {
                g.setColor(paint(fill));
                g.fill(shape);
            }
            if (outline != null) {
                double w = width * SCALE;
                g.setColor(paint(outline));
                g.setStroke(new BasicStroke((float) w));
                g.draw(new RoundRectangle2D.Double(x0 * SCALE + w / 2, y0 * SCALE + w / 2,
                        (x1 - x0) * SCALE - w, (y1 - y0) * SCALE - w, 2 * radius * SCALE, 2 * radius * SCALE));
            }
        }

        public void box(double x0, double y0, double x1, double y1, Object fill, double radius) {
            box(x0, y0, x1, y1, fill, radius, null, 1);
        }

        public void line(List<double[]> points, Object color, double width) {
            if (points.size() < 2) {
                return;
            }
            Path2D path = new Path2D.Double();
            path.moveTo(points.getFirst()[0] * SCALE, points.getFirst()[1] * SCALE);
            for (int i = 1; i < points.size(); i++) {
                path.lineTo(points.get(i)[0] * SCALE, points.get(i)[1] * SCALE);
            }
            g.setColor(paint(color));
            g.setStroke(new BasicStroke((float) Math.max(1, Math.round(width * SCALE)), BasicStroke.CAP_BUTT,
                    BasicStroke.JOIN_ROUND));
            g.draw(path);
        }

        public void line(double[][] points, Object color, double width) {
            line(Arrays.asList(points), color, width);
        }

        public void polygon(List<double[]> points, Object fill) {
            Path2D path = new Path2D.Double();
            path.moveTo(points.getFirst()[0] * SCALE, points.getFirst()[1] * SCALE);
            for (int i = 1; i < points.size(); i++) {
                path.lineTo(points.get(i)[0] * SCALE, points.get(i)[1] * SCALE);
            }
            path.closePath();
            g.setColor(paint(fill));
            g.fill(path);
        }

        public void polygon(double[][] points, Object fill) {
            polygon(Arrays.asList(points), fill);
        }

        public void ellipse(double x0, double y0, double x1, double y1, Object fill) {
            g.setColor(paint(fill));
            g.fill(new Ellipse2D.Double(x0 * SCALE, y0 * SCALE, (x1 - x0) * SCALE, (y1 - y0) * SCALE));
        }

        public void circle(double x, double y, double radius, Object fill) {
            ellipse(x - radius, y - radius, x + radius, y + radius, fill);
        }

        public void paste(BufferedImage sprite, int px, int py) {
            g.setComposite(AlphaComposite.SrcOver);
            g.drawImage(sprite, px, py, null);
        }
    }

    /** One fixed illustrative street network; every route and car follows its connected roads. */
    public static final class Streets {

        public final List<Stop> stops;
        public final List<Road> roads = new ArrayList<>();
        private final Map<String, List<Edge>> graph = new HashMap<>();
        private final Map<String, double[][]> edgeDirections = new HashMap<>();
        private final Map<String, List<double[]>> legs = new HashMap<>();

        public Streets(List<Stop> stops) {
            this.stops = stops;
            Map<String, double[]> junctions = new HashMap<>();
            String[] names = {"h", "w", "wn", "nw", "ww", "wl", "e", "en", "ne", "ee", "se", "s", "sw", "ss", "bs",
                    "sr"};
            int[][] coordinates = {{0, 0}, {-32, 15}, {-42, 57}, {-82, 82}, {-112, 44}, {-83, -5}, {32, 21},
                    {40, 65}, {79, 84}, {115, 42}, {94, -10}, {5, -23}, {-39, -30}, {-41, -75}, {9, -96}, {61, -59}};
            for (int i = 0; i < names.length; i++) {
                junctions.put(names[i], new double[] {coordinates[i][0], coordinates[i][1]});
            }
            // Curving neighbourhood loops meet a small number of natural connecting avenues.
            Object[][] corridors = {
                    {"w wn nw ww wl w", 13}, {"e en ne ee se e", 13}, {"s sw ss bs sr s", 13}, {"w h e", 17},
                    {"h s", 17}, {"wn en", 10}, {"wl sw", 10}, {"se sr", 10}};
            List<Segment> segments = new ArrayList<>();
            for (Object[] corridor : corridors) {
                List<String> ids = List.of(((String) corridor[0]).split(" "));
                double width = (Integer) corridor[1];
                List<double[]> points = ids.stream().map(junctions::get).toList();
                boolean closed = ids.getFirst().equals(ids.getLast());
                List<double[]> padded = new ArrayList<>();
                if (closed) {
                    padded.add(points.get(points.size() - 2));
                    padded.addAll(points);
                    padded.add(points.get(1));
                } else {
                    padded.add(points.getFirst());
                    padded.addAll(points);
                    padded.add(points.getLast());
                }
                for (int i = 0; i + 1 < ids.size(); i++) {
                    List<double[]> geometry = spline(padded, i + 1, 26);
                    if (ids.size() == 2) {
                        // A slight bend on connectors avoids a rigid radial diagram.
                        double[] av = junctions.get(ids.get(i));
                        double[] bv = junctions.get(ids.get(i + 1));
                        double dx = bv[0] - av[0];
                        double dy = bv[1] - av[1];
                        double length = Math.hypot(dx, dy);
                        geometry = new ArrayList<>();
                        for (int tick = 0; tick <= 26; tick++) {
                            double t = tick / 26.0;
                            geometry.add(new double[] {
                                    av[0] + dx * t - dy / length * 5 * Math.sin(Math.PI * t),
                                    av[1] + dy * t + dx / length * 5 * Math.sin(Math.PI * t)});
                        }
                    }
                    segments.add(new Segment(ids.get(i), ids.get(i + 1), geometry, width));
                }
            }
            List<List<Attachment>> attachments = new ArrayList<>();
            segments.forEach(segment -> attachments.add(new ArrayList<>()));
            List<Stop> anchored = new ArrayList<>(stops);
            anchored.add(new Stop("O", 0, 0, null));
            for (Stop stop : anchored) {
                double[] location = {stop.x(), stop.y()};
                double bestDistance = Double.POSITIVE_INFINITY;
                int bestEdge = -1;
                double bestOffset = 0;
                double[] bestProjection = null;
                for (int edge = 0; edge < segments.size(); edge++) {
                    List<double[]> path = segments.get(edge).path();
                    for (int i = 0; i + 1 < path.size(); i++) {
                        double[] a = path.get(i);
                        double[] b = path.get(i + 1);
                        double vx = b[0] - a[0];
                        double vy = b[1] - a[1];
                        double t = Math.max(0, Math.min(1, ((location[0] - a[0]) * vx + (location[1] - a[1]) * vy)
                                / (vx * vx + vy * vy)));
                        double[] projection = {a[0] + t * vx, a[1] + t * vy};
                        double distance = dist(location, projection);
                        if (distance < bestDistance) {
                            bestDistance = distance;
                            bestEdge = edge;
                            bestOffset = i + t;
                            bestProjection = projection;
                        }
                    }
                }
                String anchor = "a" + stop.code();
                attachments.get(bestEdge).add(new Attachment(bestOffset, anchor, bestProjection));
                double dx = bestProjection[0] - location[0];
                double dy = bestProjection[1] - location[1];
                double[] control = {(location[0] + bestProjection[0]) / 2 - dy * 0.24,
                        (location[1] + bestProjection[1]) / 2 + dx * 0.24};
                List<double[]> access = new ArrayList<>();
                for (int tick = 0; tick <= 12; tick++) {
                    double t = tick / 12.0;
                    access.add(new double[] {
                            (1 - t) * (1 - t) * location[0] + 2 * (1 - t) * t * control[0] + t * t * bestProjection[0],
                            (1 - t) * (1 - t) * location[1] + 2 * (1 - t) * t * control[1]
                                    + t * t * bestProjection[1]});
                }
                connect(stop.code(), anchor, access, 5);
            }
            for (int edge = 0; edge < segments.size(); edge++) {
                Segment segment = segments.get(edge);
                List<double[]> path = segment.path();
                List<Attachment> split = new ArrayList<>();
                split.add(new Attachment(0, segment.start(), path.getFirst()));
                List<Attachment> sorted = new ArrayList<>(attachments.get(edge));
                sorted.sort(Comparator.comparingDouble(Attachment::offset).thenComparing(Attachment::anchor));
                split.addAll(sorted);
                split.add(new Attachment(path.size() - 1, segment.end(), path.getLast()));
                for (int i = 0; i + 1 < split.size(); i++) {
                    Attachment lo = split.get(i);
                    Attachment hi = split.get(i + 1);
                    List<double[]> piece = new ArrayList<>();
                    piece.add(lo.projection());
                    for (int k = (int) Math.floor(lo.offset()) + 1; k < (int) Math.ceil(hi.offset()); k++) {
                        piece.add(path.get(k));
                    }
                    piece.add(hi.projection());
                    connect(lo.anchor(), hi.anchor(), piece, segment.width());
                }
            }
        }

        private static String key(double[] p, double[] q) {
            boolean ordered = p[0] < q[0] || (p[0] == q[0] && p[1] <= q[1]);
            double[] a = ordered ? p : q;
            double[] b = ordered ? q : p;
            return a[0] + "," + a[1] + "|" + b[0] + "," + b[1];
        }

        private void connect(String a, String b, List<double[]> points, double width) {
            List<double[]> screen = points.stream().map(p -> point(p[0], p[1])).toList();
            double length = 0;
            for (int i = 0; i + 1 < screen.size(); i++) {
                edgeDirections.put(key(screen.get(i), screen.get(i + 1)),
                        new double[][] {screen.get(i), screen.get(i + 1)});
                length += dist(screen.get(i), screen.get(i + 1));
            }
            List<double[]> reversed = new ArrayList<>(screen);
            java.util.Collections.reverse(reversed);
            graph.computeIfAbsent(a, k -> new ArrayList<>()).add(new Edge(b, length, screen));
            graph.computeIfAbsent(b, k -> new ArrayList<>()).add(new Edge(a, length, reversed));
            roads.add(new Road(screen, width));
        }

        /** The street path from one stop to another (both depots are the stop "O"). */
        public List<double[]> leg(String from, String to) {
            String start = from.equals("D") ? "O" : from;
            String end = to.equals("D") ? "O" : to;
            return legs.computeIfAbsent(start + ">" + end, k -> {
                Map<String, Double> distances = new HashMap<>(Map.of(start, 0.0));
                Map<String, Object[]> previous = new HashMap<>();
                PriorityQueue<Object[]> queue = new PriorityQueue<>(
                        Comparator.<Object[]>comparingDouble(o -> (Double) o[0]).thenComparing(o -> (String) o[1]));
                queue.add(new Object[] {0.0, start});
                while (!queue.isEmpty()) {
                    Object[] head = queue.poll();
                    double distance = (Double) head[0];
                    String node = (String) head[1];
                    if (distance > distances.get(node)) {
                        continue;
                    }
                    if (node.equals(end)) {
                        break;
                    }
                    for (Edge edge : graph.get(node)) {
                        double candidate = distance + edge.length();
                        if (candidate < distances.getOrDefault(edge.to(), Double.POSITIVE_INFINITY)) {
                            distances.put(edge.to(), candidate);
                            previous.put(edge.to(), new Object[] {node, edge.geometry()});
                            queue.add(new Object[] {candidate, edge.to()});
                        }
                    }
                }
                List<List<double[]>> pieces = new ArrayList<>();
                String node = end;
                while (!node.equals(start)) {
                    Object[] step = previous.get(node);
                    @SuppressWarnings("unchecked")
                    List<double[]> geometry = (List<double[]>) step[1];
                    pieces.add(geometry);
                    node = (String) step[0];
                }
                java.util.Collections.reverse(pieces);
                List<double[]> path = new ArrayList<>();
                for (List<double[]> piece : pieces) {
                    path.addAll(path.isEmpty() ? piece : piece.subList(1, piece.size()));
                }
                return path;
            });
        }

        public void validateRoute(Route route) {
            for (int i = 0; i + 1 < route.stops().size(); i++) {
                Stop a = route.stops().get(i);
                Stop b = route.stops().get(i + 1);
                List<double[]> geometry = leg(a.code(), b.code());
                require(geometry.size() >= 2, "a leg without geometry");
                require(dist(geometry.getFirst(), xy(a)) < 1e-6, "a leg must start at its stop " + a.code());
                require(dist(geometry.getLast(), xy(b)) < 1e-6, "a leg must end at its stop " + b.code());
                for (double[] p : geometry) {
                    require(Double.isFinite(p[0]) && Double.isFinite(p[1]), "a non-finite coordinate");
                }
            }
        }

        /** Give shared road sections a separate parallel trace for every route, keyed by {@code key}. */
        public Map<String, List<double[]>> displayRoutes(List<Route> routes,
                java.util.function.Function<Route, String> key) {
            Map<String, List<Object[]>> edgesByRoute = new LinkedHashMap<>();
            Map<String, TreeSet<String>> users = new HashMap<>();
            for (Route route : routes) {
                List<Object[]> edges = new ArrayList<>();
                for (int i = 0; i + 1 < route.stops().size(); i++) {
                    List<double[]> geometry = leg(route.stops().get(i).code(), route.stops().get(i + 1).code());
                    for (int k = 0; k + 1 < geometry.size(); k++) {
                        double[] p = geometry.get(k);
                        double[] q = geometry.get(k + 1);
                        if (dist(p, q) < 0.01) {
                            continue;
                        }
                        String edgeKey = key(p, q);
                        edges.add(new Object[] {p, q, edgeKey});
                        users.computeIfAbsent(edgeKey, x -> new TreeSet<>()).add(key.apply(route));
                    }
                }
                edgesByRoute.put(key.apply(route), edges);
            }
            Map<String, List<double[]>> result = new LinkedHashMap<>();
            for (Route route : routes) {
                String id = key.apply(route);
                List<double[]> shifted = new ArrayList<>();
                for (Object[] edge : edgesByRoute.get(id)) {
                    List<String> vehicles = new ArrayList<>(users.get((String) edge[2]));
                    // Offsets use the canonical road direction, even on a return leg.
                    double offset = (vehicles.indexOf(id) - (vehicles.size() - 1) / 2.0) * 4.7;
                    double[][] direction = edgeDirections.get((String) edge[2]);
                    double length = dist(direction[0], direction[1]);
                    double nx = -(direction[1][1] - direction[0][1]) / length;
                    double ny = (direction[1][0] - direction[0][0]) / length;
                    for (double[] p : new double[][] {(double[]) edge[0], (double[]) edge[1]}) {
                        shifted.add(new double[] {p[0] + nx * offset, p[1] + ny * offset});
                    }
                }
                List<double[]> path = roundedPath(shifted, 3);
                require(path.size() > 2, "a display route without geometry");
                result.put(id, path);
            }
            return result;
        }

        double[] nearestRoad(double[] p) {
            double best = Double.POSITIVE_INFINITY;
            double angle = 0;
            for (Road road : roads) {
                List<double[]> g = road.geometry();
                for (int i = 0; i + 1 < g.size(); i++) {
                    double distance = pointSegmentDistance(p, g.get(i), g.get(i + 1));
                    if (distance < best) {
                        best = distance;
                        angle = Math.atan2(g.get(i + 1)[1] - g.get(i)[1], g.get(i + 1)[0] - g.get(i)[0]);
                    }
                }
            }
            return new double[] {best, angle};
        }

        public record Road(List<double[]> geometry, double width) {
        }

        private record Edge(String to, double length, List<double[]> geometry) {
        }

        private record Attachment(double offset, String anchor, double[] projection) {
        }

        private record Segment(String start, String end, List<double[]> path, double width) {
        }
    }

    private record Filter(int[][] index, double[][] weight) {
    }

    /** Maps colours to their nearest palette entry (no dithering), remembering every colour it has seen. */
    public static final class Palette {

        final int[] colors;
        private final Map<Integer, Byte> memo = new HashMap<>();

        public Palette(List<Integer> colors) {
            this.colors = colors.stream().mapToInt(Integer::intValue).toArray();
            if (this.colors.length > 255) {
                throw new IllegalArgumentException("at most 255 colours: one index stays transparent");
            }
        }

        byte index(int rgb) {
            return memo.computeIfAbsent(rgb, c -> {
                int best = 0;
                long bestDistance = Long.MAX_VALUE;
                for (int i = 0; i < colors.length; i++) {
                    long dr = ((c >> 16) & 255) - ((colors[i] >> 16) & 255);
                    long dg = ((c >> 8) & 255) - ((colors[i] >> 8) & 255);
                    long db = (c & 255) - (colors[i] & 255);
                    long distance = dr * dr + dg * dg + db * db;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = i;
                    }
                }
                return (byte) best;
            });
        }

        public byte[] map(int[] pixels) {
            byte[] result = new byte[pixels.length];
            for (int i = 0; i < pixels.length; i++) {
                result[i] = index(pixels[i]);
            }
            return result;
        }

        IndexColorModel model(int transparent) {
            byte[] r = new byte[256];
            byte[] g = new byte[256];
            byte[] b = new byte[256];
            for (int i = 0; i < 256; i++) {
                int c = colors[Math.min(i, colors.length - 1)];
                r[i] = (byte) (c >> 16);
                g[i] = (byte) (c >> 8);
                b[i] = (byte) c;
            }
            return transparent < 0 ? new IndexColorModel(8, 256, r, g, b)
                    : new IndexColorModel(8, 256, r, g, b, transparent);
        }
    }

    // ------------------------------------------------------------------ Python-compatible random numbers

    /**
     * MT19937 seeded and drawn exactly like Python's {@code random.Random(seed).uniform(a, b)}, so the building
     * layout matches the original renderer.
     */
    static final class MersenneTwister {

        private final int[] mt = new int[624];
        private int index = 625;

        MersenneTwister(int seed) {
            initGenrand(19650218);
            int i = 1;
            for (int k = 624; k > 0; k--) {
                mt[i] = (int) (((mt[i] & 0xffffffffL) ^ (((mt[i - 1] ^ (mt[i - 1] >>> 30)) & 0xffffffffL) * 1664525L))
                        + (seed & 0xffffffffL));
                i++;
                if (i >= 624) {
                    mt[0] = mt[623];
                    i = 1;
                }
            }
            for (int k = 623; k > 0; k--) {
                mt[i] = (int) (((mt[i] & 0xffffffffL) ^ (((mt[i - 1] ^ (mt[i - 1] >>> 30)) & 0xffffffffL)
                        * 1566083941L)) - i);
                i++;
                if (i >= 624) {
                    mt[0] = mt[623];
                    i = 1;
                }
            }
            mt[0] = 0x80000000;
        }

        private void initGenrand(int seed) {
            mt[0] = seed;
            for (index = 1; index < 624; index++) {
                mt[index] = (int) (1812433253L * ((mt[index - 1] ^ (mt[index - 1] >>> 30)) & 0xffffffffL) + index);
            }
        }

        private int next() {
            if (index >= 624) {
                for (int k = 0; k < 624; k++) {
                    int y = (mt[k] & 0x80000000) | (mt[(k + 1) % 624] & 0x7fffffff);
                    mt[k] = mt[(k + 397) % 624] ^ (y >>> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0);
                }
                index = 0;
            }
            int y = mt[index++];
            y ^= y >>> 11;
            y ^= (y << 7) & 0x9d2c5680;
            y ^= (y << 15) & 0xefc60000;
            y ^= y >>> 18;
            return y;
        }

        double random() {
            long a = (next() & 0xffffffffL) >>> 5;
            long b = (next() & 0xffffffffL) >>> 6;
            return (a * 67108864.0 + b) * (1.0 / 9007199254740992.0);
        }

        double uniform(double a, double b) {
            return a + (b - a) * random();
        }
    }
}
