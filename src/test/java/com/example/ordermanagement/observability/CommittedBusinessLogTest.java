package com.example.ordermanagement.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ordermanagement.inventory.StockMovementType;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.order.OrderStatusActorType;
import com.example.ordermanagement.support.CapturedLogs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class CommittedBusinessLogTest {
    @AfterEach
    void cleanContext() {
        TransactionSynchronizationManager.clear();
        MDC.clear();
    }

    private void begin() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
    }

    @Test
    void waitsForCommitAndRestoresCapturedCorrelationContext() {
        begin();
        MDC.put("correlationId", "request-context");
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            CommittedBusinessLog.orderCreated(42L);
            assertThat(logs.messages()).isEmpty();
            MDC.put("correlationId", "callback-context");
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertThat(logs.messages()).containsExactly("event=order_created orderId=42 status=CREATED");
            assertThat(logs.events().getFirst().getMDCPropertyMap()).containsEntry("correlationId", "request-context");
            assertThat(MDC.get("correlationId")).isEqualTo("callback-context");
        }
    }

    @Test
    void rollbackDoesNotEmitSuccess() {
        begin();
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            CommittedBusinessLog.orderCreated(42L);
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            assertThat(logs.messages()).isEmpty();
        }
    }

    @Test
    void refusesToClaimSuccessOutsideRealTransaction() {
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            CommittedBusinessLog.orderCreated(42L);
            assertThat(logs.messages()).containsExactly("event=business_log_skipped reason=no_active_transaction");
        }
    }

    @Test
    void recordsOnlyTechnicalTransitionAndStockFieldsWithoutRequestContext() {
        begin();
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            CommittedBusinessLog.orderTransition(42L, OrderStatus.CREATED, OrderStatus.CANCELLED, OrderStatusActorType.SYSTEM);
            CommittedBusinessLog.stockChanged(7L, StockMovementType.MANUAL_ADJUSTMENT, -3, 10, 7);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertThat(logs.messages()).containsExactly(
                    "event=order_status_changed orderId=42 from=CREATED to=CANCELLED actorType=SYSTEM",
                    "event=stock_changed productId=7 type=MANUAL_ADJUSTMENT delta=-3 before=10 after=7");
            assertThat(MDC.get("correlationId")).isNull();
        }
    }
}
