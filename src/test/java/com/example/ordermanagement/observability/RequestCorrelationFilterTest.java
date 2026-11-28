package com.example.ordermanagement.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.ordermanagement.support.CapturedLogs;
import jakarta.servlet.ServletException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

class RequestCorrelationFilterTest {
    private final RequestCorrelationFilter filter = new RequestCorrelationFilter();
    private final MockHttpServletRequest request = new MockHttpServletRequest("POST", "/private-input");
    private final MockHttpServletResponse response = new MockHttpServletResponse();

    @AfterEach void cleanContext() { MDC.clear(); }

    @Test
    void generatesIdForEveryRequestAndDoesNotLeakIntoNextRequest() throws Exception {
        filter.doFilter(request, response, (req, res) -> {
            assertThat(MDC.get("correlationId")).isEqualTo(response.getHeader("X-Correlation-ID"));
        });
        String first = response.getHeader("X-Correlation-ID");
        assertThat(UUID.fromString(first).toString()).isEqualTo(first);
        assertThat(MDC.get("correlationId")).isNull();
        var next = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest(), next, (req, res) -> { });
        assertThat(next.getHeader("X-Correlation-ID")).isNotEqualTo(first);
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void retainsValidUuidAndUnrelatedMdcButRemovesStaleRequestId() throws Exception {
        String id = UUID.randomUUID().toString();
        request.addHeader("X-Correlation-ID", id);
        MDC.put("correlationId", "stale");
        MDC.put("unrelated", "preserved");
        filter.doFilter(request, response, (req, res) -> assertThat(MDC.get("correlationId")).isEqualTo(id));
        assertThat(response.getHeader("X-Correlation-ID")).isEqualTo(id);
        assertThat(MDC.get("correlationId")).isNull();
        assertThat(MDC.get("unrelated")).isEqualTo("preserved");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-a-uuid", "unsafe\r\nforged-log", "eyJhbGciOiJIUzI1NiJ9.payload.signature",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void replacesInvalidOrUnsafeInputWithoutLoggingIt(String value) throws Exception {
        request.addHeader("X-Correlation-ID", value);
        try (var logs = new CapturedLogs(RequestCorrelationFilter.class)) {
            filter.doFilter(request, response, (req, res) -> { });
            assertThat(UUID.fromString(response.getHeader("X-Correlation-ID"))).isNotNull();
            assertThat(response.getHeader("X-Correlation-ID")).isNotEqualTo(value);
            if (!value.isEmpty()) { assertThat(String.join("\n", logs.messages())).doesNotContain(value); }
        }
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void replacesAmbiguousMultipleHeaders() throws Exception {
        String first = UUID.randomUUID().toString();
        request.addHeader("X-Correlation-ID", first);
        request.addHeader("X-Correlation-ID", UUID.randomUUID().toString());
        filter.doFilter(request, response, (req, res) -> { });
        assertThat(response.getHeader("X-Correlation-ID")).isNotEqualTo(first);
    }

    @Test
    void cleansContextWhenDownstreamThrowsAndLogsOnlyRouteTemplate() {
        request.setQueryString("password=do-not-log");
        request.addHeader("Authorization", "Bearer do-not-log");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/orders/{id}");
        try (var logs = new CapturedLogs(RequestCorrelationFilter.class)) {
            assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
                throw new ServletException("sensitive-exception-message");
            })).isInstanceOf(ServletException.class);
            assertThat(MDC.get("correlationId")).isNull();
            assertThat(logs.messages()).singleElement().asString()
                    .contains("route=/api/orders/{id}", "status=500")
                    .doesNotContain("private-input", "password", "do-not-log", "sensitive-exception-message");
            assertThat(logs.events().getFirst().getMDCPropertyMap().get("correlationId"))
                    .isEqualTo(response.getHeader("X-Correlation-ID"));
        }
    }
}
