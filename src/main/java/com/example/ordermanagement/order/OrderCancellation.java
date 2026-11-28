package com.example.ordermanagement.order;

import com.example.ordermanagement.common.ResourceNotFoundException;
import com.example.ordermanagement.inventory.StockMovement;
import com.example.ordermanagement.inventory.StockMovementRepository;
import com.example.ordermanagement.product.Product;
import com.example.ordermanagement.product.ProductRepository;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal shared operation. Callers must already hold the order's write lock. */
@Component
public class OrderCancellation {
    private final ProductRepository products;
    private final StockMovementRepository movements;

    public OrderCancellation(ProductRepository products, StockMovementRepository movements) {
        this.products = products;
        this.movements = movements;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreStockAndCancel(CustomerOrder order) {
        order.ensureCancellable();
        Map<Long, Integer> quantities = new TreeMap<>();
        order.getItems().forEach(item -> quantities.put(item.getProduct().getId(), item.getQuantity()));
        Map<Long, Product> locked = new TreeMap<>();
        // Same order -> ascending product IDs as manual cancellation; never the reverse.
        for (Long id : quantities.keySet()) {
            locked.put(id, products.findByIdForUpdate(id)
                    .orElseThrow(() -> new ResourceNotFoundException("Product", id)));
        }
        quantities.forEach((id, quantity) -> locked.get(id).ensureStockCanBeRestored(quantity));
        quantities.forEach((id, quantity) -> {
            Product product = locked.get(id);
            int before = product.getStockQuantity();
            product.restoreStock(quantity);
            movements.save(StockMovement.cancellation(product, order, quantity, before));
        });
        order.cancel();
    }
}
