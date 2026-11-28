package com.example.ordermanagement.order;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "app.order-expiration", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OrderExpirationScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(OrderExpirationScheduler.class);
    private final OrderExpirationService expiration;

    public OrderExpirationScheduler(OrderExpirationService expiration) { this.expiration = expiration; }

    @Scheduled(fixedDelayString = "${app.order-expiration.poll-interval:60s}",
            initialDelayString = "${app.order-expiration.initial-delay:60s}")
    public void run() {
        var result = expiration.expireOrders();
        if (result.cancelled() + result.skipped() + result.failed() > 0) {
            LOG.info("Order expiration sweep: cancelled={}, skipped={}, failed={}",
                    result.cancelled(), result.skipped(), result.failed());
        }
    }
}
