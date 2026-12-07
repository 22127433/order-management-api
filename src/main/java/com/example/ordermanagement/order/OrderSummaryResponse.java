package com.example.ordermanagement.order;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;

@Schema(description = "Order list projection; no items or user entity are loaded. Use GET /api/orders/{id} for details.")
public record OrderSummaryResponse(@Schema(example = "1") Long id, OrderStatus status,
        @com.fasterxml.jackson.annotation.JsonFormat(shape=com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING)
        @Schema(type="string",example = "119.80", description = "Exact persisted order value; currency is unknown for legacy orders") BigDecimal totalAmount,
        @Schema(example = "2026-11-21T10:00:00Z") Instant createdAt,
        @Schema(nullable=true,description="VND for storefront checkout; unknown for legacy/direct orders") String currency) {
    public OrderSummaryResponse(Long id,OrderStatus status,BigDecimal totalAmount,Instant createdAt){this(id,status,totalAmount,createdAt,null);}
}
