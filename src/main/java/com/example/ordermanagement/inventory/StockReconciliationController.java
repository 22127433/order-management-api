package com.example.ordermanagement.inventory;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.constraints.Positive;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products/{id}/stock-reconciliation")
@Validated
@ApiResponses({
        @ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest"),
        @ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized"),
        @ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden"),
        @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound"),
        @ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
})
public class StockReconciliationController {
    private final StockReconciliationService service;

    public StockReconciliationController(StockReconciliationService service) { this.service = service; }

    @GetMapping
    @Operation(tags = "Inventory", summary = "Reconcile a product's stock history", description = "ADMIN only, including inactive products. "
            + "Read-only SQL aggregation in one database snapshot; entries are ordered by ID, independent of clock changes. "
            + "Checks before/delta/after balances, adjacent entry continuity and latest recorded stock versus current stock. "
            + "CONSISTENT requires opening INITIAL_STOCK and no detected mismatch; missing opening history is INCOMPLETE_HISTORY unless a mismatch is detected. "
            + "No history produces null lastRecordedStock/matchesCurrentStock. INCONSISTENT is a successful diagnostic response (200), not a repair or proof of tamper resistance.")
    @ApiResponse(responseCode = "200", description = "Stock checks, including any detected inconsistency", useReturnTypeSchema = true)
    public StockReconciliationResponse reconcile(@PathVariable @Positive Long id) { return service.reconcile(id); }
}
