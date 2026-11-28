package com.example.ordermanagement.order;

import java.time.Clock;
import java.time.Instant;
import com.example.ordermanagement.observability.CommittedBusinessLog;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Internal system operation, deliberately independent of HTTP roles and user impersonation. */
@Service
public class OrderExpirationWorker {
    private final OrderRepository orders;
    private final OrderCancellation cancellation;
    private final OrderStatusHistoryRepository history;
    private final Clock clock;

    public OrderExpirationWorker(OrderRepository orders, OrderCancellation cancellation,
                                 OrderStatusHistoryRepository history, Clock clock) {
        this.orders = orders;
        this.cancellation = cancellation;
        this.history = history;
        this.clock = clock;
    }

    // A separate proxied bean makes each order an independent atomic transaction.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean expire(Long id, Instant cutoff) {
        CustomerOrder order = orders.findByIdForUpdate(id).orElse(null);
        if (order == null || order.getStatus() != OrderStatus.CREATED || order.getCreatedAt().isAfter(cutoff)) {
            return false;
        }
        cancellation.restoreStockAndCancel(order);
        history.save(OrderStatusHistory.expired(order, clock.instant()));
        CommittedBusinessLog.orderTransition(order.getId(), OrderStatus.CREATED, OrderStatus.CANCELLED,
                OrderStatusActorType.SYSTEM);
        return true;
    }
}
