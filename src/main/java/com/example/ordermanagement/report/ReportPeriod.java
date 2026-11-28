package com.example.ordermanagement.report;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;

@Schema(description = "Inclusive calendar dates, interpreted in UTC. Sales filter order creation time and current DELIVERED status, not payment or delivery time.")
public record ReportPeriod(LocalDate from, LocalDate to, String timezone, DateBasis dateBasis) {
    public enum DateBasis { ORDER_CREATED_AT, STOCK_MOVEMENT_CREATED_AT }

    public static ReportPeriod from(ReportWindow window, DateBasis basis) {
        return new ReportPeriod(window.from(), window.to(), "UTC", basis);
    }
}
