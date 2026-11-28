package com.example.ordermanagement.report;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Current stock snapshot, not historical inventory. stockQuantity <= threshold (including zero); order stockQuantity ASC, id ASC.")
public record LowStockResponse(int threshold, boolean active, int limit, List<Product> products) {
    @Schema(name = "LowStockProduct")
    public record Product(Long productId, String name, int stockQuantity, boolean active) { }
}
