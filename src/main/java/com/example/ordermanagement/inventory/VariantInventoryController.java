package com.example.ordermanagement.inventory;

import com.example.ordermanagement.common.PageResponse;
import com.example.ordermanagement.product.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController @RequestMapping("/api/admin/variants") @PreAuthorize("hasRole('ADMIN')")
@Tag(name="SKU inventory",description="ADMIN only; stock changes and journal entries share a transaction, optional durable Idempotency-Key")
public class VariantInventoryController {
    private final VariantInventoryService inventory;private final CatalogService catalog;
    public VariantInventoryController(VariantInventoryService inventory,CatalogService catalog){this.inventory=inventory;this.catalog=catalog;}
    @GetMapping("/{id}") public CatalogModels.Variant get(@PathVariable Long id){return catalog.variant(id);}
    @PostMapping("/{id}/restock") public ResponseEntity<CatalogModels.Variant> restock(@PathVariable Long id,@Valid @RequestBody RestockRequest body,@RequestHeader(name="Idempotency-Key",required=false) String key){return response(inventory.change(id,body.quantity(),body.reason(),key,true));}
    @PostMapping("/{id}/adjust-stock") public ResponseEntity<CatalogModels.Variant> adjust(@PathVariable Long id,@Valid @RequestBody AdjustStockRequest body,@RequestHeader(name="Idempotency-Key",required=false) String key){return response(inventory.change(id,body.delta(),body.reason(),key,false));}
    @GetMapping("/{id}/stock-movements") public PageResponse<StockMovementResponse> history(@PathVariable Long id,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size){return inventory.history(id,page,size);}
    @GetMapping("/{id}/stock-reconciliation") public StockReconciliationResponse reconcile(@PathVariable Long id){return inventory.reconcile(id);}
    private ResponseEntity<CatalogModels.Variant> response(VariantInventoryService.Result r){return ResponseEntity.ok().header("Idempotency-Replayed",Boolean.toString(r.replayed())).body(r.variant());}
}
