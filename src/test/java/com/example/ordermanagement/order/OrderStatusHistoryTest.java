package com.example.ordermanagement.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.ordermanagement.common.BadRequestException;
import com.example.ordermanagement.support.TestSecurity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

class OrderStatusHistoryTest {
    @Test
    void creationHistorySnapshotsStatusActorAndOriginalTimestamp() {
        var owner = TestSecurity.user(1L);
        CustomerOrder order = CustomerOrder.create(owner);
        OrderStatusHistory history = OrderStatusHistory.created(order, owner);
        order.confirm();
        assertThat(history.getPreviousStatus()).isNull();
        assertThat(history.getNewStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(history.getChangedAt()).isEqualTo(order.getCreatedAt());
        assertThat(history.getPerformedBy()).isSameAs(owner);
        assertThat(history.getReason()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"CREATED,CONFIRMED", "CONFIRMED,SHIPPED", "SHIPPED,DELIVERED", "CREATED,CANCELLED"})
    void snapshotsOnlyAllowedTransitions(OrderStatus previous, OrderStatus next) {
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        ReflectionTestUtils.setField(order, "status", next);
        var actor = TestSecurity.user(2L);
        var history = OrderStatusHistory.transition(order, previous, actor, "  Verified  ");
        assertThat(history.getPreviousStatus()).isEqualTo(previous);
        assertThat(history.getNewStatus()).isEqualTo(next);
        assertThat(history.getPerformedBy()).isSameAs(actor);
        assertThat(history.getChangedAt()).isNotNull();
        assertThat(history.getReason()).isEqualTo("Verified");
    }

    @Test
    void rejectsInvalidFactoriesAndReasons() {
        var actor = TestSecurity.user(1L);
        CustomerOrder order = CustomerOrder.create(actor);
        assertThatThrownBy(() -> OrderStatusHistory.created(null, actor)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrderStatusHistory.created(order, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrderStatusHistory.transition(order, null, actor, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrderStatusHistory.transition(order, OrderStatus.DELIVERED, actor, null)).isInstanceOf(IllegalArgumentException.class);
        order.confirm();
        assertThatThrownBy(() -> OrderStatusHistory.created(order, actor)).isInstanceOf(IllegalArgumentException.class);
        for (String reason : new String[]{" ", "x".repeat(501)}) {
            assertThatThrownBy(() -> OrderStatusHistory.transition(order, OrderStatus.CREATED, actor, reason))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void querySortsByRecordingOrderAndSupportsMaximumJpaOffset() {
        assertThat(new OrderStatusHistoryQuery(0, 20).pageable().getSort()).isEqualTo(Sort.by("id"));
        assertThat(new OrderStatusHistoryQuery(Integer.MAX_VALUE, 1).pageable().getOffset()).isEqualTo(Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @CsvSource({"-1,20", "0,0", "0,101", "2147483647,100"})
    void rejectsInvalidHistoryPage(int page, int size) {
        assertThatThrownBy(() -> new OrderStatusHistoryQuery(page, size)).isInstanceOf(BadRequestException.class);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"Verified", "  Verified  "})
    void optionalReasonIsNormalized(String reason) {
        assertThat(new OrderStatusChangeRequest(reason).reason()).isEqualTo(reason == null ? null : "Verified");
    }

    @Test
    void reasonRejectsBlankOrOverlongButAcceptsMaximumLength() {
        for (String reason : new String[]{"", " ", "\n\t", "x".repeat(501)}) {
            assertThatThrownBy(() -> new OrderStatusChangeRequest(reason)).isInstanceOf(BadRequestException.class);
        }
        assertThat(new OrderStatusChangeRequest("x".repeat(500)).reason()).hasSize(500);
    }
}
