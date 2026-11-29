package com.example.ordermanagement.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
public abstract class JwtTestProperties {
    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("app.jwt.secret-base64", TestSecurity::secret);
        registry.add("app.bootstrap-admin.enabled", () -> false);
        // Business tests invoke expiration explicitly with a fixed Clock, never a wall-clock timer.
        registry.add("app.order-expiration.enabled", () -> false);
    }
}
