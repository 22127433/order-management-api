package com.example.ordermanagement.report;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Products ranked by quantity in currently DELIVERED orders created in the period; ties use product ID ascending. Includes inactive products and legacy orders.")
public record TopProductsResponse(ReportPeriod period, int limit, List<Product> products) {
    @Schema(name = "TopSellingProduct", description = "Name/active are current catalog metadata; money sums order-item subtotal snapshots, never current product prices. Not payment revenue.")
    public record Product(Long productId, String name, boolean active, long deliveredQuantity,
                          BigDecimal deliveredItemValue) { }
}
