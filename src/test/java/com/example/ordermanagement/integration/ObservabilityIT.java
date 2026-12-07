package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.ordermanagement.auth.AppUser;
import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.inventory.AdjustStockRequest;
import com.example.ordermanagement.inventory.RestockRequest;
import com.example.ordermanagement.observability.CommittedBusinessLog;
import com.example.ordermanagement.order.CreateOrderRequest;
import com.example.ordermanagement.order.IdempotentOrderService;
import com.example.ordermanagement.order.OrderService;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductResponse;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.security.TokenService;
import com.example.ordermanagement.support.CapturedLogs;
import com.example.ordermanagement.support.TestSecurity;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpointGroups;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthContributorRegistry;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ObservabilityIT extends com.example.ordermanagement.support.AuthenticatedIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ProductService products;
    @Autowired private OrderService orders;
    @Autowired private IdempotentOrderService idempotency;
    @Autowired private com.example.ordermanagement.order.OrderExpirationWorker expiration;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TestRestTemplate http;
    @Autowired private UserRepository users;
    @Autowired private TokenService tokens;
    @Autowired private ApplicationContext context;
    @Autowired private HealthEndpointGroups groups;
    @Autowired private HealthContributorRegistry healthContributors;

    @BeforeEach
    void cleanDatabase() {
        jdbc.execute("TRUNCATE TABLE products, customer_orders RESTART IDENTITY CASCADE");
    }

    @Test
    void successfulCreationAndReplayEmitExactlyOneCommittedCreationEvent() {
        ProductResponse product = product();
        String id = UUID.randomUUID().toString();
        MDC.put("correlationId", id);
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            var first = idempotency.create("private-idempotency-key", request(product.id()));
            var replay = idempotency.create("private-idempotency-key", request(product.id()));
            assertThat(replay.replayed()).isTrue();
            assertThat(replay.response().id()).isEqualTo(first.response().id());
            assertThat(logs.messages()).containsExactly("event=order_created orderId=" + first.response().id() + " status=CREATED");
            assertThat(logs.events().getFirst().getMDCPropertyMap()).containsEntry("correlationId", id);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders", Long.class)).isEqualTo(1);
            assertThat(stock(product.id())).isEqualTo(8);
        } finally { MDC.remove("correlationId"); }
    }

    @Test
    void requestIdFlowsFromHttpFilterThroughCommittedOrderLogWithoutBearerOrPayload() throws InterruptedException {
        ProductResponse product = product();
        String id = UUID.randomUUID().toString();
        String bearer = tokens.issue(users.findById(adminId).orElseThrow()).accessToken();
        var headers = new HttpHeaders();
        headers.setBearerAuth(bearer);
        headers.set("X-Correlation-ID", id);
        headers.set("Idempotency-Key", "private-http-key");
        try (var business = new CapturedLogs(CommittedBusinessLog.class);
             var requests = new CapturedLogs(com.example.ordermanagement.observability.RequestCorrelationFilter.class)) {
            var response = http.exchange("/api/orders", HttpMethod.POST,
                    new HttpEntity<>(request(product.id()), headers), com.example.ordermanagement.order.OrderResponse.class);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isEqualTo(id);
            assertThat(business.events()).hasSize(1);
            assertThat(business.events().getFirst().getMDCPropertyMap()).containsEntry("correlationId", id);
            // The client can receive the body before the server filter's finally block has completed.
            assertThat(requests.awaitFirstEvent(Duration.ofSeconds(5))).isTrue();
            assertThat(requests.events()).hasSize(1);
            assertThat(requests.events().getFirst().getMDCPropertyMap()).containsEntry("correlationId", id);
            assertThat(String.join("\n", business.messages()) + String.join("\n", requests.messages()))
                    .contains("event=order_created", "route=/api/orders", "status=201")
                    .doesNotContain(bearer, "private-http-key", "items", "Authorization");
        }
    }

    @Test
    void outerTransactionRollbackSuppressesOrderLogAndRollsBackStockHistoryAndReceipt() {
        ProductResponse product = product();
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                idempotency.create("rollback-key", request(product.id()));
                assertThat(logs.messages()).isEmpty();
                throw new IllegalStateException("failure after inner create returned");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(logs.messages()).isEmpty();
            assertThat(stock(product.id())).isEqualTo(10);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM customer_orders", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM order_status_history", Long.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE product_id=?", Long.class, product.id())).isEqualTo(1);
            assertThat(idempotency.create("rollback-key", request(product.id())).replayed()).isFalse();
            assertThat(logs.messages()).hasSize(1);
        }
    }

    @Test
    void cancellationIsLoggedOnceAfterCommitWithoutReasonOrPersonalData() {
        var order = orders.create(request(product().id()));
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            orders.cancel(order.id(), "private reason, do not log");
            assertThatThrownBy(() -> orders.cancel(order.id())).isInstanceOf(com.example.ordermanagement.common.ConflictException.class);
            assertThat(logs.messages()).containsExactly("event=order_status_changed orderId=" + order.id()
                    + " from=CREATED to=CANCELLED actorType=USER");
        }
    }

    @Test
    void lifecycleLogsEachCommittedTransitionWithoutAdditionalStockChanges() {
        ProductResponse product = product();
        var order = orders.create(request(product.id()));
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            orders.confirm(order.id());
            orders.ship(order.id());
            orders.deliver(order.id());
            assertThat(logs.messages()).hasSize(3);
            assertThat(logs.messages().get(0)).contains("from=CREATED to=CONFIRMED");
            assertThat(logs.messages().get(1)).contains("from=CONFIRMED to=SHIPPED");
            assertThat(logs.messages().get(2)).contains("from=SHIPPED to=DELIVERED");
            assertThat(stock(product.id())).isEqualTo(8);
        }
    }

    @Test
    void cancellationRollbackDoesNotLogOrRestoreStockAndLaterRetryLogsOnce() {
        ProductResponse product = product();
        var order = orders.create(request(product.id()));
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                orders.cancel(order.id());
                status.setRollbackOnly();
            });
            assertThat(logs.messages()).isEmpty();
            assertThat(stock(product.id())).isEqualTo(8);
            assertThat(orders.getById(order.id()).status()).isEqualTo(com.example.ordermanagement.order.OrderStatus.CREATED);
            orders.cancel(order.id());
            assertThat(logs.messages()).hasSize(1);
            assertThat(stock(product.id())).isEqualTo(10);
        }
    }

    @Test
    void expirationLogsSystemCancellationOnceWithoutInventingRequestContext() {
        var order = orders.create(request(product().id()));
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            assertThat(expiration.expire(order.id(), Instant.now())).isTrue();
            assertThat(expiration.expire(order.id(), Instant.now())).isFalse();
            assertThat(logs.messages()).containsExactly("event=order_status_changed orderId=" + order.id()
                    + " from=CREATED to=CANCELLED actorType=SYSTEM");
            assertThat(logs.events().getFirst().getMDCPropertyMap()).doesNotContainKey("correlationId");
        }
    }

    @Test
    void committedRestockAndAdjustmentLogTechnicalFieldsOnlyAndRollbackIsSilent() {
        ProductResponse product = product();
        try (var logs = new CapturedLogs(CommittedBusinessLog.class)) {
            products.restock(product.id(), new RestockRequest(5, "private supplier data"));
            products.adjustStock(product.id(), new AdjustStockRequest(-3, "private reason"));
            assertThat(logs.messages()).hasSize(2);
            assertThat(logs.messages().get(0)).contains("type=MANUAL_RESTOCK delta=5 before=10 after=15");
            assertThat(logs.messages().get(1)).contains("type=MANUAL_ADJUSTMENT delta=-3 before=15 after=12");
            assertThat(String.join("\n", logs.messages())).doesNotContain("private");
            logs.clear();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                products.adjustStock(product.id(), new AdjustStockRequest(2, "rollback"));
                status.setRollbackOnly();
            });
            assertThat(logs.messages()).isEmpty();
            assertThat(stock(product.id())).isEqualTo(12);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE product_id=?", Long.class, product.id())).isEqualTo(3);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"})
    void publicHealthEndpointsHideDetailsAndReturnCorrelationHeader(String path) {
        var response = http.getForEntity(path, JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().size()).isEqualTo(path.equals("/actuator/health") ? 2 : 1);
        assertThat(response.getBody().path("status").asText()).isEqualTo("UP");
        assertThat(response.getBody().has("components")).isFalse();
        assertThat(response.getBody().has("details")).isFalse();
        assertThat(UUID.fromString(response.getHeaders().getFirst("X-Correlation-ID"))).isNotNull();
    }

    @Test
    void readinessReflectsTrafficStateAndIncludesDatabaseButLivenessIsIndependent() {
        assertThat(groups.get("readiness").isMember("db")).isTrue();
        assertThat(groups.get("liveness").isMember("db")).isFalse();
        AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
        try {
            assertThat(http.getForEntity("/actuator/health/readiness", JsonNode.class).getStatusCode())
                    .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(http.getForEntity("/actuator/health/liveness", JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        } finally { AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC); }
    }

    @Test
    void simulatedDatabaseFailureMakesReadinessUnavailableWithoutLeakingDetailsOrFailingLiveness() {
        var database = healthContributors.unregisterContributor("db");
        assertThat(database).isNotNull();
        healthContributors.registerContributor("db", (HealthIndicator) () -> Health.down()
                .withDetail("diagnostic", "private-database-details").build());
        try {
            var readiness = http.getForEntity("/actuator/health/readiness", JsonNode.class);
            assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(readiness.getBody().size()).isEqualTo(1);
            assertThat(readiness.getBody().path("status").asText()).isEqualTo("DOWN");
            assertThat(readiness.getBody().toString()).doesNotContain("private", "diagnostic");
            assertThat(http.getForEntity("/actuator/health/liveness", JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.OK);
            var adminHealth = http.exchange("/actuator/health", HttpMethod.GET,
                    authenticated(users.findById(adminId).orElseThrow()), JsonNode.class);
            assertThat(adminHealth.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(adminHealth.getBody().has("details")).isFalse();
            assertThat(adminHealth.getBody().has("components")).isFalse();
        } finally {
            healthContributors.unregisterContributor("db");
            healthContributors.registerContributor("db", database);
        }
    }

    @Test
    void onlyAdminCanReadJvmAndHttpMetricsUsingRealBearerTokens() {
        String path = "/actuator/metrics";
        var anonymous = http.getForEntity(path, JsonNode.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(anonymous.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        AppUser customer = users.saveAndFlush(AppUser.customer("observability@example.com", TestSecurity.PASSWORD_HASH));
        var customerResult = http.exchange(path, HttpMethod.GET, authenticated(customer), JsonNode.class);
        assertThat(customerResult.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(customerResult.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        var admin = users.findById(adminId).orElseThrow();
        var metrics = http.exchange(path, HttpMethod.GET, authenticated(admin), JsonNode.class);
        assertThat(metrics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metrics.getBody().path("names").toString())
                .contains("jvm.memory.used", "http.server.requests", "process.uptime", "hikaricp.connections");
        var details = http.exchange(path + "/http.server.requests", HttpMethod.GET, authenticated(admin), JsonNode.class);
        assertThat(details.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(details.getBody().path("measurements").isEmpty()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"env", "configprops", "heapdump", "loggers", "beans", "info", "prometheus", "health/db"})
    void adminStillCannotAccessUnexposedOrNonAllowlistedManagementEndpoints(String endpoint) {
        var response = http.exchange("/actuator/" + endpoint, HttpMethod.GET,
                authenticated(users.findById(adminId).orElseThrow()), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    private ProductResponse product() {
        return products.create(new ProductRequest("Logging fixture", "", new BigDecimal("10.00"), 10));
    }

    private CreateOrderRequest request(Long productId) {
        return new CreateOrderRequest(List.of(new CreateOrderRequest.Item(productId, 2)));
    }

    private int stock(Long productId) {
        return jdbc.queryForObject("SELECT stock_quantity FROM product_variants WHERE product_id=?", Integer.class, productId);
    }

    private HttpEntity<Void> authenticated(AppUser user) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(tokens.issue(user).accessToken());
        return new HttpEntity<>(headers);
    }
}
