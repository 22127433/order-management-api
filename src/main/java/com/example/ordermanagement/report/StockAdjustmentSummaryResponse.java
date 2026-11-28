package com.example.ordermanagement.report;

import com.example.ordermanagement.inventory.StockMovementType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Manual movement totals across all products by movement creation time. Always two rows, even when empty. Not stock reconciliation; older pre-journal changes were not backfilled.")
public record StockAdjustmentSummaryResponse(ReportPeriod period, List<Movement> movements) {
    @Schema(name = "ManualMovementSummary", description = "MANUAL_ADJUSTMENT and MANUAL_RESTOCK only. Added/removed quantities are nonnegative magnitudes; netQuantity is signed. Order deductions/cancellations and initial stock are excluded.")
    public record Movement(StockMovementType type, long movementCount, long addedQuantity, long removedQuantity,
                           long netQuantity) { }
}
