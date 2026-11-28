package com.example.ordermanagement.order;

import com.example.ordermanagement.auth.AppUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

@Entity
@Table(name = "order_status_history")
@Immutable
public class OrderStatusHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private CustomerOrder order;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, updatable = false)
    private OrderStatus previousStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private OrderStatus newStatus;

    @Column(nullable = false, updatable = false)
    private Instant changedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performed_by_id", updatable = false)
    private AppUser performedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private OrderStatusActorType actorType;

    @Column(length = 500, updatable = false)
    private String reason;

    protected OrderStatusHistory() { }

    private OrderStatusHistory(CustomerOrder order, OrderStatus previousStatus, AppUser actor, String reason) {
        this(order, previousStatus, actor, reason, OrderStatusActorType.USER,
                previousStatus == null && order != null ? order.getCreatedAt() : Instant.now());
    }

    private OrderStatusHistory(CustomerOrder order, OrderStatus previousStatus, AppUser actor, String reason,
                               OrderStatusActorType actorType, Instant changedAt) {
        if (order == null || changedAt == null || order.getStatus() == null
                || (actorType == OrderStatusActorType.USER && actor == null)
                || (previousStatus == null ? order.getStatus() != OrderStatus.CREATED
                    : !previousStatus.canTransitionTo(order.getStatus()))) {
            throw new IllegalArgumentException("History must describe an allowed order creation or status transition");
        }
        if (reason != null && (reason.isBlank() || reason.strip().length() > 500)) {
            throw new IllegalArgumentException("Optional reason must contain 1 to 500 characters");
        }
        this.order = order;
        this.previousStatus = previousStatus;
        this.newStatus = order.getStatus();
        this.changedAt = changedAt;
        this.performedBy = actor;
        this.actorType = actorType;
        this.reason = reason == null ? null : reason.strip();
    }

    public static OrderStatusHistory created(CustomerOrder order, AppUser actor) {
        return new OrderStatusHistory(order, null, actor, null);
    }

    public static OrderStatusHistory transition(CustomerOrder order, OrderStatus previousStatus, AppUser actor, String reason) {
        if (previousStatus == null) {
            throw new IllegalArgumentException("A transition requires its previous status");
        }
        return new OrderStatusHistory(order, previousStatus, actor, reason);
    }

    public static OrderStatusHistory expired(CustomerOrder order, Instant changedAt) {
        if (order == null || order.getStatus() != OrderStatus.CANCELLED) {
            throw new IllegalArgumentException("Expiration requires a cancelled order");
        }
        return new OrderStatusHistory(order, OrderStatus.CREATED, null, "Unconfirmed order expired",
                OrderStatusActorType.SYSTEM, changedAt);
    }

    public Long getId() { return id; }
    public CustomerOrder getOrder() { return order; }
    public OrderStatus getPreviousStatus() { return previousStatus; }
    public OrderStatus getNewStatus() { return newStatus; }
    public Instant getChangedAt() { return changedAt; }
    public AppUser getPerformedBy() { return performedBy; }
    public OrderStatusActorType getActorType() { return actorType; }
    public String getReason() { return reason; }
}
