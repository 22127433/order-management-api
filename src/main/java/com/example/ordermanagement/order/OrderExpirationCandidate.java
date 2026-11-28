package com.example.ordermanagement.order;

import java.time.Instant;

/** Scalar projection: scanning a batch does not initialize orders or their items. */
public record OrderExpirationCandidate(Long id, Instant createdAt) { }
