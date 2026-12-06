package com.example.ordermanagement.web;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.common.ResourceNotFoundException;
import com.example.ordermanagement.inventory.StockReconciliationController;
import com.example.ordermanagement.inventory.StockReconciliationResponse;
import com.example.ordermanagement.inventory.StockReconciliationService;
import com.example.ordermanagement.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(StockReconciliationController.class)
@Import(SecurityConfig.class)
@WithMockUser(username = "1", roles = "ADMIN")
class StockReconciliationControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private StockReconciliationService service;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private UserRepository users;

    @Test
    void adminGetsDiagnostic200ForIncompleteHistory() throws Exception {
        when(service.reconcile(1L)).thenReturn(new StockReconciliationResponse(1L, 7, 0, false, 0, 0,
                null, null, StockReconciliationResponse.Status.INCOMPLETE_HISTORY));
        mvc.perform(get("/api/products/1/stock-reconciliation")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INCOMPLETE_HISTORY"))
                .andExpect(jsonPath("$.movementCount").value(0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "abc"})
    void invalidProductIdsReturn400(String id) throws Exception {
        mvc.perform(get("/api/products/{id}/stock-reconciliation", id)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void missingProductReturnsStandard404() throws Exception {
        when(service.reconcile(1L)).thenThrow(new ResourceNotFoundException("Product", 1L));
        mvc.perform(get("/api/products/1/stock-reconciliation")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.path").value("/api/products/1/stock-reconciliation"));
    }

    @Test
    void customerAndAnonymousCannotInspectInventory() throws Exception {
        mvc.perform(get("/api/products/1/stock-reconciliation").with(user("2").roles("CUSTOMER")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/products/1/stock-reconciliation").with(anonymous())).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void noRepairEndpointExists() throws Exception {
        mvc.perform(post("/api/products/1/stock-reconciliation")).andExpect(status().isMethodNotAllowed());
        verifyNoInteractions(service);
    }
}
