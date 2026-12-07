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
        if(order.getItems().stream().anyMatch(i->i.getVariant().getId()!=null)){products.lockVariants(locked.keySet());}
        // Every writer first holds the parent product lock; SKU state is then serialized under it.
        var selected=order.getItems().stream().sorted(java.util.Comparator.comparing((OrderItem i)->i.getProduct().getId())
                .thenComparing(i->i.getVariant().getId(),java.util.Comparator.nullsFirst(Long::compareTo))).toList();
        for(var item:selected) {
            if((long)item.getVariant().getStockQuantity()+item.getQuantity()>Integer.MAX_VALUE) {
                throw new com.example.ordermanagement.common.ConflictException("Restoring stock would exceed the limit");
            }
        }
        for(var item:selected) {
            var variant=item.getVariant();int before=variant.getStockQuantity();variant.adjust(item.getQuantity());
            movements.save(StockMovement.forVariant(variant,com.example.ordermanagement.inventory.StockMovementType.ORDER_CANCELLATION,
                item.getQuantity(),before,order,null));
        }
        order.cancel();
    }
}
