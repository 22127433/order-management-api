package com.example.ordermanagement.report;

import com.example.ordermanagement.common.BadRequestException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** Inclusive UTC calendar dates, converted to a half-open timestamp range for SQL. */
public record ReportWindow(LocalDate from, LocalDate to) {
    public ReportWindow {
        if (from == null || to == null || from.getYear() < 1 || to.getYear() < 1
                || from.getYear() > 9999 || to.getYear() > 9999 || from.isAfter(to)
                || ChronoUnit.DAYS.between(from, to) > 365) {
            throw new BadRequestException("from/to must be dates in years 0001-9999, from <= to, and span at most 366 inclusive UTC days");
        }
    }

    public static ReportWindow resolve(LocalDate from, LocalDate to, Clock clock) {
        LocalDate last = to == null ? LocalDate.now(clock.withZone(ZoneOffset.UTC)) : to;
        if (last.getYear() < 1 || last.getYear() > 9999) {
            throw new BadRequestException("to must be a date in years 0001-9999");
        }
        return new ReportWindow(from == null ? last.minusDays(29) : from, last);
    }

    public Instant startInclusive() { return from.atStartOfDay(ZoneOffset.UTC).toInstant(); }
    public Instant endExclusive() { return to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant(); }

    public static int limit(int limit, int maximum) {
        if (limit < 1 || limit > maximum) {
            throw new BadRequestException("limit must be between 1 and " + maximum);
        }
        return limit;
    }
}
