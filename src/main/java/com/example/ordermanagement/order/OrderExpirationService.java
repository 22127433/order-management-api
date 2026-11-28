package com.example.ordermanagement.order;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderExpirationService {
    private static final Logger LOG = LoggerFactory.getLogger(OrderExpirationService.class);
    private final OrderRepository orders;
    private final OrderExpirationWorker worker;
    private final OrderExpirationProperties properties;
    private final Clock clock;

    public OrderExpirationService(OrderRepository orders, OrderExpirationWorker worker,
                                   OrderExpirationProperties properties, Clock clock) {
        this.orders = orders;
        this.worker = worker;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.NEVER)
    public SweepResult expireOrders() {
        Instant cutoff = clock.instant().minus(properties.ttl());
        var page = PageRequest.of(0, properties.batchSize());
        List<OrderExpirationCandidate> batch = orders.findExpirationCandidates(cutoff, page);
        long cancelled = 0, skipped = 0, failed = 0;
        while (!batch.isEmpty()) {
            for (OrderExpirationCandidate candidate : batch) {
                try {
                    if (worker.expire(candidate.id(), cutoff)) { cancelled++; } else { skipped++; }
                } catch (RuntimeException exception) {
                    // Worker proxy has already rolled back. Retry next sweep, continue beyond this row now.
                    failed++;
                    LOG.warn("event=order_expiration_failed orderId={} exceptionType={} retry=next_sweep",
                            candidate.id(), exception.getClass().getSimpleName());
                }
            }
            OrderExpirationCandidate last = batch.getLast();
            batch = orders.findExpirationCandidatesAfter(cutoff, last.createdAt(), last.id(), page);
        }
        return new SweepResult(cancelled, skipped, failed);
    }

    public record SweepResult(long cancelled, long skipped, long failed) { }
}
