package com.example.ordermanagement.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.common.ConflictException;
import com.example.ordermanagement.common.GlobalExceptionHandler;
import com.example.ordermanagement.observability.RequestCorrelationFilter;
import com.example.ordermanagement.product.ProductController;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.security.SecurityConfig;
import com.example.ordermanagement.support.CapturedLogs;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ProductController.class)
@Import(SecurityConfig.class)
class ObservabilityControllerTest {
    @MockitoBean private com.example.ordermanagement.inventory.IdempotentInventoryService inventory;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private UserRepository users;
    @MockitoBean private ProductService products;
    @Autowired private MockMvc mvc;

    @Test
    void unexpectedFailureLogsSafeTypeAndLocationWithoutMessageCauseOrRawUrl() throws Exception {
        String secret = "sensitive-diagnostic-sentinel";
        when(products.getById(1L)).thenThrow(new IllegalStateException(secret, new RuntimeException(secret)));
        String id = UUID.randomUUID().toString();
        try (var logs = new CapturedLogs(GlobalExceptionHandler.class)) {
            mvc.perform(get("/api/products/1").queryParam("password", secret).header("X-Correlation-ID", id))
                    .andExpect(status().isInternalServerError()).andExpect(header().string("X-Correlation-ID", id));
            assertThat(logs.messages()).singleElement().asString()
                    .contains("event=request_failed", "exceptionType=IllegalStateException", "location=")
                    .doesNotContain(secret, "/api/products/1", "password");
            assertThat(logs.events().getFirst().getLevel()).isEqualTo(Level.ERROR);
            assertThat(logs.events().getFirst().getThrowableProxy()).isNull();
            assertThat(logs.events().getFirst().getMDCPropertyMap()).containsEntry("correlationId", id);
        }
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void businessConflictProducesOneSafeWarningAndDebugCompletion() throws Exception {
        when(products.getById(1L)).thenThrow(new ConflictException("unnecessary-personal-data"));
        try (var errors = new CapturedLogs(GlobalExceptionHandler.class);
             var requests = new CapturedLogs(RequestCorrelationFilter.class)) {
            mvc.perform(get("/api/products/1")).andExpect(status().isConflict());
            assertThat(errors.messages()).containsExactly("event=request_rejected category=business_conflict");
            assertThat(errors.events().getFirst().getLevel()).isEqualTo(Level.WARN);
            assertThat(requests.messages()).singleElement().asString().contains("route=/api/products/{id}", "status=409");
            assertThat(requests.events().getFirst().getLevel()).isEqualTo(Level.DEBUG);
        }
    }

    @Test
    void unauthenticatedRequestHasCorrelationIdEvenWhenControllerIsNeverReached() throws Exception {
        String id = UUID.randomUUID().toString();
        mvc.perform(get("/api/orders").header("X-Correlation-ID", id))
                .andExpect(status().isUnauthorized()).andExpect(header().string("X-Correlation-ID", id));
        assertThat(MDC.get("correlationId")).isNull();
    }
}
