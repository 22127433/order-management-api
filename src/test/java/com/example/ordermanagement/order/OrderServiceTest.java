package com.example.ordermanagement.order;

import com.example.ordermanagement.support.TestSecurity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.ordermanagement.common.BadRequestException;
import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.common.ResourceNotFoundException;
import com.example.ordermanagement.inventory.StockMovement;
import com.example.ordermanagement.inventory.StockMovementRepository;
import com.example.ordermanagement.inventory.StockMovementType;
import com.example.ordermanagement.product.Product;
import com.example.ordermanagement.product.ProductRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.security.CurrentUser;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {
    @Mock private OrderRepository orderRepository;
    @Mock private ProductRepository productRepository;
    @Mock private StockMovementRepository stockMovementRepository;
    @Mock private OrderStatusHistoryRepository statusHistoryRepository;
    @Mock private CurrentUser currentUser;
    @Mock private UserRepository users;
    private OrderService service;

    @BeforeEach
    void identityFixture() {
        service = new OrderService(orderRepository, productRepository, stockMovementRepository, currentUser, users,
                statusHistoryRepository, new OrderCancellation(productRepository, stockMovementRepository));
        org.mockito.Mockito.lenient().when(currentUser.id()).thenReturn(1L);
        org.mockito.Mockito.lenient().when(currentUser.isAdmin()).thenReturn(true);
        org.mockito.Mockito.lenient().when(users.getReferenceById(1L)).thenReturn(TestSecurity.user(1L));
    }

    @Test
    void customerReadUsesOwnershipQueryAndCannotFallBackToUnrestrictedLookup() {
        when(currentUser.isAdmin()).thenReturn(false);
        when(orderRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(99L)).isInstanceOf(ResourceNotFoundException.class);
        verify(orderRepository, never()).findById(any());
    }

    @Test
    void customerCanReadItsOwnOrder() {
        when(currentUser.isAdmin()).thenReturn(false);
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        ReflectionTestUtils.setField(order, "id", 99L);
        when(orderRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.of(order));
        assertThat(service.getById(99L).userId()).isEqualTo(1L);
    }

    @Test
    void createsMultipleItemsUsingExactMoneyAndOrderedLocks() {
        Product first = product(1L, "0.10", 10);
        Product second = product(2L, "19.99", 5);
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(second));
        when(orderRepository.save(any())).thenAnswer(invocation -> {
            CustomerOrder order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "id", 10L);
            return order;
        });

        OrderResponse response = service.create(request(item(2L, 2), item(1L, 3)));

        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.status()).isEqualTo(OrderStatus.CREATED);
        assertThat(response.createdAt()).isNotNull();
        assertThat(response.totalAmount()).isEqualByComparingTo("40.28");
        assertThat(response.items()).extracting(OrderResponse.Item::productId).containsExactly(1L, 2L);
        assertThat(response.items().getFirst().subtotal()).isEqualByComparingTo("0.30");
        assertThat(first.getStockQuantity()).isEqualTo(7);
        assertThat(second.getStockQuantity()).isEqualTo(3);
        var lockOrder = inOrder(productRepository);
        lockOrder.verify(productRepository).findByIdForUpdate(1L);
        lockOrder.verify(productRepository).findByIdForUpdate(2L);
        ArgumentCaptor<StockMovement> movements = ArgumentCaptor.forClass(StockMovement.class);
        verify(stockMovementRepository, times(2)).save(movements.capture());
        assertThat(movements.getAllValues()).extracting(StockMovement::getType)
                .containsOnly(StockMovementType.ORDER_DEDUCTION);
        assertThat(movements.getAllValues()).extracting(StockMovement::getQuantityDelta).containsExactly(-3, -2);
        assertThat(movements.getAllValues()).extracting(StockMovement::getStockBefore).containsExactly(10, 5);
        assertThat(movements.getAllValues()).extracting(StockMovement::getStockAfter).containsExactly(7, 3);
        assertThat(movements.getAllValues()).allSatisfy(m -> assertThat(m.getReferenceOrder().getId()).isEqualTo(10L));
        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).save(history.capture());
        assertThat(history.getValue().getPreviousStatus()).isNull();
        assertThat(history.getValue().getNewStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(history.getValue().getPerformedBy().getId()).isEqualTo(1L);
        assertThat(history.getValue().getChangedAt()).isEqualTo(response.createdAt());
    }

    @Test
    void inactiveProductIsRejectedAfterLocksBeforeAnyStockOrOrderWrite() {
        Product first = product(1L, "1.00", 5);
        Product inactive = product(2L, "2.00", 5);
        inactive.changeAvailability(false);
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> service.create(request(item(2L, 1), item(1L, 1))))
                .isInstanceOf(ConflictException.class).hasMessageContaining("inactive");
        assertThat(first.getStockQuantity()).isEqualTo(5);
        assertThat(inactive.getStockQuantity()).isEqualTo(5);
        var locks = inOrder(productRepository);
        locks.verify(productRepository).findByIdForUpdate(1L);
        locks.verify(productRepository).findByIdForUpdate(2L);
        verifyNoInteractions(orderRepository, stockMovementRepository, statusHistoryRepository);

        inactive.changeAvailability(true);
        inactive.defaultVariant().configure("DISABLED-SKU", "", new BigDecimal("2.00"), false);
        assertThatThrownBy(() -> service.create(request(item(2L, 1), item(1L, 1))))
                .isInstanceOf(ConflictException.class).hasMessageContaining("inactive");
        assertThat(first.getStockQuantity()).isEqualTo(5);
        assertThat(inactive.getStockQuantity()).isEqualTo(5);
        verifyNoInteractions(orderRepository, stockMovementRepository, statusHistoryRepository);
    }

    @Test
    void insufficientStockDoesNotChangeOtherProducts() {
        Product first = product(1L, "10.00", 10);
        Product second = product(2L, "20.00", 1);
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(second));

        assertThatThrownBy(() -> service.create(request(item(1L, 2), item(2L, 2))))
                .isInstanceOf(ConflictException.class).hasMessageContaining("Insufficient stock");

        assertThat(first.getStockQuantity()).isEqualTo(10);
        assertThat(second.getStockQuantity()).isEqualTo(1);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void missingProductDoesNotChangeStock() {
        Product first = product(1L, "10.00", 10);
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(request(item(1L, 2), item(2L, 2))))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(first.getStockQuantity()).isEqualTo(10);
        verifyNoInteractions(orderRepository);
    }

    @Test
    void rejectsDuplicateProductsBeforeAccessingDatabase() {
        assertThatThrownBy(() -> service.create(request(item(1L, 2), item(1L, 3))))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Duplicate productId");
        verifyNoInteractions(productRepository, orderRepository);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {-1, 0, 1_000_001, Integer.MAX_VALUE})
    void rejectsInvalidQuantityBeforeAccessingDatabase(Integer quantity) {
        var invalid = new CreateOrderRequest(List.of(new CreateOrderRequest.Item(1L, quantity)));

        assertThatThrownBy(() -> service.create(invalid))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("quantity");
        verifyNoInteractions(productRepository, orderRepository);
    }

    @Test
    void rejectsEmptyOrderBeforeAccessingDatabase() {
        assertThatThrownBy(() -> service.create(new CreateOrderRequest(List.of())))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(productRepository, orderRepository);
    }

    @Test
    void cancelsAndRestoresEveryProductOnceInOrder() {
        Product first = product(1L, "12.50", 8);
        Product second = product(2L, "2.00", 7);
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        order.addItem(second, 3);
        order.addItem(first, 2);
        ReflectionTestUtils.setField(order, "id", 1L);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(second));

        OrderResponse result = service.cancel(1L);

        assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(result.totalAmount()).isEqualByComparingTo("31.00");
        assertThat(first.getStockQuantity()).isEqualTo(10);
        assertThat(second.getStockQuantity()).isEqualTo(10);
        ArgumentCaptor<StockMovement> movements = ArgumentCaptor.forClass(StockMovement.class);
        verify(stockMovementRepository, times(2)).save(movements.capture());
        assertThat(movements.getAllValues()).extracting(StockMovement::getType)
                .containsOnly(StockMovementType.ORDER_CANCELLATION);
        assertThat(movements.getAllValues()).extracting(StockMovement::getStockBefore).containsExactly(8, 7);
        assertThat(movements.getAllValues()).extracting(StockMovement::getStockAfter).containsExactly(10, 10);
        var locks = inOrder(orderRepository, productRepository);
        locks.verify(orderRepository).findByIdForUpdate(1L);
        locks.verify(productRepository).findByIdForUpdate(1L);
        locks.verify(productRepository).findByIdForUpdate(2L);

        assertThatThrownBy(() -> service.cancel(1L)).isInstanceOf(ConflictException.class);
        assertThat(first.getStockQuantity()).isEqualTo(10);
        assertThat(second.getStockQuantity()).isEqualTo(10);
    }

    @Test
    void alreadyCancelledOrderDoesNotLockOrRestoreProducts() {
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        order.cancel();
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.cancel(1L)).isInstanceOf(ConflictException.class);
        verifyNoInteractions(productRepository, stockMovementRepository);
    }

    @Test
    void cancelRejectsStockOverflowBeforeRestoringAnyProduct() {
        Product first = product(1L, "1.00", 5);
        Product second = product(2L, "1.00", Integer.MAX_VALUE);
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        order.addItem(first, 2);
        order.addItem(second, 1);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(first));
        when(productRepository.findByIdForUpdate(2L)).thenReturn(Optional.of(second));

        assertThatThrownBy(() -> service.cancel(1L)).isInstanceOf(ConflictException.class);
        assertThat(first.getStockQuantity()).isEqualTo(5);
        assertThat(second.getStockQuantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CREATED);
    }

    @Test
    void missingOrderReturnsNotFoundForReadAndCancel() {
        when(orderRepository.findById(1L)).thenReturn(Optional.empty());
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getById(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.confirm(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.ship(1L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.deliver(1L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @ParameterizedTest
    @CsvSource({"CREATED,CONFIRMED", "CONFIRMED,SHIPPED", "SHIPPED,DELIVERED"})
    void advancesLockedOrderWithoutChangingStockOrFinancialSnapshot(OrderStatus source, OrderStatus target) {
        Product product = product(1L, "9.99", 7);
        CustomerOrder order = persistedOrder(product, source);
        var createdAt = order.getCreatedAt();
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        OrderResponse result = transition(target);

        assertThat(result.status()).isEqualTo(target);
        assertThat(order.getStatus()).isEqualTo(target);
        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).save(history.capture());
        assertThat(history.getValue().getPreviousStatus()).isEqualTo(source);
        assertThat(history.getValue().getNewStatus()).isEqualTo(target);
        assertThat(history.getValue().getReason()).isNull();
        assertThat(result.totalAmount()).isEqualByComparingTo("29.97");
        assertThat(result.items().getFirst().unitPrice()).isEqualByComparingTo("9.99");
        assertThat(result.items().getFirst().quantity()).isEqualTo(3);
        assertThat(result.createdAt()).isEqualTo(createdAt);
        assertThat(product.getStockQuantity()).isEqualTo(7);
        verify(orderRepository).findByIdForUpdate(1L);
        verifyNoInteractions(productRepository, stockMovementRepository);
    }

    @ParameterizedTest
    @CsvSource({
        "CREATED,SHIPPED", "CREATED,DELIVERED",
        "CONFIRMED,CONFIRMED", "CONFIRMED,DELIVERED", "CONFIRMED,CANCELLED",
        "SHIPPED,CONFIRMED", "SHIPPED,SHIPPED", "SHIPPED,CANCELLED",
        "DELIVERED,CONFIRMED", "DELIVERED,SHIPPED", "DELIVERED,DELIVERED", "DELIVERED,CANCELLED",
        "CANCELLED,CONFIRMED", "CANCELLED,SHIPPED", "CANCELLED,DELIVERED"
    })
    void invalidTransitionLeavesStatusAndStockUnchanged(OrderStatus source, OrderStatus target) {
        Product product = product(1L, "9.99", 7);
        CustomerOrder order = persistedOrder(product, source);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> transition(target)).isInstanceOf(ConflictException.class)
                .hasMessageContaining("from " + source + " to " + target);

        assertThat(order.getStatus()).isEqualTo(source);
        assertThat(product.getStockQuantity()).isEqualTo(7);
        verify(orderRepository).findByIdForUpdate(1L);
        verifyNoInteractions(productRepository, stockMovementRepository, statusHistoryRepository);
    }

    @Test
    void orderRetainsPriceSnapshotAfterProductPriceChanges() {
        Product product = product(1L, "9.99", 10);
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        order.addItem(product, 3);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        product.updateMetadata("Updated", null, new BigDecimal("100.00"));

        OrderResponse response = service.getById(1L);

        assertThat(response.totalAmount()).isEqualByComparingTo("29.97");
        assertThat(response.items().getFirst().unitPrice()).isEqualByComparingTo("9.99");
    }

    @Test
    void cancellationHistoryUsesActorAndTrimmedReason() {
        CustomerOrder order = persistedOrder(product(1L, "1.00", 10), OrderStatus.CREATED);
        when(orderRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(order));
        when(productRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(product(1L, "1.00", 7)));
        service.cancel(1L, "  Customer requested cancellation  ");
        ArgumentCaptor<OrderStatusHistory> history = ArgumentCaptor.forClass(OrderStatusHistory.class);
        verify(statusHistoryRepository).save(history.capture());
        assertThat(history.getValue().getPreviousStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(history.getValue().getNewStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(history.getValue().getPerformedBy().getId()).isEqualTo(1L);
        assertThat(history.getValue().getReason()).isEqualTo("Customer requested cancellation");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\n\t"})
    void invalidTransitionReasonIsRejectedBeforeLocks(String reason) {
        assertThatThrownBy(() -> service.confirm(1L, reason)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.ship(1L, reason)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.deliver(1L, reason)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.cancel(1L, reason)).isInstanceOf(BadRequestException.class);
        verifyNoInteractions(orderRepository, productRepository, statusHistoryRepository);
    }

    @Test
    void customerHistoryChecksOwnershipBeforeQueryingEvents() {
        when(currentUser.isAdmin()).thenReturn(false);
        when(orderRepository.findByIdAndUserId(99L, 1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.statusHistory(99L, new OrderStatusHistoryQuery(0, 20)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(orderRepository, never()).findById(any());
        verifyNoInteractions(statusHistoryRepository);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void accessibleHistoryReturnsPagedDtos(boolean admin) {
        when(currentUser.isAdmin()).thenReturn(admin);
        CustomerOrder order = persistedOrder(product(1L, "1.00", 10), OrderStatus.CREATED);
        if (admin) { when(orderRepository.findById(1L)).thenReturn(Optional.of(order)); }
        else { when(orderRepository.findByIdAndUserId(1L, 1L)).thenReturn(Optional.of(order)); }
        var query = new OrderStatusHistoryQuery(0, 20);
        var history = OrderStatusHistory.created(order, TestSecurity.user(1L));
        when(statusHistoryRepository.findByOrderId(1L, query.pageable()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(history), query.pageable(), 1));
        var response = service.statusHistory(1L, query);
        assertThat(response.totalElements()).isEqualTo(1);
        assertThat(response.content().getFirst().orderId()).isEqualTo(1L);
        assertThat(response.content().getFirst().performedById()).isEqualTo(1L);
        assertThat(response.content().getFirst().newStatus()).isEqualTo(OrderStatus.CREATED);
    }

    private CustomerOrder persistedOrder(Product product, OrderStatus status) {
        CustomerOrder order = CustomerOrder.create(TestSecurity.user(1L));
        order.addItem(product, 3);
        ReflectionTestUtils.setField(order, "id", 1L);
        ReflectionTestUtils.setField(order, "status", status);
        return order;
    }

    private OrderResponse transition(OrderStatus target) {
        return switch (target) {
            case CONFIRMED -> service.confirm(1L);
            case SHIPPED -> service.ship(1L);
            case DELIVERED -> service.deliver(1L);
            case CANCELLED -> service.cancel(1L);
            default -> throw new IllegalArgumentException("Unsupported target in test: " + target);
        };
    }

    private Product product(Long id, String price, int stock) {
        Product product = new Product("Product " + id, null, new BigDecimal(price), stock);
        ReflectionTestUtils.setField(product, "id", id);
        return product;
    }

    private CreateOrderRequest.Item item(Long id, int quantity) {
        return new CreateOrderRequest.Item(id, quantity);
    }

    private CreateOrderRequest request(CreateOrderRequest.Item... items) {
        return new CreateOrderRequest(List.of(items));
    }
}
