package com.example.ordermanagement.product;

import com.example.ordermanagement.common.PageResponse;
import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.inventory.IdempotentInventoryService;
import com.example.ordermanagement.inventory.AdjustStockRequest;
import com.example.ordermanagement.inventory.StockMovementQuery;
import com.example.ordermanagement.inventory.StockMovementResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/products")
@Validated
@ApiResponses({
        @ApiResponse(responseCode = "401", ref = "#/components/responses/Unauthorized"),
        @ApiResponse(responseCode = "403", ref = "#/components/responses/Forbidden"),
        @ApiResponse(responseCode = "400", ref = "#/components/responses/BadRequest"),
        @ApiResponse(responseCode = "500", ref = "#/components/responses/InternalError")
})
public class ProductController {
    private final ProductService productService;
    private final IdempotentInventoryService inventory;

    public ProductController(ProductService productService, IdempotentInventoryService inventory) {
        this.productService = productService;
        this.inventory = inventory;
    }

    @PostMapping
    @Operation(tags = "Products", summary = "Create a product", description = "ADMIN only. Records INITIAL_STOCK in the same transaction. "
            + "The application never loads demo data automatically.")
    @ApiResponse(responseCode = "201", description = "Created product", useReturnTypeSchema = true,
            headers = @Header(name = "Location", description = "Created product URL", schema = @Schema(type = "string")))
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody ProductRequest request) {
        ProductResponse result = productService.create(request);
        return ResponseEntity.created(URI.create("/api/products/" + result.id())).body(result);
    }

    @GetMapping
    @SecurityRequirements
    @Operation(tags = "Products", summary = "Search and paginate products", description = "Public catalog returns active products only, even for ADMIN. "
            + "Client active parameters cannot expose inactive products; use the ADMIN catalog. All filters are optional and combined with AND. "
            + "Filtering, counting, sorting, and pagination run in PostgreSQL. Price bounds are inclusive and nonnegative; "
            + "minPrice must not exceed maxPrice. page * size must fit a signed 32-bit integer. "
            + "Non-ID sorts append ID ascending as a stable tie-breaker.")
    @ApiResponse(responseCode = "200", description = "Filtered product page", useReturnTypeSchema = true)
    public PageResponse<ProductResponse> findAll(
            @Parameter(description = "Case-insensitive literal name substring; trimmed, at most 120 characters", example = "keyboard",
                    schema = @Schema(maxLength = 120))
            @RequestParam(required = false) String keyword,
            @Parameter(description = "Inclusive lower price bound", example = "10.00", schema = @Schema(minimum = "0"))
            @RequestParam(required = false) BigDecimal minPrice,
            @Parameter(description = "Inclusive upper price bound", example = "100.00", schema = @Schema(minimum = "0"))
            @RequestParam(required = false) BigDecimal maxPrice,
            @Parameter(description = "true: stock > 0; false: stock = 0; omitted: either")
            @RequestParam(required = false) Boolean inStock,
            @Parameter(description = "Zero-based page number")
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Page size from 1 to 100")
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @Parameter(description = "field[,asc|desc]; fields: id, name, price, stockQuantity; omitted direction is asc",
                    example = "price,asc")
            @RequestParam(defaultValue = "id,asc") String sort) {
        return productService.findAll(new ProductSearchQuery(keyword, minPrice, maxPrice, inStock, page, size, sort));
    }

    @GetMapping("/{id}")
    @SecurityRequirements
    @Operation(tags = "Products", summary = "Get a product", description = "Public route: inactive and missing products both return 404, including for ADMIN callers.")
    @ApiResponse(responseCode = "200", description = "Product details", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    public ProductResponse getById(@PathVariable @Positive Long id) {
        return productService.getById(id);
    }

    @PatchMapping("/{id}/availability")
    @Operation(tags = "Products", summary = "Change product sale availability", description = "ADMIN only. Sets active under the same product write lock as ordering. "
            + "Repeated requests keep the same state; no stock change or inventory movement. Inactive products are hidden from public reads and new orders return 409. "
            + "Existing orders/history remain intact. ADMIN can reactivate, update metadata or restock inactive products.")
    @ApiResponse(responseCode = "200", description = "Product with the requested availability", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    @ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ProductResponse changeAvailability(@PathVariable @Positive Long id, @Valid @RequestBody ProductAvailabilityRequest request) {
        return productService.changeAvailability(id, request);
    }

    @PutMapping("/{id}")
    @Operation(tags = "Products", summary = "Replace product metadata", description = "ADMIN only. Accepts name, description and price, plus optional expectedMetadataRevision. "
            + "Optional expectedMetadataRevision detects stale metadata edits with 409 after locking; omit it for unconditional legacy updates. "
            + "stockQuantity and active are unknown fields and return 400, even if unchanged. Locks the product; stock and availability are preserved. "
            + "Use restock to add inventory, adjust-stock for signed corrections, and availability PATCH to change sale status. Existing order price snapshots are preserved.")
    @ApiResponse(responseCode = "200", description = "Updated product", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    @ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ProductResponse update(@PathVariable @Positive Long id, @Valid @RequestBody UpdateProductRequest request) {
        return productService.update(id, request);
    }

    @PostMapping("/{id}/restock")
    @Operation(tags = "Inventory", summary = "Restock a product", description = "ADMIN only. Adds a positive quantity and a MANUAL_RESTOCK movement "
            + "atomically under a product write lock. Stock overflow returns 409. Optional Idempotency-Key is scoped per ADMIN across both inventory operations: "
            + "same key and normalized payload replays the original product snapshot with 200; different operation, product, quantity or reason returns 409. "
            + "Without a key, repeating a successful call adds stock again. Failed transactions do not consume keys; successful receipts are retained indefinitely.")
    @ApiResponse(responseCode = "200", description = "Product with updated stock, or original keyed snapshot", useReturnTypeSchema = true,
            headers = @Header(name = "Idempotency-Replayed", description = "true for replay; false for new keyed calls; absent without a key",
                    schema = @Schema(type = "boolean")))
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    @ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ResponseEntity<ProductResponse> restock(@PathVariable @Positive Long id, @Valid @RequestBody RestockRequest request,
            @Parameter(description = "Optional retry key: 1-128 ASCII letters, digits, '.', '_', ':', '-'")
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        if (key == null) { return ResponseEntity.ok(productService.restock(id, request)); }
        var result = inventory.restock(key, id, request);
        return ResponseEntity.ok().header("Idempotency-Replayed", Boolean.toString(result.replayed())).body(result.response());
    }

    @PostMapping("/{id}/adjust-stock")
    @Operation(tags = "Inventory", summary = "Adjust product stock", description = "ADMIN only. Applies a signed, nonzero delta and records MANUAL_ADJUSTMENT "
            + "with a required reason and no order reference, atomically under a product write lock. "
            + "Checks the result using long arithmetic before changing stock: negative stock or overflow above 2147483647 returns 409. "
            + "Works for active and inactive products without changing availability. Optional Idempotency-Key uses the same user-scoped inventory key space as restock. "
            + "Same key/payload returns the original snapshot with 200; different operation/product/delta/reason returns 409. Without a key, repeating applies the delta again.")
    @ApiResponse(responseCode = "200", description = "Product with adjusted stock, or original keyed snapshot", useReturnTypeSchema = true,
            headers = @Header(name = "Idempotency-Replayed", description = "true for replay; false for new keyed calls; absent without a key",
                    schema = @Schema(type = "boolean")))
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    @ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ResponseEntity<ProductResponse> adjustStock(@PathVariable @Positive Long id, @Valid @RequestBody AdjustStockRequest request,
            @Parameter(description = "Optional retry key, shared with restock per ADMIN; retained indefinitely")
            @RequestHeader(name = "Idempotency-Key", required = false) String key) {
        if (key == null) { return ResponseEntity.ok(productService.adjustStock(id, request)); }
        var result = inventory.adjustStock(key, id, request);
        return ResponseEntity.ok().header("Idempotency-Replayed", Boolean.toString(result.replayed())).body(result.response());
    }

    @GetMapping("/{id}/stock-movements")
    @Operation(tags = "Inventory", summary = "Get paginated inventory history", description = "ADMIN only. Product-scoped history, newest first by default. "
            + "Sorts timestamp ties by ID in the same direction. Legacy products can have no history: no backfill is performed. "
            + "page * size must fit a signed 32-bit integer.")
    @ApiResponse(responseCode = "200", description = "Inventory movement page", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    public PageResponse<StockMovementResponse> stockMovements(@PathVariable @Positive Long id,
            @Parameter(description = "Zero-based page number")
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Page size from 1 to 100")
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @Parameter(description = "Only createdAt[,asc|desc]; omitted direction is desc", example = "createdAt,desc")
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        return productService.stockMovements(id, new StockMovementQuery(page, size, sort));
    }

    @DeleteMapping("/{id}")
    @Operation(tags = "Products", summary = "Delete an unreferenced legacy product", description = "ADMIN only. Returns 409 when any order item or inventory "
            + "movement references the product. Newly created products have INITIAL_STOCK history and cannot be deleted.")
    @ApiResponse(responseCode = "204", description = "Product deleted; empty response")
    @ApiResponse(responseCode = "404", ref = "#/components/responses/NotFound")
    @ApiResponse(responseCode = "409", ref = "#/components/responses/Conflict")
    public ResponseEntity<Void> delete(@PathVariable @Positive Long id) {
        productService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
