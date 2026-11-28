package com.example.ordermanagement.report;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "Delivered-order value grouped by UTC ORDER CREATION date, not delivery/payment date. Only nonempty days, oldest first; limit truncates days, not input orders.")
public record DailySalesResponse(ReportPeriod period, int limit, List<Day> days) {
    @Schema(name = "DailySalesDay")
    public record Day(LocalDate date, long deliveredOrders, BigDecimal deliveredOrderValue) { }
}
