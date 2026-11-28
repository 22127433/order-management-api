package com.example.ordermanagement.observability;

import com.example.ordermanagement.inventory.StockMovementType;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.order.OrderStatusActorType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Diagnostic logs, not a durable audit journal. Capture scalars, never managed entities or client text. */
public final class CommittedBusinessLog {
    private static final Logger LOG = LoggerFactory.getLogger(CommittedBusinessLog.class);

    private CommittedBusinessLog() { }

    public static void orderCreated(Long orderId) {
        afterCommit(() -> LOG.info("event=order_created orderId={} status=CREATED", orderId));
    }

    public static void orderTransition(Long orderId, OrderStatus previous, OrderStatus next, OrderStatusActorType actor) {
        afterCommit(() -> LOG.info("event=order_status_changed orderId={} from={} to={} actorType={}",
                orderId, previous, next, actor));
    }

    public static void stockChanged(Long productId, StockMovementType type, int delta, int before, int after) {
        afterCommit(() -> LOG.info("event=stock_changed productId={} type={} delta={} before={} after={}",
                productId, type, delta, before, after));
    }

    private static void afterCommit(Runnable event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            LOG.debug("event=business_log_skipped reason=no_active_transaction");
            return;
        }
        String correlationId = MDC.get(RequestCorrelationFilter.MDC_KEY);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                String previous = MDC.get(RequestCorrelationFilter.MDC_KEY);
                try {
                    if (correlationId == null) { MDC.remove(RequestCorrelationFilter.MDC_KEY); }
                    else { MDC.put(RequestCorrelationFilter.MDC_KEY, correlationId); }
                    event.run();
                } finally {
                    if (previous == null) { MDC.remove(RequestCorrelationFilter.MDC_KEY); }
                    else { MDC.put(RequestCorrelationFilter.MDC_KEY, previous); }
                }
            }
        });
    }
}
