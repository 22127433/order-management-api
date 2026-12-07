package com.example.ordermanagement.security;

import com.example.ordermanagement.auth.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataAccessException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, ObjectMapper mapper, UserRepository users,
            @org.springframework.beans.factory.annotation.Value("${app.browser.cookie-secure:false}") boolean cookieSecure) throws Exception {
        SecurityErrorHandler errors = new SecurityErrorHandler(mapper);
        var csrfTokens=org.springframework.security.web.csrf.CookieCsrfTokenRepository.withHttpOnlyFalse();
        var csrfPath=new org.springframework.web.util.UrlPathHelper();
        csrfTokens.setCookieCustomizer(cookie->cookie.sameSite("Strict").secure(cookieSecure));
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return http
                // Bearer APIs remain stateless; unsafe browser-cookie endpoints require a double-submit token.
                .csrf(csrf -> csrf
                    .csrfTokenRepository(csrfTokens)
                    .csrfTokenRequestHandler(new org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler())
                    .requireCsrfProtectionMatcher(request -> java.util.Set.of("/api/auth/web/login","/api/auth/refresh","/api/auth/logout").contains(csrfPath.getPathWithinApplication(request))
                        && !java.util.Set.of("GET","HEAD","OPTIONS","TRACE").contains(request.getMethod())))
                .formLogin(form -> form.disable()).httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable()).requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/web/login", "/api/auth/refresh", "/api/auth/logout").permitAll()
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs", "/v3/api-docs/**",
                                "/v3/api-docs.yaml").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/actuator/health", "/actuator/health/liveness",
                                "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics", "/actuator/metrics/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/products", "/api/products/{id}").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/categories", "/api/catalog/**", "/api/shop-config").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/products", "/api/products/{id}").permitAll()
                        .requestMatchers("/api/products", "/api/products/**").hasRole("ADMIN")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/me", "/api/me/**", "/api/cart", "/api/cart/**", "/api/checkout").hasAnyRole("CUSTOMER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/orders/{id}/cancel").hasAnyRole("CUSTOMER", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/orders").hasAnyRole("CUSTOMER", "ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/orders", "/api/orders/{id}", "/api/orders/{id}/status-history", "/api/orders/{id}/fulfillment")
                        .hasAnyRole("CUSTOMER", "ADMIN")
                        .requestMatchers("/api/orders/**").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.authenticationEntryPoint(errors).accessDeniedHandler(errors)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(token -> {
                            try {
                                users.findById(Long.parseLong(token.getSubject()))
                                        .filter(u -> u.getRole().name().equals(token.getClaimAsString("role")))
                                        .orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error("invalid_token")));
                                return converter.convert(token);
                            } catch (NumberFormatException exception) {
                                throw new OAuth2AuthenticationException(new OAuth2Error("invalid_token"));
                            } catch (DataAccessException exception) {
                                throw new OAuth2AuthenticationException(new OAuth2Error("server_error"), exception);
                            }
                        }))).build();
    }
}
