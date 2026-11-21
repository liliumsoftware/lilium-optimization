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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.deser.DeserializationProblemHandler;
import tools.jackson.databind.json.JsonMapper;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins {@link LngLatAltDeserializer} on its own, read as a top-level value: malformed coordinates of either form fail
 * with a Jackson {@link DatabindException} (never an unchecked {@link IllegalArgumentException} or a silent 0), and the
 * valid array and legacy-object forms read back to the expected value; each kind of malformed input is reported for
 * what it is, and through the {@code DeserializationContext}, so a consumer's {@link DeserializationProblemHandler} can
 * repair it. Also documents the edge semantics of
 * {@link LngLatAlt#equals}: {@code 0.0} and {@code -0.0} differ, a {@code NaN} altitude equals a {@code NaN} altitude.
 */
class LngLatAltDeserializerTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {
            "[1,\"abc\"]",                                                // a string that is not a number
            "[1,null]",                                                   // a null element
            "[1,true]",                                                   // a boolean element
            "[1,[2]]",                                                    // a nested array
            "[]",                                                         // no element at all
            "[1]",                                                        // longitude only
            "[1,2,\"NaN\",4]",                                            // extras without an altitude
            "[1,2,3,\"Infinity\"]",                                       // a non-finite extra
            "5",                                                          // neither an array nor an object
            "\"1,2\"",
            "{}",                                                         // legacy object without coordinates
            "{\"longitude\":51}",                                         // ... without a latitude
            "{\"latitude\":35}",                                          // ... without a longitude
            "{\"longitude\":1,\"latitude\":2,\"additionalElements\":5}",  // extras that are not an array
            "{\"longitude\":1,\"latitude\":2,\"additionalElements\":[4]}", // extras without an altitude
            "{\"longitude\":\"east\",\"latitude\":2}"                     // a longitude that is not a number
    })
    void malformedCoordinatesFailWithADatabindException(String json) {
        assertThatThrownBy(() -> mapper.readValue(json, LngLatAlt.class))
                .as(json)
                .isInstanceOf(DatabindException.class);
    }

    /**
     * Malformed input paired with the text that tells its kind of failure apart from the others.
     */
    static Stream<Arguments> malformedCoordinatesAndTheirReports() {
        String coordinate = "`" + LngLatAlt.class.getName() + "`";
        return Stream.of(
                // a scalar where the coordinate itself belongs: reported against the coordinate type
                Arguments.of("5", coordinate + " from Integer value"),
                Arguments.of("\"1,2\"", coordinate + " from String value"),
                Arguments.of("true", coordinate + " from Boolean value"),
                // too few elements, with the count
                Arguments.of("[]", "needs at least a longitude and a latitude, got 0 element(s)"),
                Arguments.of("[1]", "needs at least a longitude and a latitude, got 1 element(s)"),
                // a legacy object without one of the two keys (used to read as 0)
                Arguments.of("{}", "A coordinate object needs both a longitude and a latitude"),
                Arguments.of("{\"longitude\":51}", "A coordinate object needs both a longitude and a latitude"),
                Arguments.of("{\"latitude\":35,\"altitude\":3}",
                        "A coordinate object needs both a longitude and a latitude"),
                // a legacy object whose values LngLatAlt itself rejects
                Arguments.of("{\"longitude\":1,\"latitude\":2,\"additionalElements\":[4]}",
                        "Invalid GeoJSON coordinate: Additional Elements are only valid if Altitude is also provided"),
                Arguments.of("{\"longitude\":1,\"latitude\":2,\"altitude\":3,\"additionalElements\":[\"Infinity\"]}",
                        "Invalid GeoJSON coordinate: No additional elements may be infinite"),
                Arguments.of("{\"longitude\":1,\"latitude\":2,\"additionalElements\":5}",
                        "additionalElements must be an array, got VALUE_NUMBER_INT"),
                // a value that is not a number, in either form: reported against the element, with the offending text
                Arguments.of("[1,\"abc\"]", "from String \"abc\": not a number"),
                Arguments.of("{\"longitude\":\"east\",\"latitude\":2}", "from String \"east\": not a number"),
                Arguments.of("[1,true]", "`java.lang.Double` from Boolean value"),
                Arguments.of("{\"longitude\":1,\"latitude\":false}", "`java.lang.Double` from Boolean value"),
                Arguments.of("[1,null]", "`java.lang.Double` from Null value"),
                Arguments.of("{\"longitude\":null,\"latitude\":2}", "`java.lang.Double` from Null value"),
                Arguments.of("[1,[2]]", "`java.lang.Double` from Array value"));
    }

    @ParameterizedTest
    @MethodSource("malformedCoordinatesAndTheirReports")
    void eachKindOfMalformedCoordinateIsReportedForWhatItIs(String json, String report) {
        assertThatThrownBy(() -> mapper.readValue(json, LngLatAlt.class))
                .as(json)
                .isInstanceOf(DatabindException.class)
                .hasMessageContaining(report);
    }

    @Test
    void aProblemHandlerCanRepairWhatTheDeserializerReports() {
        // Malformed input goes through the DeserializationContext rather than being thrown by the deserializer, so the
        // mapper's problem handlers are consulted first and the value they supply is used: here a scalar in place of
        // a coordinate becomes a fallback coordinate, the compass word "east" 90 and a boolean true 1.
        LngLatAlt fallback = new LngLatAlt(-1, -2);
        JsonMapper lenient = JsonMapper.builder().addHandler(new DeserializationProblemHandler() {
            @Override
            public Object handleUnexpectedToken(DeserializationContext context, JavaType targetType, JsonToken token,
                    JsonParser parser, String failureMessage) {
                if (targetType.hasRawClass(LngLatAlt.class) && token == JsonToken.VALUE_NUMBER_INT) {
                    return fallback;
                }
                return targetType.hasRawClass(Double.class) && token == JsonToken.VALUE_TRUE ? 1.0 : NOT_HANDLED;
            }

            @Override
            public Object handleWeirdStringValue(DeserializationContext context, Class<?> targetType, String value,
                    String failureMessage) {
                return targetType == Double.class && "east".equals(value) ? 90.0 : NOT_HANDLED;
            }
        }).build();

        assertThat(lenient.readValue("5", LngLatAlt.class)).isSameAs(fallback);
        assertThat(lenient.readValue("[\"east\",2]", LngLatAlt.class)).isEqualTo(new LngLatAlt(90, 2));
        assertThat(lenient.readValue("{\"longitude\":\"east\",\"latitude\":true}", LngLatAlt.class))
                .isEqualTo(new LngLatAlt(90, 1));
        assertThat(lenient.readValue("[3,true,true]", LngLatAlt.class)).isEqualTo(new LngLatAlt(3, 1, 1));
        // What the handler declines fails as it does without one.
        assertThatThrownBy(() -> lenient.readValue("\"5\"", LngLatAlt.class))
                .isInstanceOf(DatabindException.class).hasMessageContaining("from String value");
        assertThatThrownBy(() -> lenient.readValue("[\"west\",2]", LngLatAlt.class))
                .isInstanceOf(DatabindException.class).hasMessageContaining("from String \"west\": not a number");
        assertThatThrownBy(() -> lenient.readValue("[false,2]", LngLatAlt.class))
                .isInstanceOf(DatabindException.class).hasMessageContaining("from Boolean value");
    }

    @Test
    void theArrayFormReadsAltitudeAndExtras() {
        assertThat(mapper.readValue("[1.5,2.5]", LngLatAlt.class)).isEqualTo(new LngLatAlt(1.5, 2.5));
        assertThat(mapper.readValue("[1.5,2.5,3]", LngLatAlt.class)).isEqualTo(new LngLatAlt(1.5, 2.5, 3));
        assertThat(mapper.readValue("[1,2,3,4,5]", LngLatAlt.class)).isEqualTo(new LngLatAlt(1, 2, 3, 4, 5));
    }

    @Test
    void quotedNumbersAreReadSoNaNAndInfinitySurviveJson() {
        // An altitude written as the string "NaN" means "no altitude"; a quoted longitude is still a number.
        assertThat(mapper.readValue("[\"1.5\",2,\"NaN\"]", LngLatAlt.class)).isEqualTo(new LngLatAlt(1.5, 2));
        assertThat(mapper.readValue("[1,2,\"Infinity\"]", LngLatAlt.class).getAltitude())
                .isEqualTo(Double.POSITIVE_INFINITY);
    }

    @Test
    void aValidLegacyObjectStillReads() {
        LngLatAlt full = mapper.readValue(
                "{\"longitude\":1,\"latitude\":2,\"altitude\":3,\"additionalElements\":[4,5],\"ignored\":{\"x\":[1]}}",
                LngLatAlt.class);
        LngLatAlt flat = mapper.readValue("{\"latitude\":\"2\",\"longitude\":1}", LngLatAlt.class);

        assertThat(full).isEqualTo(new LngLatAlt(1, 2, 3, 4, 5));
        assertThat(flat).isEqualTo(new LngLatAlt(1, 2));
        assertThat(flat.hasAltitude()).isFalse();
    }

    @Test
    void aCoordinateRoundTripsThroughItsOwnJsonForm() {
        for (LngLatAlt original : new LngLatAlt[] {new LngLatAlt(-0.125, 51.5), new LngLatAlt(1, 2, -3),
                new LngLatAlt(1, 2, 3, 4, 5)}) {
            assertThat(mapper.readValue(mapper.writeValueAsString(original), LngLatAlt.class)).isEqualTo(original);
        }
    }

    // ---------------------------------------------------------------- equality semantics (documented as is)

    @Test
    // the equals contract itself is under test
    @SuppressWarnings("EqualsWithItself")
    void positiveAndNegativeZeroAreDifferentCoordinates() {
        // Double.compare semantics: -0.0 < 0.0, so the two are not equal (and their hash codes differ as well).
        assertThat(new LngLatAlt(0.0, 1.0)).isNotEqualTo(new LngLatAlt(-0.0, 1.0));
        assertThat(new LngLatAlt(1.0, 0.0)).isNotEqualTo(new LngLatAlt(1.0, -0.0));
        assertThat(new LngLatAlt(1.0, 2.0, 0.0)).isNotEqualTo(new LngLatAlt(1.0, 2.0, -0.0));
        assertThat(new LngLatAlt(0.0, 1.0).equals(new LngLatAlt(0.0, 1.0))).isTrue();
    }

    @Test
    // the equals contract itself is under test
    @SuppressWarnings("EqualsWithItself")
    void aMissingAltitudeEqualsAMissingAltitude() {
        // Both altitudes are NaN, which Double.compare treats as equal to itself; so do NaN coordinates.
        assertThat(new LngLatAlt(1.0, 2.0)).isEqualTo(new LngLatAlt(1.0, 2.0, Double.NaN))
                .hasSameHashCodeAs(new LngLatAlt(1.0, 2.0, Double.NaN));
        assertThat(new LngLatAlt(Double.NaN, 2.0)).isEqualTo(new LngLatAlt(Double.NaN, 2.0));
    }

    @Test
    void everyComponentParticipatesInEqualityAndHashCode() {
        LngLatAlt base = new LngLatAlt(1, 2, 3, 4, 5);

        assertThat(base).isEqualTo(new LngLatAlt(1, 2, 3, 4, 5)).hasSameHashCodeAs(new LngLatAlt(1, 2, 3, 4, 5));
        assertThat(base).isNotEqualTo(new LngLatAlt(9, 2, 3, 4, 5));      // longitude
        assertThat(base).isNotEqualTo(new LngLatAlt(1, 9, 3, 4, 5));      // latitude
        assertThat(base).isNotEqualTo(new LngLatAlt(1, 2, 9, 4, 5));      // altitude
        assertThat(base).isNotEqualTo(new LngLatAlt(1, 2, 3, 4, 9));      // an extra
        assertThat(base).isNotEqualTo(new LngLatAlt(1, 2, 3, 4));         // fewer extras
        assertThat(base.hashCode()).isNotEqualTo(new LngLatAlt(1, 2, 3, 4, 9).hashCode());
        assertThat(base.hashCode()).isNotEqualTo(new LngLatAlt(1, 2, 3).hashCode());
    }

    @Test
    void settingNullAdditionalElementsClearsThem() {
        LngLatAlt coordinate = new LngLatAlt(1, 2, 3, 4);

        coordinate.setAdditionalElements((double[]) null);

        assertThat(coordinate.hasAdditionalElements()).isFalse();
        assertThat(coordinate.getAdditionalElements()).isEmpty();
        assertThat(new LngLatAlt(1, 2, 3, (double[]) null)).isEqualTo(new LngLatAlt(1, 2, 3));
    }

    @Test
    void theAltitudeCanBeRemovedWhenNoExtrasDependOnIt() {
        LngLatAlt coordinate = new LngLatAlt(1, 2, 3);

        coordinate.setAltitude(Double.NaN);

        assertThat(coordinate.hasAltitude()).isFalse();
        assertThat(coordinate).isEqualTo(new LngLatAlt(1, 2));
        assertThat(new LngLatAlt(1, 2, Double.NaN, new double[0])).isEqualTo(new LngLatAlt(1, 2));
    }

    @Test
    void theAltitudeCannotBeRemovedWhileExtrasDependOnIt() {
        LngLatAlt coordinate = new LngLatAlt(1, 2, 3, 4);

        assertThatThrownBy(() -> coordinate.setAltitude(Double.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThat(coordinate.getAltitude()).isEqualTo(3);
        assertThatThrownBy(() -> coordinate.setAdditionalElements(Double.NEGATIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("infinite");
        assertThat(coordinate.getAdditionalElements()).containsExactly(4.0);
    }

}
