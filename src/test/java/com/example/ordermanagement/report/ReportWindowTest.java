package com.example.ordermanagement.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.example.ordermanagement.common.BadRequestException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReportWindowTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T00:30:00Z"), ZoneId.of("America/Los_Angeles"));

    @Test
    void defaultsAreThirtyUtcDatesAndSqlUsesExclusiveNextMidnight() {
        var window = ReportWindow.resolve(null, null, CLOCK);
        assertThat(window.from()).isEqualTo(LocalDate.of(2026, 10, 30));
        assertThat(window.to()).isEqualTo(LocalDate.of(2026, 11, 28));
        assertThat(window.startInclusive()).isEqualTo(Instant.parse("2026-10-30T00:00:00Z"));
        assertThat(window.endExclusive()).isEqualTo(Instant.parse("2026-11-29T00:00:00Z"));
        assertThat(ReportWindow.resolve(null, LocalDate.of(2026, 1, 30), CLOCK).from()).isEqualTo(LocalDate.of(2026, 1, 1));
    }

    @Test
    void leapYearAndLastSupportedDateRemainRepresentableInPostgres() {
        assertThat(new ReportWindow(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)).endExclusive())
                .isEqualTo(Instant.parse("2025-01-01T00:00:00Z"));
        assertThat(new ReportWindow(LocalDate.of(9999, 12, 31), LocalDate.of(9999, 12, 31)).endExclusive())
                .isEqualTo(Instant.parse("+10000-01-01T00:00:00Z"));
    }

    @ParameterizedTest
    @CsvSource({"2026-11-03,2026-11-01", "2024-01-01,2025-01-01", "0000-01-01,0001-01-01", "9999-12-31,+10000-01-01"})
    void invalidRangesFailBeforeSql(String from, String to) {
        assertThatThrownBy(() -> new ReportWindow(LocalDate.parse(from), LocalDate.parse(to))).isInstanceOf(BadRequestException.class);
    }

    @Test
    void extremeDefaultEndCannotOverflowWhileComputingDefaultStart() {
        for (LocalDate to : new LocalDate[]{LocalDate.MIN, LocalDate.MAX}) {
            assertThatThrownBy(() -> ReportWindow.resolve(null, to, CLOCK)).isInstanceOf(BadRequestException.class);
        }
        assertThatThrownBy(() -> new ReportWindow(null, null)).isInstanceOf(BadRequestException.class);
    }

    @ParameterizedTest
    @CsvSource({"daily,0", "daily,367", "top,0", "top,101", "low,0", "low,101"})
    void directServiceCallStillRejectsInvalidLimitWithoutQuerying(String report, int limit) {
        var repository = mock(AdminReportRepository.class);
        var service = new AdminReportService(repository, CLOCK);
        assertThatThrownBy(() -> {
            switch (report) {
                case "daily" -> service.daily(null, null, limit);
                case "top" -> service.topProducts(null, null, limit);
                default -> service.lowStock(5, true, limit);
            }
        }).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void negativeThresholdDoesNotReachDatabase() {
        var repository = mock(AdminReportRepository.class);
        assertThatThrownBy(() -> new AdminReportService(repository, CLOCK).lowStock(-1, true, 20)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(repository);
    }
}
