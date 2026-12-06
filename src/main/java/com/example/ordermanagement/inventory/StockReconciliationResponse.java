package com.example.ordermanagement.inventory;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Read-only, single-snapshot stock checks. Missing opening history is incomplete, not assumed zero. No automatic repair.")
public record StockReconciliationResponse(
        Long productId, int currentStock, long movementCount, boolean hasInitialStock,
        @Schema(description = "Adjacent movements whose previous stockAfter differs from next stockBefore, ordered by ID")
        long chainBreaks,
        @Schema(description = "Entries whose stockBefore + quantityDelta differs from stockAfter") long invalidBalances,
        @Schema(nullable = true, description = "Latest movement stockAfter; null when no history exists") Integer lastRecordedStock,
        @Schema(nullable = true, description = "null when no history exists") Boolean matchesCurrentStock,
        Status status) {
    public enum Status { CONSISTENT, INCONSISTENT, INCOMPLETE_HISTORY }
}
