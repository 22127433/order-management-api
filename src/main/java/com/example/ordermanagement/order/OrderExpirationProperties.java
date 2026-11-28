package com.example.ordermanagement.order;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.order-expiration")
public record OrderExpirationProperties(@DefaultValue("true") boolean enabled,
        @DefaultValue("30m") Duration ttl, @DefaultValue("100") int batchSize,
        @DefaultValue("60s") Duration pollInterval, @DefaultValue("60s") Duration initialDelay) {
    public OrderExpirationProperties {
        if (ttl == null || ttl.compareTo(Duration.ofSeconds(1)) < 0 || ttl.compareTo(Duration.ofDays(365)) > 0
                || batchSize < 1 || batchSize > 500
                || pollInterval == null || pollInterval.compareTo(Duration.ofSeconds(1)) < 0
                || pollInterval.compareTo(Duration.ofDays(1)) > 0
                || initialDelay == null || initialDelay.isNegative() || initialDelay.compareTo(Duration.ofDays(1)) > 0) {
            throw new IllegalArgumentException("Expiration TTL must be 1s..365d, batch size 1..500, poll interval 1s..1d, initial delay 0..1d");
        }
    }
}
