package com.example.ordermanagement.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/** Runs before Spring Security, including requests rejected without reaching a controller. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestCorrelationFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";
    private static final Logger LOG = LoggerFactory.getLogger(RequestCorrelationFilter.class);
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var headers = request.getHeaders(HEADER);
        String supplied = headers.hasMoreElements() ? headers.nextElement() : null;
        String id = supplied != null && UUID_PATTERN.matcher(supplied).matches() && !headers.hasMoreElements()
                ? supplied : UUID.randomUUID().toString();
        long started = System.nanoTime();
        boolean completed = false;
        MDC.put(MDC_KEY, id);
        response.setHeader(HEADER, id);
        try {
            chain.doFilter(request, response);
            completed = true;
        } finally {
            try {
                // Log the server's route template, never a raw path, query string, headers or body.
                Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                LOG.debug("event=http_request_completed route={} status={} durationMs={}",
                        route == null ? "unmatched" : route, completed ? response.getStatus() : 500,
                        (System.nanoTime() - started) / 1_000_000);
            } finally {
                // Do not restore a stale request ID on a reused servlet thread.
                MDC.remove(MDC_KEY);
            }
        }
    }
}
