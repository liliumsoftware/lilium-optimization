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

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Checks a built site: every internal link, image, script, stylesheet and anchor resolves, every route-player story
 * has its data and poster, the Javadoc is present, and every page of the sitemap exists. The Javadoc under
 * {@code api/} is a link target only; its own links are checked by doclint at build time.
 *
 * <p>Usage: {@code java docs/demo/CheckSite.java target/site-pages}. Exits with status 1 when anything is missing.
 */
public final class CheckSite {

    /** The path of {@code site_url} in {@code mkdocs.yml}. */
    private static final String SITE_PATH = "/lilium-optimization/";
    private static final Pattern TAG = Pattern.compile("<([a-zA-Z][a-zA-Z0-9-]*)\\b([^>]*)>");
    private static final Pattern ATTRIBUTE =
            Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|"
                    + "([^\\s\"'>]+))");

    private CheckSite() {
    }

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        Map<Path, Page> pages = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".html")).sorted().toList()) {
                if (!root.relativize(file).toString().startsWith("api")) {
                    pages.put(file.normalize(), parse(Files.readString(file)));
                }
            }
        }
        List<String> problems = new ArrayList<>();
        int links = 0;
        for (Map.Entry<Path, Page> entry : pages.entrySet()) {
            Path page = entry.getKey();
            Path name = root.relativize(page);
            for (String link : entry.getValue().links()) {
                links++;
                Target target = target(root, page, link);
                if (target == null) {
                    continue;
                }
                Path file = target.file();
                String fragment = target.fragment();
                if (!Files.exists(file)) {
                    problems.add(name + ": missing " + link);
                } else if (fragment != null && !fragment.isEmpty() && pages.containsKey(file)
                        && !pages.get(file).ids().contains(fragment)) {
                    problems.add(name + ": missing anchor " + link);
                }
            }
            for (String story : entry.getValue().stories()) {
                for (String suffix : List.of("json", "png")) {
                    if (!Files.exists(root.resolve("assets/demos/" + story + "." + suffix))) {
                        problems.add(name + ": route player story " + story + "." + suffix + " is missing");
                    }
                }
            }
        }
        if (!Files.exists(root.resolve("api/index.html"))) {
            problems.add("api/index.html is missing: the Javadoc was not copied into the site");
        }
        Path sitemap = root.resolve("sitemap.xml");
        if (Files.exists(sitemap)) {
            Matcher m = Pattern.compile("<loc>([^<]+)</loc>").matcher(Files.readString(sitemap));
            while (m.find()) {
                String path = URI.create(m.group(1)).getPath();
                if (path.startsWith(SITE_PATH)) {
                    String relative = path.substring(SITE_PATH.length());
                    Path file = root.resolve(relative.endsWith(".html") ? relative : relative + "index.html");
                    if (!Files.exists(file)) {
                        problems.add("sitemap.xml: missing " + m.group(1));
                    }
                }
            }
        }
        problems.forEach(System.out::println);
        System.out.printf("%d pages checked, %d links, %d problems%n", pages.size(), links, problems.size());
        System.exit(problems.isEmpty() ? 0 : 1);
    }

    static Page parse(String html) {
        // Text inside <script>, <style> and comments is not markup.
        String markup = html.replaceAll("(?s)<!--.*?-->", "").replaceAll("(?is)(<script\\b[^>]*>).*?</script>", "$1")
                .replaceAll("(?is)(<style\\b[^>]*>).*?</style>", "$1");
        List<String> links = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        List<String> stories = new ArrayList<>();
        Matcher tag = TAG.matcher(markup);
        while (tag.find()) {
            String name = tag.group(1).toLowerCase();
            Map<String, String> attributes = new LinkedHashMap<>();
            Matcher attribute = ATTRIBUTE.matcher(tag.group(2));
            while (attribute.find()) {
                String value = attribute.group(3) != null ? attribute.group(3)
                        : attribute.group(4) != null ? attribute.group(4) : attribute.group(5);
                attributes.put(attribute.group(1).toLowerCase(), unescape(value));
            }
            if (attributes.containsKey("id")) {
                ids.add(attributes.get("id"));
            }
            if (name.equals("a") && attributes.containsKey("name")) {
                ids.add(attributes.get("name"));
            }
            String rel = attributes.getOrDefault("rel", "");
            boolean metadata = name.equals("link") && (rel.equals("canonical") || rel.equals("alternate"));
            for (String key : List.of("href", "src")) {
                String value = attributes.get(key);
                if (value != null && !value.isEmpty() && !metadata) {
                    links.add(value);
                }
            }
            if (attributes.containsKey("data-story")) {
                stories.add(attributes.get("data-story"));
            }
        }
        return new Page(links, ids, stories);
    }

    static String unescape(String value) {
        return value.replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&amp;", "&");
    }

    /** The file a link points to and its fragment, or {@code null} for links outside the site. */
    static Target target(Path root, Path page, String link) {
        if (link.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*") || link.startsWith("//")) {
            return null;   // http:, https:, mailto:, data:, javascript: and protocol-relative links
        }
        int hash = link.indexOf('#');
        String fragment = hash >= 0 ? link.substring(hash + 1) : null;
        String path = hash >= 0 ? link.substring(0, hash) : link;
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        Path file;
        if (path.startsWith(SITE_PATH)) {
            file = root.resolve(path.substring(SITE_PATH.length()));
        } else if (path.startsWith("/")) {
            file = root.resolve(path.substring(1));
        } else if (!path.isEmpty()) {
            file = page.getParent().resolve(path);
        } else {
            file = page;
        }
        file = file.normalize();
        if (Files.isDirectory(file) || path.endsWith("/")) {
            file = file.resolve("index.html");
        }
        return new Target(file, fragment == null ? null : URLDecoder.decode(fragment, StandardCharsets.UTF_8));
    }

    private record Page(List<String> links, Set<String> ids, List<String> stories) {
    }

    private record Target(Path file, String fragment) {
    }
}
