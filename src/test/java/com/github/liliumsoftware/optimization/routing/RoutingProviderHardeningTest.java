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

package com.github.liliumsoftware.optimization.routing;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Regression tests for the hardening of {@link RoutingProvider} against a loopback fake OSRM server: a request timeout
 * too long to count in nanoseconds, a base URL with a query, a fragment or trailing slashes, exception messages that
 * quote server-supplied text, and route geometries without usable positions.
 */
class RoutingProviderHardeningTest {

    private static final List<Point> TWO_POINTS = List.of(new Point(4.4, 52.2), new Point(4.9, 52.4));
    private static final String ROUTE = "{\"routes\":[{\"duration\":1,\"distance\":7}]}";
    private static final String TABLE = "{\"durations\":[[0,1],[1,0]]}";
    private static final int HUGE = 2_000_000;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicReference<String> responseBody = new AtomicReference<>("{}");
    private final List<String> requestPaths = new CopyOnWriteArrayList<>();

    private HttpServer server;

    private static String geometry(String coordinates) {
        return "{\"routes\":[{\"geometry\":{\"type\":\"LineString\"" + coordinates + "}}]}";
    }

    /**
     * Checks the length first, so that a regression fails with a number instead of printing megabytes.
     */
    private static void assertShortMessage(Throwable thrown, String expected) {
        assertThat(thrown).isInstanceOf(RoutingException.class);
        assertThat(thrown.getMessage().length()).as("length of the exception message").isEqualTo(expected.length());
        assertThat(thrown.getMessage()).isEqualTo(expected);
    }

