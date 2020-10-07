package com.github.liliumsoftware.optimization;

import com.github.liliumsoftware.optimization.generator.DateTimePlanCodeGenerator;
import com.github.liliumsoftware.optimization.support.CancelSpyLocalSearch;
import com.github.liliumsoftware.optimization.support.MatrixCostCalculation;
import com.github.liliumsoftware.optimization.support.TestRunner;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins that {@link BaseAlgorithmRunner#interrupt(Duration)} accepts every budget: one too long to be added to the
 * start instant (it used to throw an {@code ArithmeticException} or a {@code DateTimeException}) simply never elapses.
 */
class BaseAlgorithmRunnerInterruptBudgetTest {

    private final CancelSpyLocalSearch localSearch = new CancelSpyLocalSearch();
    private final TestRunner runner = new TestRunner(new MatrixCostCalculation(), new DateTimePlanCodeGenerator(),
            List.of(localSearch), List.of());

    @Test
    void aBudgetBeyondTheRangeOfInstantNeverElapses() {
        List<Duration> unlimited = List.of(ChronoUnit.FOREVER.getDuration(), Duration.ofDays(365L * 2_000_000_000L),
                Duration.ofSeconds(Long.MAX_VALUE));

        for (Duration budget : unlimited) {
            runner.interrupt(budget);

            assertThat(runner.interrupted()).as("budget %s", budget).isFalse();
            assertThat(localSearch.isInterrupted()).as("budget %s", budget).isFalse();
        }
    }

    @Test
    void aLongBudgetDoesNotInterruptAndAnExhaustedOneDoes() {
        runner.interrupt(Duration.ofDays(365));
        assertThat(runner.interrupted()).isFalse();
        assertThat(localSearch.isInterrupted()).isFalse();

        // "more than the budget has elapsed": wait for the clock to tick past the start, whatever its resolution
        while (!Instant.now().isAfter(runner.startInstant)) {
            Thread.onSpinWait();
        }
        runner.interrupt(Duration.ZERO);
        assertThat(runner.interrupted()).isTrue();
        assertThat(localSearch.isInterrupted()).isTrue();
    }

}
