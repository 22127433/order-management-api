package com.example.ordermanagement.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.common.PageResponse;
import com.example.ordermanagement.common.ResourceNotFoundException;
import com.example.ordermanagement.order.IdempotentOrderService;
import com.example.ordermanagement.order.OrderController;
import com.example.ordermanagement.order.OrderResponse;
import com.example.ordermanagement.order.OrderService;
import com.example.ordermanagement.order.OrderStatus;
import com.example.ordermanagement.order.OrderStatusHistoryQuery;
import com.example.ordermanagement.order.OrderStatusHistoryResponse;
import com.example.ordermanagement.security.SecurityConfig;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
@Import(SecurityConfig.class)
class OrderStatusHistoryControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private OrderService orders;
    @MockitoBean private IdempotentOrderService idempotency;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private UserRepository users;

    @ParameterizedTest
    @ValueSource(strings = {"CUSTOMER", "ADMIN"})
    void bothRolesCanRequestHistoryWithExistingPageShape(String role) throws Exception {
        var event = new OrderStatusHistoryResponse(1L, 10L, null, OrderStatus.CREATED,
                Instant.parse("2026-11-28T10:00:00Z"), 2L, null,
                com.example.ordermanagement.order.OrderStatusActorType.USER);
        when(orders.statusHistory(10L, new OrderStatusHistoryQuery(0, 20)))
                .thenReturn(new PageResponse<>(List.of(event), 0, 20, 1, 1, true));
        mvc.perform(get("/api/orders/10/status-history").with(user("2").roles(role)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].orderId").value(10))
                .andExpect(jsonPath("$.content[0].previousStatus").isEmpty())
                .andExpect(jsonPath("$.content[0].newStatus").value("CREATED"))
                .andExpect(jsonPath("$.content[0].performedById").value(2)).andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void paginationIsBoundAndClientUserIdCannotBecomeOwnershipInput() throws Exception {
        when(orders.statusHistory(10L, new OrderStatusHistoryQuery(1, 2)))
                .thenReturn(new PageResponse<>(List.of(), 1, 2, 0, 0, true));
        mvc.perform(get("/api/orders/10/status-history").with(user("2").roles("CUSTOMER"))
                        .param("page", "1").param("size", "2").param("userId", "999").param("sort", "id,desc"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        verify(orders).statusHistory(10L, new OrderStatusHistoryQuery(1, 2));
    }

    @Test
    void anonymousIs401AndNotOwnedOrAbsentOrderIs404() throws Exception {
        mvc.perform(get("/api/orders/10/status-history")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/10/status-history").with(user("3").roles("AUDITOR")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(orders);
        when(orders.statusHistory(any(), any())).thenThrow(new ResourceNotFoundException("Order", 10L));
        mvc.perform(get("/api/orders/10/status-history").with(user("2").roles("CUSTOMER")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.path").value("/api/orders/10/status-history"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/orders/0/status-history", "/api/orders/abc/status-history",
            "/api/orders/10/status-history?page=-1", "/api/orders/10/status-history?size=0",
            "/api/orders/10/status-history?size=101", "/api/orders/10/status-history?page=abc",
            "/api/orders/10/status-history?page=2147483647&size=100"})
    void invalidIdOrPageReturns400BeforeService(String path) throws Exception {
        mvc.perform(get(path).with(user("2").roles("CUSTOMER"))).andExpect(status().isBadRequest());
        verifyNoInteractions(orders);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "PATCH", "DELETE"})
    void noAdministrativeHistoryMutationEndpointExists(String method) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), "/api/orders/10/status-history").with(user("1").roles("ADMIN")))
                .andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(orders);
    }

    @ParameterizedTest
    @CsvSource({"confirm,CONFIRMED", "ship,SHIPPED", "deliver,DELIVERED", "cancel,CANCELLED"})
    void lifecycleAcceptsTrimmedReasonWithoutChangingItsTarget(String action, OrderStatus target) throws Exception {
        when(withReason(action, "Verified")).thenReturn(new OrderResponse(10L, target, BigDecimal.ONE,
                Instant.parse("2026-11-28T10:00:00Z"), List.of(), 2L));
        mvc.perform(post("/api/orders/10/" + action).with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\" Verified \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(target.name()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"confirm", "ship", "deliver", "cancel"})
    void customerStillCannotPerformLifecycleActionsWithReason(String action) throws Exception {
        mvc.perform(post("/api/orders/10/" + action).with(user("2").roles("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Verified\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(orders);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"reason\":\" \"}", "{\"reason\":\"Verified\",\"performedById\":1}",
            "{\"reason\":\"Verified\",\"status\":\"DELIVERED\"}", "[]", "{"})
    void malformedReasonOrSpoofedActorTargetReturns400(String body) throws Exception {
        mvc.perform(post("/api/orders/10/confirm").with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(orders);
    }

    @Test
    void reasonMayBeOmittedOrNullAndMaximumLengthIsAccepted() throws Exception {
        mvc.perform(post("/api/orders/10/confirm").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        verify(orders).confirm(10L);
        for (String body : List.of("{}", "{\"reason\":null}", "{\"reason\":\"" + "x".repeat(500) + "\"}")) {
            mvc.perform(post("/api/orders/10/confirm").with(user("1").roles("ADMIN"))
                            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        }
        mvc.perform(post("/api/orders/10/confirm").with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    private OrderResponse withReason(String action, String reason) {
        return switch (action) {
            case "confirm" -> orders.confirm(10L, reason);
            case "ship" -> orders.ship(10L, reason);
            case "deliver" -> orders.deliver(10L, reason);
            case "cancel" -> orders.cancel(10L, reason);
            default -> throw new IllegalArgumentException(action);
        };
    }
}
