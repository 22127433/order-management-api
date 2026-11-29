package com.example.ordermanagement.order;

import com.example.ordermanagement.common.BadRequestException;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Optional lifecycle body. Omit the body, use {}, or use reason=null for no reason. "
        + "The target status and actor are always chosen by the endpoint and authenticated principal.")
public record OrderStatusChangeRequest(
        @Size(max = 500) @Schema(nullable = true, maxLength = 500, example = "Ready for fulfillment",
                description = "Optional, trimmed; must be nonblank when supplied") String reason) {
    public OrderStatusChangeRequest {
        reason = reason == null ? null : reason.strip();
        if (reason != null && (reason.isEmpty() || reason.length() > 500)) {
            throw new BadRequestException("Optional reason must contain 1 to 500 characters");
        }
    }
}
