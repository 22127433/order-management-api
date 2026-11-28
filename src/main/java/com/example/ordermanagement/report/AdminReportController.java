package com.example.ordermanagement.report;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/reports")
@Tag(name = "Admin Reports", description = "ADMIN only. Delivered-order values are not payment revenue. Sales use UTC creation-date cohorts; inventory reports distinguish current stock from historical manual movements.")
@ApiResponses({@ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest"),
        @ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized"),
        @ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden"),
        @ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")})
public class AdminReportController {
    private static final String FROM = "Inclusive ISO date YYYY-MM-DD, UTC; default 29 days before to. Years 0001-9999; from <= to, at most 366 inclusive days.";
    private static final String TO = "Inclusive ISO date YYYY-MM-DD, UTC; default today's UTC date. SQL uses start-of-from <= timestamp < start-of-day-after-to.";
    private final AdminReportService reports;
    public AdminReportController(AdminReportService reports) { this.reports = reports; }

    @GetMapping("/sales/summary")
    @Operation(summary = "Summarize orders and delivered-order value", description = "ADMIN only. All orders created in the UTC date range contribute to counts by CURRENT status; "
            + "only currently DELIVERED orders contribute persisted totalAmount to sum/average. Includes legacy unowned orders. CANCELLED and unfulfilled orders contribute no value. "
            + "Average rounds half up to two decimals; empty totals/average are zero. ORDER_CREATED_AT basis, not delivery date or payment revenue.")
    @ApiResponse(responseCode = "200", description = "Order counts and delivered-order values", useReturnTypeSchema = true)
    public SalesSummaryResponse summary(
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.summary(from, to);
    }

    @GetMapping("/sales/daily")
    @Operation(summary = "Group delivered-order value by creation day", description = "ADMIN only. Currently DELIVERED orders, grouped by UTC ORDER_CREATED_AT date; "
            + "sums original order totals, not payment revenue. CANCELLED and unfulfilled orders excluded. Nonempty days only, date ASC; limit caps output days after aggregation. Includes legacy orders.")
    @ApiResponse(responseCode = "200", description = "Bounded daily aggregates; empty days list when no matches", useReturnTypeSchema = true)
    public DailySalesResponse daily(
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Maximum nonempty days, earliest first; 1-366") @RequestParam(defaultValue = "31") @Min(1) @Max(366) int limit) {
        return reports.daily(from, to, limit);
    }

    @GetMapping("/sales/top-products")
    @Operation(summary = "Rank top-selling products in delivered orders", description = "ADMIN only. UTC ORDER_CREATED_AT range and currently DELIVERED orders only. "
            + "Ranks summed item quantity DESC, product ID ASC; money sums original item subtotals, not current prices or payment revenue. Includes inactive products/legacy orders; names and active flags are current metadata.")
    @ApiResponse(responseCode = "200", description = "Bounded product aggregates; empty list when no matches", useReturnTypeSchema = true)
    public TopProductsResponse topProducts(
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Maximum products, 1-100") @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit) {
        return reports.topProducts(from, to, limit);
    }

    @GetMapping("/inventory/low-stock")
    @Operation(summary = "List products at or below a stock threshold", description = "ADMIN only. Current stock, including zero, not a historical date-range report. "
            + "active=true selects active products; false selects inactive only. Sort stockQuantity ASC, id ASC; database filtering and limit, no entity graph.")
    @ApiResponse(responseCode = "200", description = "Bounded current low-stock products; empty list when no matches", useReturnTypeSchema = true)
    public LowStockResponse lowStock(
            @Parameter(description = "Inclusive nonnegative stock threshold") @RequestParam(defaultValue = "5") @Min(0) int threshold,
            @Parameter(description = "Sale availability to select; default true") @RequestParam(defaultValue = "true") boolean active,
            @Parameter(description = "Maximum products, 1-100") @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return reports.lowStock(threshold, active, limit);
    }

    @GetMapping("/inventory/adjustments")
    @Operation(summary = "Summarize manual inventory movements", description = "ADMIN only. UTC STOCK_MOVEMENT_CREATED_AT range; MANUAL_RESTOCK and MANUAL_ADJUSTMENT only, across active/inactive products. "
            + "Counts and sums added/removed magnitudes and signed net quantities in PostgreSQL; always two type rows, zero when empty. Excludes initial stock and order movements. "
            + "This is not historical stock reconstruction: pre-journal changes were not backfilled.")
    @ApiResponse(responseCode = "200", description = "Manual movement totals by type", useReturnTypeSchema = true)
    public StockAdjustmentSummaryResponse adjustments(
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.adjustments(from, to);
    }
}
