package com.example.ordermanagement.report;

import com.example.ordermanagement.order.OrderStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.Map;

@Schema(description = "Creation-cohort order statistics at query time, including legacy unowned orders. DELIVERED value is not payment revenue; other statuses do not contribute monetary value.")
public record SalesSummaryResponse(ReportPeriod period, long totalOrders,
        @Schema(description = "All five current statuses are always present, including zero counts") Map<OrderStatus, Long> ordersByStatus,
        long deliveredOrders,
        @Schema(description = "Sum of persisted totals for currently DELIVERED orders created in the period; zero when empty") BigDecimal deliveredOrderValue,
        @Schema(description = "SQL AVG of the same delivered totals, rounded to two decimal places (half up); zero when empty") BigDecimal averageDeliveredOrderValue) {
    public SalesSummaryResponse { ordersByStatus = Map.copyOf(ordersByStatus); }
}
