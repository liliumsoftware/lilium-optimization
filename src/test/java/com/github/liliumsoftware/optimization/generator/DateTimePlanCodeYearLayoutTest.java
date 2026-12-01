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

package com.github.liliumsoftware.optimization.generator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the year layout {@link DateTimePlanCodeGenerator#generate(java.time.temporal.TemporalAccessor)} documents:
 * two digits for 2000 to 2099, otherwise the absolute year modulo 100 000 with at least two digits, which loses the
 * sign and every digit beyond the fifth.
 */
class DateTimePlanCodeYearLayoutTest {

    private static final String MONTH_DAY_AND_NANO_OF_DAY = "0725" + "00000000000000";

    private final DateTimePlanCodeGenerator generator = new DateTimePlanCodeGenerator();

    private String codeOfYear(int year) {
        return generator.generate(LocalDateTime.of(year, 7, 25, 0, 0, 0));
    }

    @Test
    void aYearOfThisCenturyTakesTwoDigits() {
        assertThat(codeOfYear(2026)).hasSize(25).startsWith("26" + MONTH_DAY_AND_NANO_OF_DAY);
        assertThat(codeOfYear(2000)).hasSize(25).startsWith("00" + MONTH_DAY_AND_NANO_OF_DAY);
        assertThat(codeOfYear(2099)).hasSize(25).startsWith("99" + MONTH_DAY_AND_NANO_OF_DAY);
    }

    @Test
    void aFourDigitYearOutsideThisCenturyIsWrittenInFull() {
        assertThat(codeOfYear(1999)).hasSize(27).startsWith("1999" + MONTH_DAY_AND_NANO_OF_DAY);
        assertThat(codeOfYear(2100)).hasSize(27).startsWith("2100" + MONTH_DAY_AND_NANO_OF_DAY);
    }

    @ParameterizedTest
    @ValueSource(ints = {5, -5, 100_005, 2005})
    void theSignAndTheDigitsBeyondTheFifthAreLost(int year) {
        // Documented information loss: these four years are indistinguishable in a code.
        assertThat(codeOfYear(year)).hasSize(25).startsWith("05" + MONTH_DAY_AND_NANO_OF_DAY);
    }

}
