package com.example.ordermanagement.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.ordermanagement.support.TestSecurity;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.util.ReflectionTestUtils;

class OrderExpirationTest {
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    private static final Instant CUTOFF = NOW.minusSeconds(1800);
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @ParameterizedTest
    @CsvSource({"CREATED,-1,true", "CREATED,0,true", "CREATED,1,false",
            "CONFIRMED,-1,false", "SHIPPED,-1,false", "DELIVERED,-1,false", "CANCELLED,-1,false"})
    void lockedStateAndExactCutoffDecideEligibility(OrderStatus status, int secondsAfterCutoff, boolean eligible) {
        var orders = mock(OrderRepository.class);
        var cancellation = mock(OrderCancellation.class);
        var histories = mock(OrderStatusHistoryRepository.class);
        var worker = new OrderExpirationWorker(orders, cancellation, histories, CLOCK);
        var order = CustomerOrder.create(TestSecurity.user(1L));
        ReflectionTestUtils.setField(order, "createdAt", CUTOFF.plusSeconds(secondsAfterCutoff));
        ReflectionTestUtils.setField(order, "status", status);
        when(orders.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        org.mockito.Mockito.lenient().doAnswer(invocation -> { order.cancel(); return null; })
                .when(cancellation).restoreStockAndCancel(order);

        assertThat(worker.expire(1L, CUTOFF)).isEqualTo(eligible);
        if (eligible) {
            var history = org.mockito.ArgumentCaptor.forClass(OrderStatusHistory.class);
            verify(histories).save(history.capture());
            assertThat(history.getValue().getActorType()).isEqualTo(OrderStatusActorType.SYSTEM);
            assertThat(history.getValue().getPerformedBy()).isNull();
            assertThat(history.getValue().getChangedAt()).isEqualTo(NOW);
            assertThat(history.getValue().getPreviousStatus()).isEqualTo(OrderStatus.CREATED);
        } else { verifyNoInteractions(cancellation, histories); }
    }

    @Test
    void missingCandidateIsSafelySkipped() {
        var orders = mock(OrderRepository.class);
        var cancellation = mock(OrderCancellation.class);
        var histories = mock(OrderStatusHistoryRepository.class);
        when(orders.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertThat(new OrderExpirationWorker(orders, cancellation, histories, CLOCK).expire(1L, CUTOFF)).isFalse();
        verifyNoInteractions(cancellation, histories);
    }

    @Test
    void sweepUsesFixedCutoffAndAdvancesKeysetPastFailureWithoutOffsetSkipping() {
        var orders = mock(OrderRepository.class);
        var worker = mock(OrderExpirationWorker.class);
        var properties = new OrderExpirationProperties(true, Duration.ofMinutes(30), 2, Duration.ofMinutes(1), Duration.ZERO);
        var page = PageRequest.of(0, 2);
        when(orders.findExpirationCandidates(CUTOFF, page)).thenReturn(List.of(
                new OrderExpirationCandidate(1L, CUTOFF), new OrderExpirationCandidate(2L, CUTOFF)));
        when(orders.findExpirationCandidatesAfter(CUTOFF, CUTOFF, 2L, page))
                .thenReturn(List.of(new OrderExpirationCandidate(3L, CUTOFF)));
        when(orders.findExpirationCandidatesAfter(CUTOFF, CUTOFF, 3L, page)).thenReturn(List.of());
        when(worker.expire(1L, CUTOFF)).thenThrow(new IllegalStateException("Simulated rolled-back transaction"));
        when(worker.expire(2L, CUTOFF)).thenReturn(false);
        when(worker.expire(3L, CUTOFF)).thenReturn(true);
        assertThat(new OrderExpirationService(orders, worker, properties, CLOCK).expireOrders())
                .isEqualTo(new OrderExpirationService.SweepResult(1, 1, 1));
        verify(worker).expire(3L, CUTOFF);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void schedulingCanBeDisabledAndDefaultsBindWithoutExternalInfrastructure(boolean enabled) {
        new ApplicationContextRunner().withUserConfiguration(SchedulingFixture.class)
                .withBean(OrderExpirationService.class, () -> mock(OrderExpirationService.class))
                .withPropertyValues("app.order-expiration.enabled=" + enabled, "app.order-expiration.initial-delay=1d")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var properties = context.getBean(OrderExpirationProperties.class);
                    assertThat(properties.ttl()).isEqualTo(Duration.ofMinutes(30));
                    assertThat(properties.batchSize()).isEqualTo(100);
                    assertThat(properties.enabled()).isEqualTo(enabled);
                    assertThat(context.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks())
                            .hasSize(enabled ? 1 : 0);
                    if (enabled) {
                        var service = context.getBean(OrderExpirationService.class);
                        when(service.expireOrders()).thenReturn(new OrderExpirationService.SweepResult(0, 0, 0));
                        context.getBean(OrderExpirationScheduler.class).run();
                        verify(service).expireOrders();
                    }
                });
    }

    @ParameterizedTest
    @CsvSource({"0s,1,1s,0s", "366d,1,1s,0s", "30m,0,1s,0s", "30m,501,1s,0s",
            "30m,100,0s,0s", "30m,100,2d,0s", "30m,100,1s,-1s", "30m,100,1s,2d"})
    void rejectsUnsafeExpirationConfiguration(String ttl, int batch, String interval, String delay) {
        var durations = org.springframework.boot.convert.DurationStyle.SIMPLE;
        assertThatThrownBy(() -> new OrderExpirationProperties(true, durations.parse(ttl), batch,
                durations.parse(interval), durations.parse(delay))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void systemFactoryCannotDescribeAnotherLifecycleEventOrOmitItsTime() {
        var order = CustomerOrder.create(TestSecurity.user(1L));
        assertThatThrownBy(() -> OrderStatusHistory.expired(order, NOW)).isInstanceOf(IllegalArgumentException.class);
        order.cancel();
        assertThatThrownBy(() -> OrderStatusHistory.expired(order, null)).isInstanceOf(IllegalArgumentException.class);
        var response = OrderStatusHistoryResponse.from(OrderStatusHistory.expired(order, NOW));
        assertThat(response.actorType()).isEqualTo(OrderStatusActorType.SYSTEM);
        assertThat(response.performedById()).isNull();
        assertThat(response.reason()).isEqualTo("Unconfirmed order expired");
    }

    @Import({OrderExpirationConfiguration.class, OrderExpirationScheduler.class})
    static class SchedulingFixture { }
}
