package com.example.ordermanagement.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;

@ActiveProfiles("test")
// Each integration class owns a container: close its pool/context instead of caching it after the DB stops.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class JwtTestProperties {
    @DynamicPropertySource
    static void jwtProperties(DynamicPropertyRegistry registry) {
        registry.add("app.jwt.secret-base64", TestSecurity::secret);
        registry.add("app.bootstrap-admin.enabled", () -> false);
        // Business tests invoke expiration explicitly with a fixed Clock, never a wall-clock timer.
        registry.add("app.order-expiration.enabled", () -> false);
    }
}
