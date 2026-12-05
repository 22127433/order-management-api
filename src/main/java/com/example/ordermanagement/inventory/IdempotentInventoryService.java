package com.example.ordermanagement.inventory;

import com.example.ordermanagement.common.BadRequestException;
import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.product.ProductResponse;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.security.CurrentUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.function.Supplier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class IdempotentInventoryService {
    private final ProductService products;
    private final InventoryIdempotencyRepository receipts;
    private final ObjectMapper mapper;
    private final CurrentUser currentUser;

    public IdempotentInventoryService(ProductService products, InventoryIdempotencyRepository receipts,
                                     ObjectMapper mapper, CurrentUser currentUser) {
        this.products = products;
        this.receipts = receipts;
        this.mapper = mapper;
        this.currentUser = currentUser;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryChangeResult restock(String key, Long productId, RestockRequest request) {
        return execute(key, new Command(StockMovementType.MANUAL_RESTOCK, productId, request.quantity(), request.reason()),
                () -> products.restock(productId, request));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryChangeResult adjustStock(String key, Long productId, AdjustStockRequest request) {
        return execute(key, new Command(StockMovementType.MANUAL_ADJUSTMENT, productId, request.delta(), request.reason()),
                () -> products.adjustStock(productId, request));
    }

    private InventoryChangeResult execute(String key, Command command, Supplier<ProductResponse> operation) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new BadRequestException("Idempotency-Key must contain 1 to 128 ASCII letters, digits, '.', '_', ':', or '-'");
        }
        Long userId = currentUser.id();
        try {
            String payload = mapper.writeValueAsString(command);
            if (!receipts.claim(userId, key, payload)) {
                var stored = receipts.findCompleted(userId, key);
                if (!stored.canonicalPayload().equals(payload)) {
                    throw new ConflictException("Idempotency-Key was already used with a different inventory operation or payload");
                }
                return new InventoryChangeResult(mapper.readValue(stored.responseBody(), ProductResponse.class), true);
            }
            // Another proxied bean joins this transaction; claim precedes the product-row lock.
            ProductResponse response = operation.get();
            receipts.complete(userId, key, command.productId(), mapper.writeValueAsString(response));
            return new InventoryChangeResult(response, false);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Cannot encode or decode the stored inventory response", exception);
        }
    }

    private record Command(StockMovementType operation, Long productId, Integer delta, String reason) { }
}
