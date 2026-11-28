package com.example.ordermanagement.order;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

@Schema(description = "Read-only order status event. Actor comes from the authenticated principal, never from client input.")
public record OrderStatusHistoryResponse(Long id, Long orderId,
        @Schema(nullable = true, description = "Null only for an order creation event") OrderStatus previousStatus,
        OrderStatus newStatus, @Schema(description = "UTC instant of the event") Instant changedAt,
        @Schema(description = "ID of the user who created or transitioned the order; no email or credentials") Long performedById,
        @Schema(nullable = true, description = "Optional reason, absent for creation") String reason) {
    public static OrderStatusHistoryResponse from(OrderStatusHistory history) {
        return new OrderStatusHistoryResponse(history.getId(), history.getOrder().getId(), history.getPreviousStatus(),
                history.getNewStatus(), history.getChangedAt(), history.getPerformedBy().getId(), history.getReason());
    }
}