    @BeforeEach
    void startFakeOsrm() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requestPaths.add(exchange.getRequestURI().getRawPath());
            byte[] payload = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
    }

    @AfterEach
    void stopFakeOsrm() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    // ------------------------------------------------------------------ request timeout beyond Long.MAX_VALUE ns

    @Test
    void aTimeoutTooLongToCountInNanosecondsWaitsWithoutABound() {
        // Duration#toNanos overflows from 106 752 days on; such a timeout used to fail every call after the request
        // had been sent.
        responseBody.set(ROUTE);
        for (Duration tooLong : List.of(Duration.ofNanos(Long.MAX_VALUE).plusNanos(1), Duration.ofDays(106_752),
                ChronoUnit.FOREVER.getDuration())) {
            try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper, tooLong)) {
                assertThat(provider.getDuration(TWO_POINTS)).as("timeout %s", tooLong).isEqualTo(1_000);
                assertThat(provider.getDistance(TWO_POINTS)).as("timeout %s", tooLong).isEqualTo(7);
            }
        }
        assertThat(requestPaths).hasSize(6);
    }

    // ------------------------------------------------------------------ base URL

    @ParameterizedTest
    @ValueSource(strings = {"?key=abc", "/osrm?key=abc", "/?", "#frag", "/osrm#frag", "/osrm/?key=abc#frag"})
    void aBaseUrlWithAQueryOrAFragmentIsRejectedAtConstruction(String suffix) {
        // The request path is appended to the base URL, so it would end up inside the query or the fragment.
        assertThatThrownBy(() -> new RoutingProvider(baseUrl() + suffix, mapper))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("query or a fragment");
    }

    @Test
    void trailingSlashesOfTheBaseUrlAreNotSentTwice() {
        responseBody.set(TABLE);
        for (String suffix : List.of("", "/", "///", "/osrm", "/osrm/", "/osrm//")) {
            try (RoutingProvider provider = new RoutingProvider(baseUrl() + suffix, mapper)) {
                provider.getCostMatrix(TWO_POINTS);
            }
        }
        String table = "/table/v1/driving/4.4,52.2;4.9,52.4";
        assertThat(requestPaths).containsExactly(table, table, table, "/osrm" + table, "/osrm" + table,
                "/osrm" + table);
    }

    // ------------------------------------------------------------------ server text in exception messages

    @Test
    void aHugeNonNumericTableCellIsQuotedOnlyInPart() {
        responseBody.set("{\"durations\":[[0,\"" + "A".repeat(HUGE) + "\"],[1,0]]}");
        try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper)) {
            // the cell is printed as JSON, so the quoted text starts with its opening quote
            assertShortMessage(catchThrowable(() -> provider.getCostMatrix(TWO_POINTS)),
                    "Routing service durations table cell 0,1 is not a number: \"" + "A".repeat(199)
                            + "… (" + (HUGE + 2) + " characters)");
        }
    }

    @Test
    void aHugeNonNumericRouteDurationOrDistanceIsQuotedOnlyInPart() {
        responseBody.set("{\"routes\":[{\"duration\":\"" + "A".repeat(HUGE) + "\",\"distance\":[\""
                + "B".repeat(HUGE) + "\"]}]}");
        try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper)) {
            assertShortMessage(catchThrowable(() -> provider.getDuration(TWO_POINTS)),
                    "Routing service response route duration is not a number: \"" + "A".repeat(199)
                            + "… (" + (HUGE + 2) + " characters)");
            assertShortMessage(catchThrowable(() -> provider.getDistance(TWO_POINTS)),
                    "Routing service response route distance is not a number: [\"" + "B".repeat(198)
                            + "… (" + (HUGE + 4) + " characters)");
        }
    }

    @Test
    void aShortNonNumericValueIsQuotedInFullWithoutControlCharacters() {
        // Up to 200 characters nothing is cut. The value is printed as JSON, which already escapes a line feed and an
        // escape character, so no raw control character can reach the message (this part held before the change too).
        responseBody.set("{\"durations\":[[0,\"line1\\nFAKE LOG LINE\\u001b[31m\"],[1,0]]}");
        try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper)) {
            assertThatThrownBy(() -> provider.getCostMatrix(TWO_POINTS))
                    .isInstanceOf(RoutingException.class)
                    .hasMessageStartingWith("Routing service durations table cell 0,1 is not a number: \"line1")
                    .hasMessageContaining("FAKE LOG LINE")
                    .hasMessageNotContaining("characters)")
                    .satisfies(e -> assertThat(e.getMessage().chars()).noneMatch(Character::isISOControl));
        }
    }

    // ------------------------------------------------------------------ route geometry

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            ",\"coordinates\":null",
            ",\"coordinates\":[]",
            ",\"coordinates\":[null,[1,2]]",
            ",\"coordinates\":[[1,2],null]",
            ",\"coordinates\":[[\"NaN\",2]]",
            ",\"coordinates\":[[1,2],[1,\"NaN\"]]",
            ",\"coordinates\":[[\"Infinity\",2]]",
            ",\"coordinates\":[[1,\"-Infinity\"]]"
    })
    void aRouteGeometryWithoutUsablePositionsIsARoutingFailure(String coordinates) {
        responseBody.set(geometry(coordinates));
        try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper)) {
            assertThatThrownBy(() -> provider.getRoute(TWO_POINTS.get(0), TWO_POINTS.get(1)))
                    .isInstanceOf(RoutingException.class)
                    .hasMessageStartingWith("Routing service response route geometry");
        }
    }

    @Test
    void aRouteGeometryWithFinitePositionsIsReturned() {
        responseBody.set(geometry(",\"coordinates\":[[4.4,52.2],[4.6,52.3,11.5],[4.9,52.4]]"));
        try (RoutingProvider provider = new RoutingProvider(baseUrl(), mapper)) {
            LineString route = provider.getRoute(TWO_POINTS.get(0), TWO_POINTS.get(1));

            assertThat(route.getCoordinates()).containsExactly(new LngLatAlt(4.4, 52.2),
                    new LngLatAlt(4.6, 52.3, 11.5), new LngLatAlt(4.9, 52.4));
        }
    }

}
