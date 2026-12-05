package com.example.ordermanagement.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.ordermanagement.common.BadRequestException;
import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.product.ProductResponse;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.security.CurrentUser;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdempotentInventoryServiceTest {
    @Mock private ProductService products;
    @Mock private InventoryIdempotencyRepository receipts;
    @Mock private CurrentUser user;
    private final ObjectMapper mapper = new ObjectMapper();
    private IdempotentInventoryService service;
    private final ProductResponse response = new ProductResponse(1L, "Product", null, BigDecimal.ONE, 12);

    @BeforeEach
    void setup() { service = new IdempotentInventoryService(products, receipts, mapper, user); }

    @Test
    void claimsThenCompletesNewRestockAndReplaysWithoutCallingProductService() throws Exception {
        when(user.id()).thenReturn(9L);
        when(receipts.claim(eq(9L), eq("key"), any())).thenReturn(true, false);
        when(products.restock(1L, new RestockRequest(2, "Delivery"))).thenReturn(response);
        assertThat(service.restock("key", 1L, new RestockRequest(2, " Delivery ")).replayed()).isFalse();
        var payload = ArgumentCaptor.forClass(String.class);
        verify(receipts).complete(9L, "key", 1L, mapper.writeValueAsString(response));
        verify(receipts).claim(eq(9L), eq("key"), payload.capture());
        when(receipts.findCompleted(9L, "key")).thenReturn(
                new InventoryIdempotencyRepository.StoredResult(payload.getValue(), mapper.writeValueAsString(response)));
        var retry = service.restock("key", 1L, new RestockRequest(2, "Delivery"));
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.response()).isEqualTo(response);
        verify(products).restock(1L, new RestockRequest(2, "Delivery"));
    }

    @Test
    void createsSignedAdjustment() {
        when(user.id()).thenReturn(9L);
        when(receipts.claim(eq(9L), eq("key"), any())).thenReturn(true);
        when(products.adjustStock(1L, new AdjustStockRequest(-3, "Damage"))).thenReturn(response);
        assertThat(service.adjustStock("key", 1L, new AdjustStockRequest(-3, "Damage")).response()).isEqualTo(response);
    }

    @Test
    void rejectsDifferentPayloadWithoutChangingStock() {
        when(user.id()).thenReturn(9L);
        when(receipts.findCompleted(9L, "key")).thenReturn(new InventoryIdempotencyRepository.StoredResult("other", "{}"));
        assertThatThrownBy(() -> service.restock("key", 1L, new RestockRequest(2, "Delivery")))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(products);
    }

    @Test
    void corruptReceiptIsRuntimeFailure() {
        when(user.id()).thenReturn(9L);
        var payload = "{\"operation\":\"MANUAL_RESTOCK\",\"productId\":1,\"delta\":2,\"reason\":\"Delivery\"}";
        when(receipts.findCompleted(9L, "key")).thenReturn(new InventoryIdempotencyRepository.StoredResult(payload, "invalid"));
        assertThatThrownBy(() -> service.restock("key", 1L, new RestockRequest(2, "Delivery")))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(products);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"bad key", "key,key", "\n", "é"})
    void rejectsInvalidKeyBeforeRepositoryWork(String key) {
        assertThatThrownBy(() -> service.restock(key, 1L, new RestockRequest(2, "Delivery")))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(products, receipts, user);
    }
}
