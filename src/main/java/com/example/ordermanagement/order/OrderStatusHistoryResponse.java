package com.example.ordermanagement.order;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

@Schema(description = "Read-only order status event. USER actors come from the principal; SYSTEM denotes automatic expiration. Never supplied by clients.")
public record OrderStatusHistoryResponse(Long id, Long orderId,
        @Schema(nullable = true, description = "Null only for an order creation event") OrderStatus previousStatus,
        OrderStatus newStatus, @Schema(description = "UTC instant of the event") Instant changedAt,
        @Schema(nullable = true, description = "Authenticated user ID; null for SYSTEM events; no email or credentials") Long performedById,
        @Schema(nullable = true, description = "Optional reason, absent for creation") String reason,
        OrderStatusActorType actorType) {
    public static OrderStatusHistoryResponse from(OrderStatusHistory history) {
        return new OrderStatusHistoryResponse(history.getId(), history.getOrder().getId(), history.getPreviousStatus(),
                history.getNewStatus(), history.getChangedAt(),
                history.getPerformedBy() == null ? null : history.getPerformedBy().getId(), history.getReason(), history.getActorType());
    }
}
